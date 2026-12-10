---
id: R1257
title: "graphitron-jakarta-rest refuses trailing JSON data and bounds the request body size"
status: Spec
bucket: bug
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# graphitron-jakarta-rest refuses trailing JSON data and bounds the request body size

## Goal

A GraphQL request that reaches `graphitron-jakarta-rest` is parsed and admitted by the library itself, so a consumer subgraph needs no resource or filter of its own to refuse a malformed or oversized body. Two gaps in that parsing path close: a body (or a GET `variables`/`extensions` parameter) carrying anything after its one JSON value is refused as invalid JSON, the same `422` (`200` under legacy `application/json`) as any other malformed body, instead of being executed; and a POST body larger than a limit the application chooses is answered `413`, before it is fully read and before the input supplier or the engine runs. Reported as GitHub issues sikt-no/graphitron#598 and sikt-no/graphitron#599 by FS admissions (opptak), which today keeps its own `/graphql` resource and a `Content-Length` filter, and removes the library's `GraphqlResource`, only to get these two refusals.

## Background

`GraphqlHttpHandler.doPost` binds the body with `JSONB.fromJson(body, GraphqlRequest.class)`, and `parseMapParam` does the same for the GET parameters. Yasson stops at the end of the first JSON value and ignores the rest, so `{"query":"{ __typename }"} x` executes and answers `200`. Separately, `GraphqlEndpoint.Request.post` and `GraphqlResource` take the body as a `String`, so the Jakarta REST runtime buffers the whole body before the handler sees it; the only bound is the container's global one (`quarkus.http.limits.max-body-size` in Quarkus), which a subgraph that also accepts large uploads on other routes cannot set low.

## Decisions

Settled with Alf when the item was taken up:

1. Trailing data after the one JSON value, in a POST body or a GET `variables`/`extensions` parameter, is refused through the existing `422` invalid-JSON arms. No new error shape.
2. The limit is a `GraphitronApplication` default method, `maxRequestBytes()`, 2 MB by default. Over the limit answers `413` in the negotiated media type, before the input supplier or the engine runs.
3. The change touches only the paths a request actually takes. Nothing in the repo calls `GraphqlHttpHandler.post` except `GraphqlEndpoint.Request.post`, which both the built-in `GraphqlResource` and a consumer's `GraphqlEndpoint.request(...)` mount reach, and all four `String` overloads funnel into one private `doPost`. So the limit is checked in `doPost` (covering every `String` overload at once) and the bounded stream read sits in front of it for `Request.post`. No public stream-taking overloads are added: no consumer calls the handler directly today, `GraphqlEndpoint.request(...)` is the recommended mount, and one can be added when a caller needs it. The `String` overloads stay, not deprecated; their javadoc says the body is already in memory when they see it, so the limit there gives consistent behaviour, not memory protection.
4. A `413` answered before the body has been read to its end closes the connection (`Connection: close`) rather than draining the rest.
5. The module stays at `<release>17</release>`; nothing here needs more.

## Implementation

All request admission stays in `GraphqlHttpHandler`, beside `doPost`; the endpoint classes keep holding no behaviour.

* **One decode helper.** A private helper reads exactly one JSON value with JSON-P (`jakarta.json.stream.JsonParser`), refuses the input if the parser has any event left before end of input (a `JsonParsingException` from the parser lands in the same `422` arm as a `JsonbException`), then binds the value through the existing `JSONB`. Both decode sites go through it: the POST body (today `JSONB.fromJson(body, GraphqlRequest.class)` in `doPost`) and `parseMapParam` (GET `variables`/`extensions`). Each site keeps its current message: "Request body is not valid JSON." and "The 'variables'/'extensions' parameter is not valid JSON."
* **The limit in `doPost`.** `doPost` checks the body's UTF-8 byte length against the limit before decoding, so every `String` overload answers the same `413` without four separate checks. The `413` (`"The request body is larger than <n> bytes."`) has the same error body and negotiated media type as the handler's other request errors and carries `Connection: close`. Its status is `413` under legacy `application/json` too: `requestError` maps every status to `200` for a legacy client, which is right for a GraphQL request error but not for a transport-level refusal, so the `413` is built beside it rather than through it.
* **The bounded read for `Request.post`.** `GraphqlEndpoint.Request.post` takes `InputStream` instead of `String` and makes one call into a single package-private handler method, so the endpoint keeps holding no behaviour. That method refuses a `Content-Length` header over the limit without reading the body; otherwise it reads through a byte-counting `FilterInputStream` that stops at limit + 1 byte, so the bound holds for a chunked body without `Content-Length`; either refusal is the `413` above. Within the limit, the bytes are decoded as UTF-8 and handed to `doPost` with the request's policy and input supplier, so the rest of the pipeline is unchanged. `GraphqlResource` is a locator returning `Request`, so this is the only POST entry point that changes.
* **The SPI method.** `GraphitronApplication.maxRequestBytes()`, default `2 * 1024 * 1024`, read at the use site as `application.maxRequestBytes()` like the handler's other `application.*` reads. A consumer overrides it the same way as `graphiqlEnabled()`; its javadoc says how it relates to the container's global body limit (`quarkus.http.limits.max-body-size` in Quarkus): the container limit stays the outer bound, this one is per endpoint. An override that throws or returns a non-positive value is contained the way `newReference` and `redactedMessage` are: one ERROR line naming the class, and the default applies.
* **Documented rules.** Two bullets in the handler's class javadoc "Properties" list, beside the number bounds: trailing data is a `422`; a body over `maxRequestBytes()` is a `413` with `Connection: close`, read bounded on the built-in endpoint; and the `String` overloads' caveat. The class javadoc's consumer-owned resource example, which passes a `String` body, gains a sentence pointing such a consumer at `GraphqlEndpoint.request(...)` for the bounded read.

## Tests

Execution tier, in `graphitron-sakila-example/src/test/java/no/sikt/graphitron/sakila/example/app/` beside `RequestNumberBoundsTest`:

* `{"query":"{ __typename }"} x` on POST answers `422` with the invalid-JSON message; the same trailing data on the GET `variables` and on the GET `extensions` parameter answers `422` with the parameter message; under legacy `Accept: application/json` all three answer `200` with the error body.
* A body just under the limit executes; one just over it answers `413` both when it carries `Content-Length` and when it is sent chunked with no `Content-Length` (the test must make sure the header is absent, or the stream bound is never exercised). The `413` carries `Connection: close` and the negotiated media type, and stays `413` under legacy `Accept: application/json`.
* An application that overrides `maxRequestBytes()` is honoured, through the existing test seam for SPI overrides (`FaultInjectingGraphitronApplication`, or a sibling of it).
* The `String` path's length check is covered by the same over-limit cases, since `Request.post` hands an in-limit body to `doPost` and `doPost` alone checks length for the `String` overloads; no separate test calls the overloads directly, as no test does today.

## Open question for Alf and Filip

No manual reference page states the HTTP runtime's request rules today; the comparable number bounds live only in `GraphqlHttpHandler`'s class javadoc. The new `413` and the 2 MB default change what a consumer sees, which argues for a manual page. Whether to open one under `docs/manual/reference/` is their call; until they decide, this item puts the rules in the javadoc as above and does not open the page by default.

## Architect consult (taken up)

The `principles-architect` raised, and the plan above takes up all but one of: the limit belongs as an SPI default method (the handler is container-built with no constructor to pass it through), not as a parallel handler setting; `GraphqlResource` has no POST of its own, so only `Request.post` changes; the bounding lives in the handler so the endpoint stays free of behaviour; public stream overloads mirroring the existing four-way matrix, so a consumer that mounts the handler directly also gets the bounded read; one decode helper for both sites; containment of a throwing override, following `newReference`; the chunked test must send no `Content-Length`; and the manual-page question, left to Alf and Filip. One point is not taken up: the public stream overloads. Checking callers showed `Request.post` is the only caller of the handler's `post` in the repo and no known consumer mounts the handler directly since `GraphqlEndpoint.request(...)` landed, so Alf chose to keep the stream path package-private behind `Request.post` and add public overloads only when a caller needs one. It noted that nothing in the repo is deleted by this; what it lets go is opptak's own `/graphql` resource and `Content-Length` filter. The commit type when it lands is `feat`, since it adds refusals.
