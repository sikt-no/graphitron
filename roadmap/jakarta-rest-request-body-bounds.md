---
id: R1257
title: "graphitron-jakarta-rest refuses trailing JSON data and bounds the request body size"
status: In Progress
bucket: bug
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# graphitron-jakarta-rest refuses trailing JSON data and bounds the request body size

## Goal

A GraphQL request that reaches `graphitron-jakarta-rest` is parsed and admitted by the library itself, so a consumer subgraph needs no resource or filter of its own to refuse a malformed or oversized body. Two gaps in that parsing path close: a body (or a GET `variables`/`extensions` parameter) that is not exactly one JSON object (trailing data after it, or an array or other value in its place) is refused, the same `422` (`200` under legacy `application/json`) as any other malformed body, instead of being executed; and a POST body larger than a limit the application chooses is answered `413`, before it is fully read and before the input supplier or the engine runs. Reported as GitHub issues sikt-no/graphitron#598 and sikt-no/graphitron#599 by FS admissions (opptak), which today keeps its own `/graphql` resource and a `Content-Length` filter, and removes the library's `GraphqlResource`, only to get these two refusals.

## Background

`GraphqlHttpHandler.doPost` binds the body with `JSONB.fromJson(body, GraphqlRequest.class)`, and `parseMapParam` does the same for the GET parameters. Yasson stops at the end of the first JSON value and ignores the rest, so `{"query":"{ __typename }"} x` executes and answers `200`. Separately, `GraphqlEndpoint.Request.post` and `GraphqlResource` take the body as a `String`, so the Jakarta REST runtime buffers the whole body before the handler sees it; the only bound is the container's global one (`quarkus.http.limits.max-body-size` in Quarkus), which a subgraph that also accepts large uploads on other routes cannot set low.

## Decisions

Settled with Alf when the item was taken up:

1. Trailing data after the one JSON value, in a POST body or a GET `variables`/`extensions` parameter, is refused through the existing `422` invalid-JSON arms. No new error shape.
2. The limit is a `GraphitronApplication` default method, `maxRequestBytes()`, 2 MB by default. Over the limit answers `413` in the negotiated media type, before the input supplier or the engine runs.
3. The change touches only the paths a request actually takes. In main sources nothing calls `GraphqlHttpHandler.post` except `GraphqlEndpoint.Request.post`, which both the built-in `GraphqlResource` and a consumer's `GraphqlEndpoint.request(...)` mount reach. The one other caller is the test fixture `PolicyMountedGraphqlResource` in `graphitron-sakila-example` (mounted at `/env/{callingEnvironment}/graphql`, exercised by `MountedEndpointTest` and `DocumentNumberBoundsTest`), which calls `handler.post(body, headers)` and `handler.post(body, headers, QUERIES_ONLY)` with a `String` body: the consumer-owned-resource shape from before `GraphqlEndpoint` existed, kept to pin that the delegate still works, not a consumer. Both `String` overloads it calls, like the other two, funnel into one private `doPost`. So the limit is checked in `doPost` (covering every `String` overload at once) and the bounded stream read sits in front of it for `Request.post`. No public stream-taking overloads are added: no consumer calls the handler directly today, `GraphqlEndpoint.request(...)` is the recommended mount, and one can be added when a caller needs it. The `String` overloads stay, not deprecated; their javadoc says the body is already in memory when they see it, so the limit there gives consistent behaviour, not memory protection.
4. ~~A `413` answered before the body has been read to its end closes the connection (`Connection: close`) rather than draining the rest.~~ Revised in implementation, with Alf: the `413` asks for no close. The close was there to stop the container queueing the unread rest without bound; measured on Quarkus 3.39.4 and 3.40.2 it does not queue it (see Implementation findings), and closing while a client still sends risks the client seeing a reset instead of the `413`. The connection is the container's.
5. The module stays at `<release>17</release>`; nothing here needs more.

## Implementation

All request admission stays in `GraphqlHttpHandler`, beside `doPost`; the endpoint classes keep holding no behaviour.

* **One decode helper: check, then bind.** A private helper first walks the input with a JSON-P parser (`jakarta.json.stream.JsonParser`) over its events only, never building a value. It requires the first event to be `START_OBJECT` and end of input after that object closes: Parsson's `hasNext()` throws `JsonParsingException` when anything but whitespace follows, and returns `false` when only whitespace does. Then it binds the same text with the existing `JSONB`, exactly as today. Both decode sites go through it: the POST body (today `JSONB.fromJson(body, GraphqlRequest.class)` in `doPost`) and `parseMapParam` (GET `variables`/`extensions`). `JsonParsingException` is a `jakarta.json.JsonException`, not a `JsonbException`, so both catch sites catch both and answer their current message: "Request body is not valid JSON." and "The 'variables'/'extensions' parameter is not valid JSON." A top-level value that is not an object is refused the same way at the parameter site, and on the POST body with the existing "The request body must be a JSON object with a 'query'." `422`.
  * *Why the object check.* Yasson is lenient about the top-level shape too, checked against 3.0.5: binding `[{"query":"x"},{"query":"y"}]` to `GraphqlRequest` yields the first element and drops the rest, so a batch runs only its first operation and answers `200`; and binding `[1,2]` to `Map` yields `{null=2}`, so `variables=[1,2]` reaches the engine as a variable named `null`. Both are the same leniency as the trailing data, and the same check closes them.
  * *Why not one pass.* Building the request from JSON-P directly would read the text once, but Parsson refuses to build a number of more than 1,100 characters (`getObject()`/`getValue()` throw `UnsupportedOperationException`, not even a `JsonException`), so a long number would become a `500` or "not valid JSON" before `RequestNumbers` answers its own `422`, and `RequestNumberBoundsTest` would change. Yasson binds every number to `BigDecimal` and handles the same input. Raising Parsson's cap (a Parsson-specific config key) or binding through Yasson's `fromJson(JsonParser, ...)` would tie the module to one implementation. The event walk builds no objects and is bounded by `maxRequestBytes()`, so reading the text twice is the cheaper price. Checked against Parsson 1.1.9 and Yasson 3.0.5, the versions on the classpath.
  * *Dependency.* `jakarta.json:jakarta.json-api` is declared `provided` in the module's pom with its version pinned in the root pom; `jakarta.json.bind-api` declares it `provided`, so it does not arrive transitively.
* **Order and edge cases in `doPost`.** The size check runs first, then the existing blank-body `422`, then the decode helper, so a body of 3 MB of whitespace is a `413`. On the stream path an empty body becomes `""` and gets the existing blank-body `422`. The stream path decodes bytes as UTF-8 (JSON's encoding, RFC 8259) whatever `charset` parameter the request carries, through a `CharsetDecoder` that reports malformed input; malformed UTF-8 is the invalid-JSON `422`, not replaced, since replacement can lengthen the text and trip `doPost`'s length check with a false `413`.
* **The limit in `doPost`.** `doPost` checks the body's UTF-8 byte length against the limit before decoding, so every `String` overload answers the same `413` without four separate checks. The `413` (`"The request body is larger than <n> bytes."`) has the same error body and negotiated media type as the handler's other request errors. It carries no `Connection: close` (decision 4). Its status is `413` under legacy `application/json` too: `requestError` maps every status to `200` for a legacy client, which is right for a GraphQL request error but not for a transport-level refusal, so the `413` is built beside it rather than through it.
* **The bounded read for `Request.post`.** `GraphqlEndpoint.Request.post` takes `InputStream` instead of `String` and makes one call into a single package-private handler method, so the endpoint keeps holding no behaviour. That method refuses a `Content-Length` header over the limit without reading the body; otherwise it reads at most limit + 1 bytes (`InputStream.readNBytes`, which stops there without a counting wrapper), so the bound holds for a chunked body without `Content-Length`; either refusal is the `413` above. Within the limit, the bytes are decoded as UTF-8 and handed with the request's policy and input supplier to `decodeAndExecute`, the part of `doPost` after its length check (the bytes are already within the limit), so the rest of the pipeline is unchanged. `GraphqlResource` is a locator returning `Request`, so this is the only POST entry point that changes.
* **The SPI method.** `GraphitronApplication.maxRequestBytes()`, returning `int`, default `2 * 1024 * 1024`, read at the use site as `application.maxRequestBytes()` like the handler's other `application.*` reads. A consumer overrides it the same way as `graphiqlEnabled()`; its javadoc says how it relates to the container's global body limit (`quarkus.http.limits.max-body-size` in Quarkus): the container limit stays the outer bound, this one is per endpoint. An override that throws or returns a non-positive value is contained the way `newReference` and `redactedMessage` are: one ERROR line naming the class, and the default applies.
* **Documented rules.** Two bullets in the handler's class javadoc "Properties" list, beside the number bounds: trailing data is a `422`; a body over `maxRequestBytes()` is a `413`, read bounded on the built-in endpoint; and the `String` overloads' caveat. The class javadoc's consumer-owned resource example, which passes a `String` body, gains a sentence pointing such a consumer at `GraphqlEndpoint.request(...)` for the bounded read.

## Tests

Execution tier, in `graphitron-sakila-example/src/test/java/no/sikt/graphitron/sakila/example/app/` beside `RequestNumberBoundsTest`:

* `{"query":"{ __typename }"} x` on POST answers `422` with the invalid-JSON message; the same trailing data on the GET `variables` and on the GET `extensions` parameter answers `422` with the parameter message; under legacy `Accept: application/json` all three answer `200` with the error body.
* A body just under the limit executes; one just over it answers `413` both when it carries `Content-Length` and when it is sent chunked with no `Content-Length` (the test must make sure the header is absent, or the stream bound is never exercised: RestAssured sets `Content-Length` for a `String` or `byte[]` body, so the chunked case uses `java.net.http.HttpClient` with `BodyPublishers.ofInputStream`). The `413` carries the negotiated media type and stays `413` under legacy `Accept: application/json`. A declared `Content-Length` over the limit is answered before any of the body is sent, carries no `Connection: close`, and once the client sends the body the same connection answers the next request.
* An application that overrides `maxRequestBytes()` is honoured, through the existing test seam for SPI overrides (`FaultInjectingGraphitronApplication`, which already switches behaviour per request from a header); an override that throws, and one that returns a non-positive value, fall back to the default.
* A number of more than 1,100 digits in `variables` still answers `RequestNumbers`' own `422`, not the invalid-JSON one (pins the check-then-bind choice; `RequestNumberBoundsTest` covers the rest unchanged).
* A JSON array body (`[{"query":"{ __typename }"},{"query":"{ __typename }"}]`) answers the must-be-an-object `422`, and `variables=[1,2]` on GET answers the parameter `422`.
* 3 MB of whitespace answers `413`; an empty body answers the blank-body `422`; a body with malformed UTF-8 answers the invalid-JSON `422`.
* The `String` path's own `413`, through `PolicyMountedGraphqlResource` (the over-limit cases above never reach it, because `Request.post` refuses them on the stream path and hands `doPost` only in-limit bodies): an over-limit POST to `/env/production/graphql` (the no-policy overload) and to a non-production environment (the policy overload) each answer `413`, and `413` under legacy `Accept: application/json` too. The body is sized just over the running application's `maxRequestBytes()`, as in the stream cases.

## Implementation findings

What Quarkus does around an early `413`, measured with raw HTTP/1.1 requests against the sakila example on Quarkus 3.39.4 (Vert.x 4.5.34) and again on 3.40.2 (Vert.x 4.5.36) with a 1,000-byte limit; the two agree:

* **The body is streamed.** A chunked body over the 2 MiB default, left unfinished, got the `413` in about 0.2 s, so Quarkus REST hands the stream to the resource as the body arrives and the bounded read keeps it out of memory.
* **The rest is read and discarded, not held.** After the `413`, Quarkus read the rest of an 8 MiB declared body and all of a 300 MiB chunked one; heap after a GC was flat (77 to 81 MiB) in every case. The concern in sikt-no/graphitron#599 that the unread rest queues without bound does not hold on these versions.
* **An application's `Connection: close` is ignored.** With the header set, the connection stayed open, and once the body was sent a second request on it got `200`. Vert.x decides keep-alive from the request. This is why decision 4 was revised.
* **The container's limit applies to a declared length only.** A declared 40 MiB body (over `quarkus.http.limits.max-body-size`, 10 MiB by default) got Quarkus's own empty `413` before graphitron ran, and Quarkus closed the connection. A chunked body that outlasts our `413` is not cut by that limit; it costs bandwidth, not memory, and stopping it is the HTTP layer's, for every route.

Two smaller departures from the plan as approved, both in the shape of the code rather than its behaviour:

* The bounded read is `InputStream.readNBytes(limit + 1)`, which stops at that count by itself, instead of the counting `FilterInputStream` the plan named.
* `doPost` is split: its length check stays in `doPost` for the `String` overloads, and the rest is `decodeAndExecute`, which the stream path calls directly instead of going back through `doPost`'s length check. The `413` is built by `httpError`, which the operation-policy rejection now shares; both keep their status under legacy `application/json`, where `requestError` answers `200`.

## Out of scope

Query batching (a JSON array of operations in one body) is not part of the GraphQL-over-HTTP specification and stays unsupported, now explicitly: an array body is the `422` above instead of silently running its first operation. Supporting it later means accepting an array in the decode helper and answering an array; the size limit would bound the whole batch.

## Documentation

Settled by Alf during implementation: the item is not done until the rules are documented in the manual. No reference page stated the HTTP endpoint's request rules, so the item adds `docs/manual/reference/http-endpoint.adoc`, linked from the reference index. It states every refusal the handler makes, the existing ones included (the number bounds, the GET `405`, the operation policy, the parse-failure `400`, the redacted `500`), so the page is the one place a consumer reads what the endpoint admits: the response media type and what a legacy `application/json` client gets, what a POST body and a GET request must be, the size limit and what the container does after a `413`, the number bounds, and a table of refusals in the order they are checked with status, legacy status and message. The handler's class javadoc and `maxRequestBytes()`'s javadoc point at it.

## Architect consult before handover

Raised by the `principles-architect` on the delivered change, and what was done:

* `tooLarge` stood beside an inline builder for the operation-policy rejection that did the same thing; both now go through one `httpError`, with `requestError` as the legacy-downgrading variant. Done.
* The `readNBytes` departure and the `decodeAndExecute` split were not recorded; they are, above. Done.
* The default's javadoc called 2 MiB "Apollo Router's default"; Apollo Router's `http_max_request_bytes` default is 2,000,000 bytes. The attribution is dropped and the default stays 2 MiB as the spec decided. Done.
* Javadoc stated Quarkus's discard and keep-alive behaviour as general; it now says it was measured on 3.39 and 3.40. Done.
* The manual-page question was open; Alf settled it: the page is part of this item (Documentation, above). Done.
* Not taken up: folding the non-positive `maxRequestBytes()` log line into `logOverrideFailure`. That helper's "returned null" wording does not fit a returned number, and widening it for one caller adds more than it removes.

## Architect consult (taken up)

The `principles-architect` raised, and the plan above takes up all but one of: the limit belongs as an SPI default method (the handler is container-built with no constructor to pass it through), not as a parallel handler setting; `GraphqlResource` has no POST of its own, so only `Request.post` changes; the bounding lives in the handler so the endpoint stays free of behaviour; public stream overloads mirroring the existing four-way matrix, so a consumer that mounts the handler directly also gets the bounded read; one decode helper for both sites; containment of a throwing override, following `newReference`; the chunked test must send no `Content-Length`; and the manual-page question, left to Alf and Filip. One point is not taken up: the public stream overloads. Checking callers showed `Request.post` is the only caller of the handler's `post` in the repo and no known consumer mounts the handler directly since `GraphqlEndpoint.request(...)` landed, so Alf chose to keep the stream path package-private behind `Request.post` and add public overloads only when a caller needs one. It noted that nothing in the repo is deleted by this; what it lets go is opptak's own `/graphql` resource and `Content-Length` filter. The commit type when it lands is `feat`, since it adds refusals.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01WkW2JGYQAvdhkURmr713St, 2026-12-10)

Question 1, the goal: a consumer gets both refusals from the library itself. A POST body or GET `variables`/`extensions` parameter that is not exactly one JSON object is a `422` instead of being truncated, half-run or bound to a `null` key. A POST body over `GraphitronApplication.maxRequestBytes()` (2 MB unless overridden) is a `413` before it is fully read and before the supplier or engine runs. So opptak can drop its own `/graphql` resource and `Content-Length` filter. The library claims hold against Parsson 1.1.9 and Yasson 3.0.5. Question 2 passes: the SPI default method, the one decode helper and the handler-side bounded read extend shapes already in the tree. One claim about the code is wrong, and the test plan rests on it.

1. **A direct caller of `GraphqlHttpHandler.post` exists, and the String path's `413` goes untested (question 1).** Decision 3 says "Nothing in the repo calls `GraphqlHttpHandler.post` except `GraphqlEndpoint.Request.post`", and the Tests section says no test calls the overloads directly. Both are wrong. The test fixture `PolicyMountedGraphqlResource` (mounted at `/env/{callingEnvironment}/graphql`, exercised by `MountedEndpointTest` and `DocumentNumberBoundsTest`) calls `handler.post(body, headers)` and `handler.post(body, headers, QUERIES_ONLY)` with a `String` body. The coverage argument in the last Tests bullet doesn't hold either. `Request.post` refuses an over-limit body on the stream path and hands `doPost` only in-limit bodies, so the over-limit cases never reach `doPost`'s own length check. That check is the only bound a direct-mount consumer gets, along with its `Connection: close` and its legacy-`413` status. As planned, nothing executes it. Satisfied when Decision 3's caller claim names the fixture (the decision against public stream overloads can stand: the fixture is the pre-`GraphqlEndpoint` flow kept for compatibility, not a consumer), and the Tests section covers `doPost`'s `413` through that fixture: one over-limit POST to `/env/production/graphql` answering `413` with `Connection: close`, `413` under legacy `Accept` too. Alternatively, the Tests section says why that path needs no test.

Ready once the caller claim is corrected and the String path's `413` has a test or a stated reason for having none.

### Round 2: Spec → Ready, sign off (session_01WkW2JGYQAvdhkURmr713St, 2026-12-10)

Finding 1 is addressed. Decision 3 now names `PolicyMountedGraphqlResource` as the one other caller and keeps the decision against public stream overloads on a stated ground. The Tests section covers `doPost`'s own `413` through that fixture, on both overloads it calls and under legacy `Accept`. Because the size check runs first in `doPost`, the policy overload's case answers `413`, not the policy's `400`, which matches the order the Implementation section states.
