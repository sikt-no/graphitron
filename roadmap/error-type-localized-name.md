---
id: R1266
title: "An @error type carries a localized, user-facing name that clients and @outbox(on: ERROR) can read"
status: Backlog
bucket: feature
priority: 5
theme: error-channel
depends-on: []
created: 2026-12-14
last-updated: 2026-12-14
---

# An @error type carries a localized, user-facing name that clients and @outbox(on: ERROR) can read

## Goal

A schema author declares, once on each `@error` type, a user-facing name for that kind of error in several languages (for example nb, nn and en), and Graphitron serves it as a field of the error, separate from `message`, which keeps describing the concrete failure. A client that logs or shows which kind of error happened (an audit log, a case history) reads the name from the subgraph that owns the error type instead of hard-coding it or keeping a lookup table that drifts when a subgraph adds a type. Because `@outbox(on: ERROR)` already reads any field of the claimed error through `$error.<field>`, the name can travel in the outbox message, so the receiving log stores it as it was when the user hit the error and needs no knowledge of other subgraphs' error types. Origin: [issue 601](https://github.com/sikt-no/graphitron/issues/601).

## Starting points for the spec

- **The outbox half may already be served.** `docs/manual/reference/directives/outbox.adoc` states that `$error.<field>` reads a field of the claimed `@error` type as its own fetcher reads it, provided every `@error` type the errors field holds declares the field with one type. If the name is an ordinary field of the error type, `$error.<name field>.nb` (or the whole object) needs no new `argMapping` sigil, unlike the issue's suggested `$error.__typeName`. The spec should confirm this, or say what is missing.
- **Where the name is declared.** The issue proposes a new `@error` argument (`typeName: {nb: ..., nn: ..., en: ...}`). The alternative is a field the author declares on the error type with a constant value, which keeps the directive surface flat. Weigh it against the directive principles in `docs/architecture/principles/development-principles.adoc` § "Directives carry only what the SDL author needs to say".
- **The language set and shape.** Whether the languages are fixed (nb, nn, en) or the author's, and whether the field returns all of them or one chosen per request. R1096 (`request-language-column-selection`) picks one translated column per request from the client's languages; the two should not grow two notions of localized text.
- **A missing name.** The issue suggests a null field, or a build warning when an error type used by `@outbox(on: ERROR)` has none. The outbox rule that every error type declares the field with one type may decide this already.
- **R1201** (`outbox-events-are-schema-types`) would make outbox messages typed events; the name should be readable the same way there.
