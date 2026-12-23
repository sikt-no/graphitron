---
id: R1296
title: "An @error handler can claim a message the outbox refuses"
status: Spec
bucket: feature
priority: 5
theme: runtime-connection
depends-on: [error-dispatch-matches-graphitron-9]
created: 2026-12-23
last-updated: 2026-12-23
---

# An @error handler can claim a message the outbox refuses

## Goal

When the database refuses an `@outbox` message because of what the client sent, a schema author can have the client told so with a typed error, instead of the redacted "An error occurred. Reference: ..." every outbox failure gives today. `@outbox` makes a mutation field send a message to other systems through the database, by calling a function or inserting into a table, in the same transaction as the field's write; an `@error` type is a typed error in the field's payload, chosen by a handler. The author opts in with a handler of a new kind, `OUTBOX`, naming the SQLSTATE the database raises. A failure no `OUTBOX` handler names still fails the field redacted, and so does a message refused after a service has committed a transaction of its own. No handler in an existing schema changes meaning.

The case it comes from: a mutation takes a list and carries it in its message, so the client decides how large the message is, and the function refuses one too large for its consumer with an SQLSTATE of its own.

```graphql
type Mutation {
  createFilms(in: [FilmCreateInput!]!): CreateFilmsPayload
    @mutation(typeName: INSERT, table: "film")
    @outbox(event: "FilmsCreated", argMapping: "titles: in.title")
}

type CreateFilmsPayload {
  films: [Film!]
  errors: [TooManyFilms]
}

type TooManyFilms @error(handlers: [
  {handler: OUTBOX, sqlState: "OB001", description: "Too many films in one call. Split it up."}
]) {
  path: [String!]!
  message: String!
}
```

A client that sends several thousand films reads `TooManyFilms`, knows nothing was written, and splits the call. Today it reads `null` and an opaque server error. Written with `handler: DATABASE`, the same type never matches, today or when this lands.

Reported as [issue 605](https://github.com/sikt-no/graphitron/issues/605) against 10.0.0-RC66. The reporter's workaround is to limit the list in the schema or the service.

## What happens today

Read off the code on 2026-12-23, not reproduced; the first test written shows it.

* `OutboxEmitter.wrapped` wraps whatever a message's statement throws in `ErrorRouter.OutboxEmitException`, for success, begin, continuation and failure messages alike.
* `ErrorRouter.claim` (`ErrorRouterClassGenerator.buildClaimMethod`) returns `null` for any throw with that exception in its cause chain (`isOutboxFailure`), before it looks at a handler. A service that wraps the exception in one of its own is covered by the chain walk.
* The refusal is deliberate. `docs/manual/reference/directives/outbox.adoc` § When says no `@error` channel can claim a failed emit, "since an outbox fault is not business data", and the javadoc on `claim` and `OutboxEmitException` says the same.
* `OutboxFailureExecutionTest.anUnclaimedFailure_writesTheFailureMessage_withoutItsErrorKeys` pins the redacted default, which stays.

## The rule

1. **A failed emit is offered to the errors field's `OUTBOX` handlers, and to no other handler.** A `DATABASE` handler on `23503` meaning "the language does not exist" does not claim a foreign key the outbox table itself violates, and a `GENERIC` catch-all on `RuntimeException` does not claim a failed emit, both as today. An `OUTBOX` handler claims nothing but a failed emit, so not the field's own write failing with the same state. A deferred constraint that refuses the message only when the field's transaction commits is not a failed emit: it fails the commit, and `DATABASE` and `GENERIC` handlers are offered it, as today.
2. **An `OUTBOX` handler names exactly one of `sqlState` and `code`.** `matches` may narrow it and `description` words it, as on `DATABASE`; `className` is refused. A handler naming neither is refused rather than read as "any outbox failure", because most outbox failures are infrastructure faults, which stay redacted. `code` is for databases such as Oracle, where the SQLSTATE of a raised error is generic.
3. **The handler reads the first `SQLException` under the emit's own failure.** `sqlState` and `code` are its own, and it is what `message` and the type's extra fields read. `matches` reads the messages from what the statement threw down to it, never those of a service's exception around it. An emit that failed with no `SQLException`, building its payload or reading a session handle that is not mounted, is claimed by nothing.
4. **A claim promises that nothing was written, so a message refused after a service committed makes none.** A service on a field that says `transactionControl: SERVICE` commits its own transactions. Its success messages are written after it returned, and a continuation message opens a transaction that follows a committed one, so when either is refused the service's rows stand. A claim would tell the client to split and resend a call whose work is done, which is the reason `docs/architecture/reference/runtime-extension-points.adoc` § "Transactions on the owned-connection path" gives for claiming nothing after a commit: an error list would describe a write that stands. Both keep the redacted error, whose default text on the owned-connection path says that what the service committed stands, and success messages do on the escape hatch (a caller-supplied `DSLContext`) too. A refused begin message on such a field is claimed like any other: it is written in each transaction the service opens until one commits (`ServiceEmission.serviceCommits`), so none has. What the service wrote in autocommit before it stands, as it does today when a handler claims an exception the service itself throws.
5. **Everything else about a claimed failure holds unchanged.** The field's transaction rolls back, the failure goes to `FetcherErrorLog.matched`, and the field's `@outbox(on: ERROR)` messages are written with `$error` reading the claimed type, on the owned-connection path, the only one that writes them. An `ERROR` message that itself fails is logged, as today.

An `OUTBOX` handler on an errors field no emit can reach is legal and not reported: `@error` types are shared between payloads, and a build with no `<outbox>` block may hold one.

## Implementation

**The directive.** `ErrorHandlerType` in `directives.graphqls` gains `OUTBOX`, and the descriptions of `handler`, `className`, `code`, `sqlState` and `matches` say what they mean for it. The walk's enum of the same name, in `rewrite/model`, gains it too, since its `valueOf` would otherwise reject the kind. Editor completion and hover follow from the SDL and from the stored kind.

**The store.**

* `graphitron_ast_error_handler_entry`'s CHECK on `handler` admits `OUTBOX`.
* `graphitron_ast_error_database_handler_entry` is renamed `graphitron_ast_error_sql_handler_entry`: a handler that matches an `SQLException`, by code or state, of either kind. `handler` on the supertype tells the two apart. A table of its own for `OUTBOX` would repeat `code`, `sql_state`, `matches` and `description`, a set of subtypes with no supertype, which `SupertypeSignatureGateTest` reports. `GraphitronTypeEntries` writes both kinds to it.
* A blank argument counts as none. `ErrorMappingsQuery.text` strips it in Java today, so a rule reading the column as written would let `sqlState: " "` through as a handler naming nothing. The renamed table's four texts and the three of `graphitron_ast_error_generic_handler_entry` each get a normalized generated column beside the one as written; the emitter and the rules read those, and `text` goes. The expression is a `REGEXP_REPLACE` over whitespace: H2's `TRIM` strips spaces only and leaves a tab standing, where Java's `strip` does not (measured on H2 2.5.250).
* `graphitron_error_handler_source`: an `OUTBOX` handler's class is `java.sql.SQLException`, as a `DATABASE` one's is.
* `ERRORS_FIELD_HANDLERS_REPEATED` covers two `OUTBOX` handlers. A `DATABASE` and an `OUTBOX` handler naming one state are not repeats.
* `CHECKED_EXCEPTION_UNHANDLED` stays as it is: an `OUTBOX` handler covers no exception a service declares.

**The refusals are stored defects**, raised at the handler entry by the `code-references` stage, which judges the handlers' classes already. A code names the rule broken, so a rule several kinds share is one code:

| Code | Raised when | Kinds | The fix its message suggests |
|---|---|---|---|
| `ERROR_HANDLER_STATE_AND_CODE` | `sqlState` and `code` are both given | `DATABASE`, `OUTBOX` | split it into two entries, one for each |
| `ERROR_HANDLER_CLASS_NAME_UNREAD` | `className` is given | all but `GENERIC` | a `GENERIC` handler, to match on a class |
| `ERROR_HANDLER_OUTBOX_UNNARROWED` | neither `sqlState` nor `code` is given | `OUTBOX` | name the state the outbox raises |

"Given" means a string that is not blank: `className: null` and `className: ""` pass today and must go on passing. No kind but `GENERIC` captures `className`, so that rule reads it from `graphql_ast_value_entry`, where a written `null` is a row too. Each code has its guidance fragment, `defects/<CODE>.adoc` in `graphitron-model`, without which the store's schema does not create.

Rules 3 and 4 in `TypeBuilder.parseErrorHandler` go, with `className` in its rule 5 (`VALIDATION`) and the both-set throw in `ErrorMappingsEmitter.databaseMapping`. An author who breaks one of them still fails the build, with the defect's message instead of the walk's. The rest of `GENERIC`'s and `VALIDATION`'s rules and `ErrorType.Handler` stay with R1228. Its node "The `@error` handlers are stated" is reworded to say what is left: this delivers the normalized text and these three refusals. In the walk itself `OUTBOX` answers no handler and no reason to reject; `ErrorChannel.hasValidationHandler` is the only reader of the list, and it looks for `VALIDATION`.

**The emitted router.**

* `ErrorRouter.Handlers` gains a third array, `outbox`, of `DatabaseMapping`, concatenated in match order as the other two are. `ErrorMappingsQuery` reads the kind as a handler of its own and `ErrorMappingsEmitter` fills the array.
* `isOutboxFailure` becomes a search answering the `OutboxEmitException` in the chain. `claim` declines a request rejection and a committed write first, as now, then:

```java
OutboxEmitException emit = outboxFailure(thrown);
if (emit != null) {
    SQLException driver = emit.writeStands ? null : firstSqlException(emit.getCause());
    if (driver != null) {
        for (Mapping mapping : handlers.outbox) {
            if (mapping.match(emit.getCause(), driver)) {
                return claimed(thrown, driver, mapping, handlers.container, env);
            }
        }
    }
    return null;
}
```

* It stays out of `outerKind`, which judges the outer exception by its own class; an emit's failure may sit under a service's exception.
* `OutboxEmitException` carries `writeStands`, which the companion that throws it sets: true for a success message whose stored `WrittenIn` is `AFTER_SERVICE` and for a continuation message, false for every other. `OwnedConnections.isServiceControlled` cannot answer it: it is true for a begin message, and false on the escape hatch, which runs no field scope.

## Tests

* **Dispatch, unit tier.** A new scenario document beside `error-handler-dispatch-order`, generated, whose emitted `claim` a test calls as `ErrorDispatchOrderTest` does: an `OUTBOX` handler claims its state, by `sqlState` and by `code`; a bare `DATABASE` handler, one on the same state and a `GENERIC` catch-all, all declared first, do not; an `OUTBOX` handler does not claim the field's own write failing with its state; an emit with no `SQLException` is unclaimed; an emit under a service's own exception is claimed, and `matches` does not read that exception's text; an emit whose write stands is unclaimed. The type choice and `message` are asserted with each claim.
* **Defects.** A document per code with a legal twin, `DATABASE` and `OUTBOX` both, and `VALIDATION` where the rule covers it. The legal twins include `className: null` and `className: ""`, and a tab as the only text of a `sqlState` is refused on `OUTBOX` as naming nothing. The cases of rules 3 and 4 in `GraphitronSchemaBuilderTest` move here. `ERRORS_FIELD_HANDLERS_REPEATED` gains two `OUTBOX` handlers on one state, and the `DATABASE` and `OUTBOX` pair that is legal. The entry-grain document `undecided/error-handlers` gains the fourth kind, and `error-handler-source` its class.
* **Requests, execution tier.** The function fixture (`outbox-function.graphqls`) gains a list insert like the Goal's, and `outbox_emit` refuses a payload over a small limit with `OB001`:
  * the refused call answers `TooManyFilms` with its description and no top-level error, and no film is written, on the owned path and on the escape hatch;
  * a call under the limit writes its films and its message;
  * the field's `@outbox(on: ERROR)` message carries `$error.__typename` as `TooManyFilms`;
  * a message a deferred constraint refuses at COMMIT is not claimed by an `OUTBOX` handler on its state.
* **Service-owned transactions, execution tier.** Beside `OutboxBeginExecutionTest.aContextMessageThatFailsToWrite_...`, on fields with an `OUTBOX` handler on the state: a refused begin message is claimed and the service wrote nothing; a refused continuation message and a refused success message each answer the redacted error with the service's rows standing, the success message on the escape hatch too. These are what show each companion setting `writeStands`. Refusing the continuation alone needs a trigger of its own in `init.sql`.
* `OutboxPipelineTest` matches the text `ErrorRouter.OutboxEmitException(e)` in two places, which the new argument breaks. Both assertions are deleted: `docs/architecture/how-to/testing.adoc` bans matching generated bodies, and the requests above cover the behaviour.
* `OutboxFailureExecutionTest.anUnclaimedFailure_...` is unchanged and still passes.

## User documentation (first-client check)

`error.adoc`, the `handler` row, after `DATABASE`:

> `OUTBOX` matches a message the database refused when an xref:outbox.adoc[`@outbox`] field wrote it, by the `sqlState` or `code` of the first `SQLException`. It needs one of the two.

`error.adoc`, § Constraints:

> * A failed outbox message is offered to the channel's `OUTBOX` handlers only, and an `OUTBOX` handler is offered nothing else. A `DATABASE` handler naming the same state, or a `GENERIC` catch-all, does not take it.

`outbox.adoc`, § When. The sentence "the error is logged and redacted, and no `@error` channel can claim it, since an outbox fault is not business data" becomes:

> If the emit fails, the field fails and rolls back, its write included, and the error is logged and redacted: most outbox faults are not the client's to know about. Where your outbox refuses a message because of what the client sent, name the state it raises in an `OUTBOX` handler, and the client gets that error in the payload instead:
>
> _(the Goal's example)_
>
> Give the handler a `description:`. Without one the client reads the driver's own message, which on PostgreSQL names the function and the line that raised it. Only the state you name is claimed; every other outbox failure stays redacted.
>
> On a field whose `@service` says `transactionControl: SERVICE`, a message refused after the service committed gets the redacted error whatever the handlers say: the service's rows stand, and an error in the payload would tell the client that nothing was written.

`outbox.adoc`, § On failure, a sentence:

> A refused message an `OUTBOX` handler claimed is `$error` like any other. The `ERROR` message goes to the same outbox, so leave out of it what made the first one too large, or it is refused too and only logged.

`how-to/error-channel.adoc` shows the fourth route in its dispatch listing and names `OUTBOX` among the kinds. The PostgreSQL sentence is measured: a PL/pgSQL function raising `OB001` through pgjdbc 42.7.7 gives `getSQLState()` `OB001` and a message ending in `Where: PL/pgSQL function emit_probe(character varying,jsonb) line 1 at RAISE`.

## Decisions owed

Both are Alf's or Filip's to sign off before a page changes.

* **The documented rule goes.** `outbox.adoc` § When moves from "no `@error` channel can claim a failed emit" to "only a handler that names its state as an outbox refusal can". The rule is on no page under `docs/architecture/`.
* **Rule 4.** A message refused after a service committed is never claimed, which keeps the passage in `runtime-extension-points.adoc` as it is. The alternative is under "Other solutions we've considered".

## Retired vocabulary

* `graphitron_ast_error_database_handler_entry`, and "DATABASE handler" where it names that table
* `isOutboxFailure`
* `ErrorMappingsQuery.text`
* "no `@error` channel can claim it", "an outbox fault is not business data", and the same rule paraphrased in the javadoc of `claim` and `OutboxEmitException`

## Relation to other items

* **R1167** (`error-dispatch-matches-graphitron-9`, In Progress) owns the same `claim` method. Its dispatch has landed and its rework is tests and the item body; this lands after it.
* **R1168** (`shadowed-error-handler-is-reported`, Ready) reports a handler an earlier one shadows. `OUTBOX` is a kind of its own in that order: it shadows, and is shadowed by, `OUTBOX` handlers only.
* **R1171** (`error-channel-default-member`, Backlog) gives unclaimed database errors a default member. A failed emit is not one of them: `claim` answers it before that point.
* **R1228** (`emitters-read-the-store`): see "The refusals are stored defects" above.

## Other solutions we've considered

* **Any `DATABASE` handler whose `sqlState` matches claims the failure**, the issue's first suggestion. It changes schemas that exist: a handler on `23503` would start answering for the outbox table's own constraints and tell the client something untrue, against "Existing schemas keep working" (`docs/graphitron-principles.adoc`).
* **The `<outbox>` block lists the SQLSTATEs that are the client's doing**, the issue's second suggestion. It states one intention in two places, the pom and the schema, and listing a state would offer it to every bare `DATABASE` handler and `GENERIC` catch-all of every errors field.
* **A marker on a `DATABASE` handler** (`from: OUTBOX`). The kind already says which throws a handler is offered, and the other kinds would each have to refuse the argument.
* **Claiming a message refused after the service committed as well.** The manual already says such a field keeps what its service committed when it fails, claimed or not. But there the service itself failed, and here it succeeded: the client would be told to repeat finished work. It can be allowed later without breaking a schema; the reverse cannot.
* **Claiming nothing at all on a field whose service owns its transactions.** Simpler to say, and untrue of a refused begin message, which leaves nothing standing.

## Architect consultation

`principles-architect`, on 2026-12-23. It read the code and ran nothing.

* **On taking the item up and on the opt-in.** It backed the `OUTBOX` kind over the three alternatives. Taken as given: one stored relation for both SQL kinds, the shared rules as stored defects with their walk arms deleted, blank text counting as none, exclusive dispatch, keeping the test out of `outerKind`, `matches` not reading a service's exception. It raised that a claim on a `transactionControl: SERVICE` field can describe a write that stands, and asked whether an `OUTBOX` handler no emit can reach is reported; it is not, for the reason under "The rule".
* **Before handover, on this text.** It found that the first draft excluded begin messages for a reason that is false of them; rule 4 now follows what stands. Also taken: `className` null or blank stays legal and the rule covers `VALIDATION`, blank means the same in SQL as in Java, `GENERIC`'s texts are normalized too, the messages keep the walk's fixes, the two `OutboxPipelineTest` assertions go, and the begin and continuation tests are added. Nothing it raised was declined.
