---
id: R1257
title: "graphitron-jakarta-rest refuses trailing JSON data and bounds the request body size"
status: Backlog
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

## Sketch (to be settled at Spec)

* **Trailing data.** Read the input with JSON-P (`jakarta.json.stream.JsonParser`, already on the classpath through JSON-B): one value, then require end of input, then bind. The refusal sits beside the existing `JsonbException` arm and reuses its message, so a client sees no new error shape. Same check for `parseMapParam`.
* **Body size.** A new `GraphitronApplication` SPI method, say `maxRequestBytes()`, defaulting to 2 MB (Apollo Router's default). The POST entry points read the body as an `InputStream` through a counting, bounded reader, so the bound holds for a chunked body; a `Content-Length` over the limit is refused without reading. The `413` is shaped in the media type the request negotiated, like the handler's other request errors. The `String`-taking `GraphqlHttpHandler.post` overloads are public API of a locator-mounted endpoint; whether they stay beside stream-taking ones, or the bound applies to them only by length, is a Spec decision.
* **Unread body.** When the handler answers before the body is read, the container may keep queuing what the client sends (opptak's filter discards the rest and closes an HTTP/1 connection). Spec decides whether the handler drains-and-closes or the manual tells a consumer what to configure.
* **Java 17.** The module's main sources compile at `<release>17</release>`; the implementation must stay within it.
* **Tests.** Execution-tier cases beside `RequestNumberBoundsTest` in `graphitron-sakila-example`: trailing data on POST and on each GET parameter answers `422` with the invalid-JSON message; a body just under the limit executes; one over it answers `413` with and without `Content-Length` (chunked); an application overriding the limit is honoured.
