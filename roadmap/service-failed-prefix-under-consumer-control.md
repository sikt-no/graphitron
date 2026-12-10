---
id: R1247
title: "The prefix on an unclaimed failure of a transactionControl: SERVICE field is under the consumer's control"
status: In Review
bucket: feature
priority: 4
theme: error-channel
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# The prefix on an unclaimed failure of a transactionControl: SERVICE field is under the consumer's control

## Goal

A consumer that gives the runtime a `FetcherErrorResponse` (the hook that chooses what a client reads for a fetcher exception) and overrides its `unmatchedMessage` decides the whole message of an unclaimed failure, one no `@error` handler catches, on every field, including a mutation field whose `@service` says `transactionControl: SERVICE` (graphitron opens no transaction around the field; the service commits its own, so a failure rolls nothing back). Today the router prepends "The service failed; graphitron rolled nothing back, so what it committed stands." after the hook has answered, and no hook can remove or reword it. After this item the sentence is part of `unmatchedMessage`'s default text, so a consumer that configures nothing, or overrides only other methods, sees exactly what it sees today. A consumer that wants its own notice, in its own language, asks `OwnedConnections.isServiceControlled(env)`, which its hook can already call and which the runtime reference now states as consumer API. The default ERROR log line for such a failure says that nothing was rolled back, so an operator still learns it whatever the client reads. The change makes the hook's own promise true: every method's default reproduces what Graphitron does without one, which today does not hold on `SERVICE` fields. Origin: [issue 596](https://github.com/sikt-no/graphitron/issues/596).

The minimal pair, a `SERVICE` field whose service throws an exception nothing claims, with a response that overrides `unmatchedMessage` to return `"An error occurred. Reference: " + reference + "."`:

```json
// today
{"errors": [{"message": "The service failed; graphitron rolled nothing back, so what it committed stands. An error occurred. Reference: 3f1c0e2a-...", "path": ["opprettGskVedtakV3"]}]}
// after
{"errors": [{"message": "An error occurred. Reference: 3f1c0e2a-...", "path": ["opprettGskVedtakV3"]}]}
```

With no response configured, both lines read like the first.

## Today

- `ErrorRouterClassGenerator.redactBody` emits `ErrorRouter.redact`: it asks `answer(configured(env, FetcherErrorResponse.class), response -> response.unmatchedMessage(thrown, reference, env), ...)`, then, when `OwnedConnections.isServiceControlled(env)`, prepends `ErrorRouterClassGenerator.SERVICE_FAILED_PREFIX`. The issue's reading of this is right.
- `ConnectionRuntimeClassGenerator.fetcherErrorResponse` emits the interface. Its own javadoc says the defaults "are the only spelling of Graphitron's client-facing text for a fetcher exception"; the prefix is the one piece of that text spelled outside them, which is the defect.
- `OwnedConnections.isServiceControlled(env)` (emitted by `MutationFieldScopeEmitter.isServiceControlled`) is `public static` and true when `env` is at or under the running top-level mutation field whose service owns its transactions. "Under" means a child of the payload that fails after the service returned gets the prefix too, though the service did not fail; nothing was rolled back there either. It is false on the escape-hatch engine and once the field has settled, so `ErrorRouter.settleFailure`, which shares `unmatchedMessage` with `redact`, never carries the prefix today (`settleField` clears `activeField` before the instrumentation calls it).
- The emitted interface's javadoc promises "Every method has a default reproducing what Graphitron does without one", and `error-channel.adoc` § "Choosing what the client reads" says the same ("All four of its methods have defaults that reproduce what Graphitron does without one"). On a `SERVICE` field both are false today: no default reproduces the prefixed text.
- The manual is inconsistent with the code. `docs/manual/how-to/error-channel.adoc` § "Unmatched exceptions: redact and correlate" quotes `redactBody` without the prefix block, the defaults sentence after it and the `unmatchedMessage` bullet give the default as "An error occurred. Reference: <reference>." with no mention of `SERVICE` fields, and § "Choosing how unmatched exceptions are logged" says "The client's response does not change: it is still "An error occurred. Reference: <reference>."". `docs/manual/reference/runtime-api.adoc` § "Consumer hooks on `GraphitronRuntime`" gives the same text in the `FetcherErrorResponse` row's Default column. `docs/manual/reference/directives/service.adoc` (`transaction-demarcation`) and `docs/architecture/reference/runtime-extension-points.adoc` say "the field's error says the service failed and that nothing was rolled back", with no word on the hook.
- No reference page states `OwnedConnections.isServiceControlled`; it is public because the router calls it, not because a consumer was promised it.
- `MutationScopeExecutionTest.aServiceControlledField_keepsWhatItsOwnTransactionCommitted_whenItFailsAfterwards` pins the prefix with no response configured.

## Implementation

1. **The sentence moves into the default.** `ConnectionRuntimeClassGenerator.fetcherErrorResponse` takes the `OwnedConnections` class name (both are emitted by the same `generate` call into the schema package) and the default `unmatchedMessage` becomes: the existing "An error occurred. Reference: <reference>.", preceded by the sentence when `OwnedConnections.isServiceControlled(env)`. The constant moves with it from `ErrorRouterClassGenerator.SERVICE_FAILED_PREFIX` to `ConnectionRuntimeClassGenerator`. The method's javadoc says what the default answers on a service-controlled field and names the predicate for an override that wants its own notice. The signature does not change, so every existing override still compiles.
2. **The router stops composing.** `redactBody` drops the `isServiceControlled` block and its comment, and `redact`'s client message is `unmatchedMessage`'s answer, as its javadoc and the manual's quoted body already say. The fallback path is unchanged: a configured response that throws or answers `null` gets the default instance's answer, prefix included on a `SERVICE` field.
3. **The default log line says it.** `redactBody` passes `reportUnmatched` a `what` that, on a service-controlled field, reads "Unmatched exception in fetcher of a service-controlled field; graphitron rolled nothing back" in place of `UNMATCHED_IN_FETCHER`. It keeps "Unmatched exception in fetcher" as its start, so an existing log search still matches. A configured `FetcherErrorLog` decides its own line, as now, and receives the same `env` to ask the predicate. `settleFailure` is untouched.
4. **Docs.**
   - `error-channel.adoc`: the defaults sentence after the quoted `redactBody`, the `unmatchedMessage` bullet (draft below), and the "The client's response does not change" sentence in § "Choosing how unmatched exceptions are logged" say the default carries the sentence on a `SERVICE` field and that an override decides the whole text; the default-log description there gains the `SERVICE` wording.
   - `runtime-api.adoc` § "Consumer hooks on `GraphitronRuntime`": the `FetcherErrorResponse` row's Default cell gains the sentence on a `SERVICE` field, and the `FetcherErrorLog` row's Default cell says the line for such a field says nothing was rolled back. Beside the `ErrorRouter.describe` paragraph, the precedent for a public helper a hook calls, a paragraph states `OwnedConnections.isServiceControlled(env)`: true when `env` is at or under the running top-level mutation field whose `@service` says `transactionControl: SERVICE`, so also for a child of its payload that fails after the service returned; false on the escape-hatch engine, which has no carrier; false once the field has settled, so never for the settle failure of a later commit.
   - `service.adoc` (`transaction-demarcation`, the reference page that states the rule) and `runtime-extension-points.adoc`: "by default the field's error says ...", with a link to the `unmatchedMessage` bullet.

**The break.** The commit is `feat(R1247)!`. The changelog entry and the `BREAKING-CHANGE:` footer lead with the hook's contract: `FetcherErrorResponse`'s defaults now reproduce what Graphitron does without one on every field, which was false on `SERVICE` fields. Then who breaks, narrowly: an override of `unmatchedMessage` that builds its own text without returning `FetcherErrorResponse.super.unmatchedMessage(...)` stops getting the sentence on `SERVICE` fields (the manual's `FsErrorResponse` example, `TracedErrorText` in `graphitron-sakila-example`). One that falls back to `super`, as the `ZeroRowsMatchedException` example in `mutation.adoc` does, keeps it. To keep the notice, ask `OwnedConnections.isServiceControlled(env)` and add a notice of your own; copying graphitron's English sentence is possible but it is no constant a consumer can reference and may be reworded in a release, as the manual already says of graphitron's client-error text. The log line of step 3 is what makes the break acceptable: a consumer who overrides only `unmatchedMessage` still has the fact in its log.

## Tests

- **Execution tier** (`graphitron-sakila-example`, beside the response cases in `FetcherErrorResponseExecutionTest` or the `SERVICE` cases in `MutationScopeExecutionTest`), one operation failing `scopeServiceOwnThenThrow` (a `SERVICE` field) and `scopeWriteTwiceThenThrow` (a field in graphitron's transaction):
  - a response overriding `unmatchedMessage` to return `(OwnedConnections.isServiceControlled(env) ? "service " : "field ") + reference`: each field's message is exactly that, `service <ref>` and `field <ref>`, with no prefix. This shows both that the hook decides the whole text and that the predicate it is told to use answers as documented.
  - a response overriding only `reference` (a trace id): the `SERVICE` field reads the sentence followed by "An error occurred. Reference: <trace id>.", the other field the same without it. The default still composes.
  - the existing `aServiceControlledField_keepsWhatItsOwnTransactionCommitted_whenItFailsAfterwards`, unchanged, is the configures-nothing half.
- **Execution tier**, the log: with no `FetcherErrorLog`, the ERROR line for the `SERVICE` field's failure starts "Unmatched exception in fetcher" and carries the rolled-nothing-back wording, and the other field's does not (capturing the `ErrorRouter` logger as `MutationScopeExecutionTest.warningsDuring` captures `OwnedConnections`').
- **Unit tier**: `ErrorRouterUnclaimedTest` (`@UnitTier`, calls the generated `ErrorRouter` directly) gains the default's non-service case beside `unclaimedInternalFault_withAResponse_isNotAClientErrorAndReadsUnmatchedMessage`: no carrier in the context, so `redact` answers "An error occurred. Reference: <ref>." with no sentence. The service-controlled case needs a field scope that only a request through the owned runtime builds (the carrier's running field), so it stays at the execution tier above; that is the "covers what needs a request" case in `testing.adoc` § "Choosing a tier".
- **Signature compatibility** is shown by the build compiling the existing `@Override unmatchedMessage` implementations in `graphitron-sakila-example` unchanged: `TracedErrorText`, and the responses in `FetcherErrorResponseExecutionTest` and `ErrorRouterUnclaimedTest`.

## User documentation (first-client check)

The `unmatchedMessage` bullet in `error-channel.adoc` § "Choosing what the client reads" becomes:

> `unmatchedMessage` is the top-level error's message when no handler caught the exception. The default is "An error occurred. Reference: <reference>.". On a mutation field whose `@service` says `transactionControl: SERVICE`, or a field under one, the default puts "The service failed; graphitron rolled nothing back, so what it committed stands." in front, because graphitron opened no transaction there and what the service committed before it failed is still committed. An override decides the whole text on every field; one that returns `FetcherErrorResponse.super.unmatchedMessage(thrown, reference, env)` for the cases it leaves alone keeps the sentence there. To keep a notice of your own on those fields, ask `OwnedConnections.isServiceControlled(env)`:
>
> ```java
> @Override
> public String unmatchedMessage(Throwable thrown, String reference, DataFetchingEnvironment env) {
>     String notice = OwnedConnections.isServiceControlled(env) ? "Noe kan være lagret. " : "";
>     return notice + "Det oppstod en feil. Referanse: " + reference + ".";
> }
> ```
>
> It is the client-facing text of a fault you did not plan for, so do not put the exception's message in it unless you know what it contains. (The rest of the bullet, on `ZeroRowsMatchedException`, is unchanged.)

## Retired vocabulary

- `SERVICE_FAILED_PREFIX` (`ErrorRouterClassGenerator`): the constant moves to `ConnectionRuntimeClassGenerator.SERVICE_FAILED_NOTICE`, the default `unmatchedMessage`'s, and the router composes nothing after the hook answers. A sweep greps for the old name and for prose saying the router or graphitron "prepends" the sentence.

## Decisions

1. **The default carries the sentence; no new hook method.** The issue offered three shapes. Putting the sentence in the default `unmatchedMessage` (its option 1) is the one that makes `FetcherErrorResponse` true to its own contract, one method per piece of client text with the defaults as the only spelling of it, and it needs no new hook method because the predicate is already public. A separate `serviceControlledNotice` default method (option 2) would add a second override point for one sentence and leave graphitron composing a message a consumer believes it owns. Moving the sentence to the log only (option 3) takes the information from every client, including those whose UI wants it, and changes the default for consumers who asked for nothing. The cost of the chosen shape is that a consumer overriding `unmatchedMessage` without falling back to `super` loses the notice unless it asks the predicate; "The break" above, the log line and the manual's example cover that.
2. **No new parameter on `unmatchedMessage`.** Adding a `boolean serviceControlled` would change the overridable signature, and every existing override would stop compiling or silently stop overriding. The predicate on `env` gives the same fact without that.
3. **The default log line names it.** The issue asks for the fact to reach the operator. A consumer with its own `FetcherErrorLog` can ask the predicate; the default line is the one place graphitron can say it unasked, and without it a consumer who overrides only `unmatchedMessage` keeps no trace that nothing was rolled back. That is what makes the break of decision 1 acceptable, so it is part of the item, not optional.
4. **Where consumer predicates live (open question for Alf and Filip).** This item makes a static on the `OwnedConnections` carrier consumer API by documenting it, which no page rules on: whether a predicate a hook asks belongs on the carrier or on the hook interface (say a static on `FetcherErrorResponse`, generated beside it). Recommended: the carrier, as `ErrorRouter.describe` is a public helper on the class that owns the fact rather than on the hook; a static on the interface would be a second spelling of the same predicate. A ruling either way belongs on `runtime-api.adoc`.
5. **The sentence's wording and scope stay as they are (open, recommended).** On a child of the payload that fails after the service returned, "The service failed" is imprecise: the service succeeded and a later fetch failed, though nothing was rolled back either way. Rewording is a separate client-visible change for every consumer on the default, and once this item lands any consumer who minds rewords it itself. Recommended: keep both, and revisit only if a consumer asks.

## Other solutions we've considered

- **A runtime wither** (`withServiceFailureNotice(boolean)`): a second configuration seat for text `FetcherErrorResponse` already owns, and a boolean cannot localise the sentence.
- **Consumer-side rewrite of the result** (an `Instrumentation` stripping the known prefix): works today without a release, but matches graphitron's English text, which may change; not a design, only a stopgap.

## Architect consultation

`principles-architect` was run on the first draft by the coordinating session (2026-12-10). It found the seam right: the design removes the one exception to "the defaults are the only spelling" of graphitron's client text. Its points and what this revision did with each:

1. **Docs list incomplete** (`runtime-api.adoc` hook table, `error-channel.adoc`'s "The client's response does not change" and defaults sentences). Adopted: all three are in Implementation step 4, and in "Today".
2. **The predicate becomes consumer API with no reference page stating it.** Adopted: step 4 states `OwnedConnections.isServiceControlled(env)` in `runtime-api.adoc` beside `ErrorRouter.describe`, with its three cases. Where such predicates belong, carrier or hook interface, is recorded as decision 4, an open question for Alf and Filip, with a recommendation.
3. **Frame the break by the hook's contract and narrow who breaks.** Adopted: "The break" leads with the defaults' promise, names the overrides that break (`FsErrorResponse` in the manual, `TracedErrorText`) and the one that does not (`mutation.adoc`'s `super` fallback), and says plainly that copying the English sentence means copying text that is no constant and may be reworded.
4. **Decide the log line in, keeping its grep-able start.** Adopted: decision 3 is no longer open, and step 3's wording starts with "Unmatched exception in fetcher".
5. **Name the real enforcers in Tests.** Adopted: signature compatibility rests on the existing `@Override` implementations compiling; the non-service default case is a unit-tier case in `ErrorRouterUnclaimedTest`; the service-controlled case stays at execution tier because it needs a request-built field scope, as `testing.adoc` says.

## Handover (In Review)

Landed in `9cdc141` (`feat(R1247)!`), as Implementation steps 1 to 4 say. One addition the spec did not name: `PlanCompileGraph` declares the new `FetcherErrorResponse` to `OwnedConnections` edge, which `IncrementalCompileHarnessTest` caught as a gap. Completeness rests on `MutationScopeExecutionTest`'s three new cases (an override's whole text and the predicate, a reference-only override keeping the default's sentence on the `SERVICE` field alone, the default log line), the unchanged `aServiceControlledField_keepsWhatItsOwnTransactionCommitted_whenItFailsAfterwards`, and `ErrorRouterUnclaimedTest.unclaimedInternalFault_outsideAServiceControlledField_readsTheDefaultWithNoNotice`.

`principles-architect` was run on the implementation before handover. It found the change matching the spec, the client sentence and the log wording each spelled once, one predicate behind both, and the docs agreeing. Its three points and what was done:

1. `runtime-api.adoc` § `is-service-controlled` now states the predicate on the carrier, which is decision 4's recommendation, still open. Not changed: decision 4 needs Alf's or Filip's sign-off before Done; if they rule for the hook interface, that paragraph moves.
2. No retired-vocabulary declaration. Adopted: `## Retired vocabulary` names `SERVICE_FAILED_PREFIX`.
3. `error-channel.adoc` still gave the unprefixed text as the only client message in one bullet. Adopted: it now says the message carries the reference and nothing of the exception.
