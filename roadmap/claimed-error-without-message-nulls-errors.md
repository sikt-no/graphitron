---
id: R1147
title: "A claimed exception with no message nulls the whole errors list"
status: In Review
bucket: bug
priority: 4
theme: error-channel
depends-on: []
created: 2026-11-03
last-updated: 2026-12-23
---

# A claimed exception with no message nulls the whole errors list

## Goal

An exception an `@error` handler caught always reaches the client as an error with a `message`. Today an exception whose `getMessage()` is `null`, caught by a handler with no `description:`, is lost on the way out: `message: String!` answers null, and GraphQL's null rule removes the error entry, or the whole `errors` list when its elements are non-null (`[X!]`). When this lands the entry stays, with its type, `path` and extra fields, and its `message` reads "An error occurred.", with no change to the consumer's schema or exception.

Graphitron requires `message: String!` on every `@error` type and fills it itself, so an author cannot make this slot nullable or fill it another way. The author gets no warning today, and what the client is told is about a null, not about the error.

From the sakila example, on a type whose handler has no `description:`:

```graphql
type FilmLookupNotFound @error(handlers: [{
        handler: GENERIC,
        className: "no.sikt.graphitron.rewrite.test.services.FilmLookupNotFoundException"
    }]) {
    path: [String!]!
    message: String!
}

{ filmLookup(id: 0) { title errors { __typename ... on FilmLookupNotFound { path message } } } }
```

The service throws `FilmLookupNotFoundException` for id 0. If it did so without a message, `new FilmLookupNotFoundException(null)`:

```json
// today
{"data": {"filmLookup": {"title": null, "errors": [null]}},
 "errors": [{"message": "The field at path '/filmLookup/errors[0]/message' was declared as a non null type, ..."}]}

// after
{"data": {"filmLookup": {"title": null, "errors": [
   {"__typename": "FilmLookupNotFound", "path": ["filmLookup"], "message": "An error occurred."}]}}}
```

## What happens today

Measured on a build of trunk at `3c49c83`, by running that query against the example engine with the service patched to throw as above.

- Every exception's `message` passes through one generated method, `ErrorRouter.clientMessage(source, defaultMessage, env)`. The generated `<ErrorType>Fetchers.messageOf` calls it with the `description:` of the handler that matched, else `thr.getMessage()`, and nothing on the way tests for null.
- A consumer can replace the text with a `FetcherErrorResponse`, the interface graphitron generates for choosing what the client reads. Its `matchedMessage` is documented to `return defaultMessage` for errors it leaves alone. On an exception with no message it is handed a null, so that documented answer is a null too: graphitron logs `ERROR FetcherErrorResponse <class> returned null; reference = ...`, blaming a hook that did as it was told, falls back to the default, and the default is the same null. Measured: the response is the same with and without the hook.
- `messageOf` is also what an `@outbox(on: ERROR)` message reads for `$error.message`, so that key of the outbox row's payload is a JSON null.
- Errors that are not exceptions cannot have the problem. The only ones in an errors list are the `GraphQLError`s graphitron builds for Bean Validation and the column-length check, and graphql-java's `GraphqlErrorBuilder.build()` refuses to build one without a message.

## The rule

When the default message of a caught exception is null, it is "An error occurred." instead.

- The default is settled before the consumer's hook is asked, so `matchedMessage` always receives a non-null `defaultMessage`, and one that returns it answers a message and logs nothing.
- Only null counts as no message. An exception whose message is empty or blank keeps it: that is a valid `String!`, and it is what the author wrote.
- The text is fixed. It names no exception class and quotes no reference. It is the opening of the text a client gets for an exception nobody caught ("An error occurred. Reference: <reference>."). The reference is left out because graphitron logs nothing about a caught exception, so by default there is no log line for it to lead to.
- No log line is added. A consumer that wants to know about these exceptions already receives each one in `FetcherErrorLog.matched`.
- `description:` is unaffected; it was never null.

Two effects reach a consumer beyond the response, and the changelog entry names both. A `matchedMessage` that tests `defaultMessage == null` stops seeing null; it can test `source.getMessage()` instead. And `$error.message` in an `@outbox(on: ERROR)` payload goes from JSON null to the text, which is what `outbox.adoc` already promises: the message the client read for the error.

The text "An error occurred." is decided: signed off by Filip, 2026-12-23, over the exception's class name (see "Other solutions we've considered"). It lands on `error.adoc`, the reference page that states the rule.

## Implementation

- `ErrorRouterClassGenerator.buildClientMessageMethod`: the first statement of the emitted `clientMessage` settles the default into a local of its own, `String message = defaultMessage == null ? "An error occurred." : defaultMessage`, and both exits read that local, the one with no hook and the call to `matchedMessage`. It cannot be a reassigned parameter: the lambda that calls the hook captures the value, so the generated class would not compile.
- The text is one public constant in `ConnectionRuntimeClassGenerator`, beside `SERVICE_FAILED_NOTICE`. `clientMessage` reads it, and so does the default `unmatchedMessage`, whose `"An error occurred. Reference: "` becomes the constant and `" Reference: "`. What a client reads for an uncaught exception does not change.
- Emitted javadoc: `defaultMessage` on `clientMessage` may be null and the return never is; `defaultMessage` on `FetcherErrorResponse.matchedMessage` is never null, and is "An error occurred." for an exception with no message and no `description:`.
- Comments that state the old rule. Two say the interface's default methods are the only spelling of graphitron's text for a fetcher exception: `ConnectionRuntimeClassGenerator.fetcherErrorResponse` and the emitted `DEFAULT_RESPONSE` field (with the matching comment in `ErrorRouterClassGeneratorTest.defaultResponse_isAPrivateStaticFetcherErrorResponse`). Two say `message` is the source's own message or `description:` and nothing else: the class comment of `ErrorTypeFetcherClassGenerator` and `GraphitronType.ErrorType.ClientMessage.FromSource`.

Nothing changes in the emitted `messageOf`, in the classified model, or in the fact store.

Two neighbouring reads stay out. `clientErrorMessage`, the text of a client error nobody caught, can in principle be null too, but every `GraphitronClientException` graphitron throws carries a message; the one built from a consumer's text, `KeyNotPermitted`'s, already swaps a null for a fixed sentence. And the text is never taken from the exception wrapping the caught one: R1167's divergence (c) records the ruling that a wrapper's message, jOOQ's with its SQL among them, is not what `message:` reads.

## User documentation (first-client check)

`docs/manual/reference/directives/error.adoc`, the `description` row, states the rule:

> The message the client reads on `message:`, in place of the matched exception's own `getMessage()`. Absent, `message:` reads the source's message, or "An error occurred." when the exception has none (`getMessage()` is `null`). Each is the default a `FetcherErrorResponse.matchedMessage` can replace at runtime (...).

`docs/manual/how-to/error-channel.adoc`, step 1 of how `message:` resolves:

> The first handler that matches the source and carries a `description:` gives the default message; with none, the default is `Throwable.getMessage()`, or "An error occurred." when that is `null`.

and, after that page's paragraph on computing a message in `matchedMessage`:

> An exception that keeps its text somewhere other than `getMessage()`, in a list of messages for example, reads "An error occurred." until you say otherwise. Override `getMessage()` on the class, or read the texts off `source` in `matchedMessage`.

These passages say "the exception's own message" as the only other answer, and are brought into line: the paragraph after the SDL under "Canonical example" in `error.adoc`; "`description:` overrides `message:`, and nothing else" and the `matchedMessage` bullet in `error-channel.adoc`; the `FetcherErrorResponse` row in `docs/manual/reference/runtime-api.adoc`.

## Tests

The behaviour is one generated method's, so it is tested by calling that method with inputs the test makes (`docs/architecture/how-to/testing.adoc`, "Where the logic runs"), in a new `@UnitTier` class `ErrorRouterClientMessageTest` beside `ErrorRouterUnclaimedTest` in `graphitron-sakila-example`. The cases with a hook call `ErrorRouter.claim` first, on an environment whose `GraphQLContext` holds the hook, since `clientMessage` throws for a source no handler claimed.

- *The goal:* the generated `FilmLookupNotFoundFetchers.messageOf(new FilmLookupNotFoundException(null), env)` answers "An error occurred.". The response field and the outbox's `$error.message` both read through this method.
- *No hook:* null answers the text; a message and an empty string come back as they are.
- *A hook that returns `defaultMessage`, and one that appends to it:* each is handed the text, the answer is the text or the text with the addition, and `ErrorRouter` logs no ERROR line for the reference the hook minted.
- *A hook that answers null, and one that throws, over an exception with no message:* the text, and one ERROR line each.

The log is read through `ErrorRouterLog`, today package-private in the `querydb` test package; it becomes public.

No request-level case is added. That a claimed exception's entry reaches `errors` with its type, path and message is already `GraphQLQueryTest.filmLookup_zeroId_routesThroughNotFoundErrorType`; what differs here is only the string `messageOf` returns.

## Neighbouring items

- R1167 (`error-dispatch-matches-graphitron-9`, in Spec) has `messageOf` read the `description:` of the handler dispatch recorded, instead of trying the handlers again, and still hands it, or the exception's own message, to `clientMessage`. Either can land first; both edit the `message:` passage of `error-channel.adoc` and the class comment of `ErrorTypeFetcherClassGenerator`.
- R1171 (`error-channel-default-member`) relies on `matchedMessage` to compute a default member's text, and gets a non-null `defaultMessage` from this item.
- Splitting one exception into several errors, as Graphitron 9 could, is not part of this. `error-channel.adoc` states that Graphitron 10 has no equivalent.

## Other solutions we've considered

- **Refuse the shape at build time.** Graphitron prefers a build error to a runtime surprise, but a missing message is a fact about one throw, not about the schema, and the build has nothing to see it in. The rule would have to demand `description:` on every handler, which refuses every working schema that shows an exception's own message on purpose.
- **Fall back to the exception's class name**, as `Throwable.toString()` does. It tells a developer more at first sight, but it makes renaming a Java class a change clients see, and it is not a sentence a client can show a person. The tree already answers a missing message with a fixed sentence (`KeyNotPermitted`, "This request may not use that connection."). A developer reaches the exception itself through `FetcherErrorLog.matched` or `matchedMessage`.
- **Fall back to the `@error` type's name.** The client can already ask for `__typename`, so this adds nothing, and it reads as a defect where a person is shown the message.
- **Put the fallback in `matchedMessage`'s default body.** A consumer who overrides the method would still be handed null, would still be blamed in the log for passing it on, and one that appends to it would answer "null Referanse: ...".

## Architect consult

Consulted at pickup and on the fallback fork, 2026-12-23. It agreed with `clientMessage` as the place, with the constant, and with null-only and no log line. Taken into the plan from it: tests on the generated methods instead of through requests; the local instead of a reassigned parameter; the grounds against the class name; the two consumer-visible effects; the list of passages and comments to correct; and asking Alf or Filip to confirm the text, which Filip did. It asked whether Bean Validation can put a null in the slot: it cannot, since graphql-java's builder refuses it (see "What happens today").

## Provenance

Found by the kreg Graphitron 10 port session (kreg branch `worktree-kreg-g10` at `0d9997fd39`), replaying recorded Graphitron 9 requests against 10.0.0-RC46, RC47 and a trunk snapshot (`claude/graphitron-rewrite` at `06d71b62b`), 2026-11-03; identical on all three. There `annullerVgdok` throws a `MeldingerException`, which holds its texts in a list and answers null from `getMessage()`; the session reported the whole `errors` list null, which is what a list of non-null elements does.

## Implementation handover

Landed in `fix(R1147)` (the commit after `chore(R1147): Ready -> In Progress`), as planned; the constant is `ConnectionRuntimeClassGenerator.GENERIC_ERROR_MESSAGE`. Tests: `ErrorRouterClientMessageTest` (seven cases, the list under "Tests"); `ErrorRouterLog` is now public. Verification build green on the rebased tree.

Architect consulted at handover: no divergence from the plan or the direction. It raised two small points:

- The emitted javadoc of the default `unmatchedMessage` still spells out `"An error occurred. Reference: <reference>."` by hand, so a change to the constant would leave it stale. It was left as is, because the `<reference>` placeholder makes `$L` awkward there. A reviewer may decide otherwise.
- The changelog entry is owed at Done. It names both consumer-visible effects from "The rule": a `matchedMessage` that tests `defaultMessage == null` stops seeing null, and `$error.message` in an `@outbox(on: ERROR)` payload goes from JSON null to the text.

`graphitron-jakarta-rest`'s `RedactionDefaults` also spells the unmatched text. That spelling predates this item, and the module cannot name the generator's constant, so it is untouched.
