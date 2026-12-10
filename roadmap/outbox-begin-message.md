---
id: R1256
title: "@outbox can write a message when a mutation field begins its writes, so a change-data-capture reader has the context before the row changes"
status: Backlog
bucket: feature
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# @outbox can write a message when a mutation field begins its writes, so a change-data-capture reader has the context before the row changes

## Goal

A mutation field can carry `@outbox(on: BEGIN, ...)`, a message graphitron writes in the field's own transaction before any statement that writes for the field, so it commits or rolls back with the field's writes. A reader of the database's change stream (change data capture, CDC: a relay that reads row changes from the PostgreSQL write-ahead log) then meets the message before the row changes it describes, and can interpret them as they stream with the context the message carries: who acted, through which operation, on which object. The field's existing `on: SUCCESS` message, written after the write in the same transaction, is the last of the field's messages and carries what the write produced. Only fields that carry the directive get a begin message; nothing changes for a field without one.

Today (`facts/scenarios/outbox-two-events`) a field's messages are all written after its write:

```graphql
type Mutation {
  createFilm(in: FilmCreateInput!): Film
    @mutation(typeName: INSERT)
    @outbox(event: "FilmCreated",
            argMapping: "filmId: $result.id, title: in.title, languageId: in.languageId")
}
```

When this lands, the same field can open its writes with a message of its own, read from what is known before the write:

```graphql
type Mutation {
  createFilm(in: FilmCreateInput!): Film
    @mutation(typeName: INSERT)
    @outbox(on: BEGIN, event: "FilmCreating",
            argMapping: "title: in.title, actor: $session.userId")
    @outbox(event: "FilmCreated",
            argMapping: "filmId: $result.id, title: in.title, languageId: in.languageId")
}
```

## The consumer, and what it needs

The consumer is FS admissions' event log, which derives its events from CDC on the PostgreSQL WAL. A row change says what changed but not who changed it or why, because the actor lives in session settings, which the WAL does not record. The event log wants the context first in the field's transaction, so a reader can enrich each row change as it arrives instead of buffering the transaction to its end, and it wants the closing message able to carry data the write produced (and later, related data the write did not change; see Relation to other items).

It wants this per field, not for every mutation: a field opts in by carrying the directive. Logical decoding delivers a transaction's changes in WAL order, and within one transaction WAL order is statement order, so a message written before the field's first writing statement is decoded before every row change that statement and the later ones make.

## User documentation (draft)

The draft below is the change to `docs/manual/reference/directives/outbox.adoc`; the other pages it touches are listed under Implementation.

> **SDL signature**
>
> ```graphql
> directive @outbox(event: String, argMapping: String, on: OutboxOutcome = SUCCESS) repeatable on FIELD_DEFINITION
> enum OutboxOutcome { BEGIN, SUCCESS, ERROR }
> ```
>
> | Name | Default | Description |
> |---|---|---|
> | `event` | the field's coordinate (`Mutation.createFilm`), followed by `.begin` on a `BEGIN` message and `.failed` on an `ERROR` message | … |
> | `on` | `SUCCESS` | When the message is written: `BEGIN`, in the field's transaction before the field writes; `SUCCESS`, in the field's transaction after the write succeeds; `ERROR`, after the field's transaction rolled back. |
>
> **Begin messages.** `@outbox(on: BEGIN)` is written in the field's transaction, before the statement that makes the field's write, or before the service runs on a `@service` field. It commits with the field's writes and rolls back with them, so a begin message exists only for a call whose transaction committed. A reader of the database's change stream sees it ahead of every row change the field made, which is what it is for: put in it what a reader needs to interpret those changes (who acted, the operation, the object the call is about). A field may carry a begin message without a success message.
>
> A begin message is written before anything is known about the outcome, so it reads only what is known then: the field's arguments, `$session` members and `$scope`. `$result` and `$error` on a `BEGIN` message are refused at build (`ARGMAPPING_SOURCE_MISFIT`). The common `<payload>` goes on begin messages as on every other.
>
> A begin message does not promise a success message. A call that wrote no rows (an `UPDATE` or `DELETE` that matched nothing, or an `UPDATE` whose input sets no column) writes its begin message and commits, and writes no success message, as today. The transaction's commit is what ends the field's changes in the change stream; a reader that needs to know where a field's changes end reads the transaction boundary, not the success message.
>
> Begin messages need the field's own transaction. On a `@service` field with `transactionControl: SERVICE` there is none (the service commits as it goes), and `on: BEGIN` there is refused at build (`OUTBOX_BEGIN_WITHOUT_FIELD_TRANSACTION`). On the escape hatch (`Graphitron.newGraphQL()` with your own `DSLContext`) the transaction is yours, so what you wrote in it before the field ran comes before the begin message.

The `How-to: Relay outbox messages` page gains one paragraph: on graphitron's owned connections, messages and row changes of one field share a transaction id; a `BEGIN` message, when the field has one, is the first of them in WAL order; a committed transaction can hold a begin message and nothing else from the field, when its write wrote no rows. Its "one call writes rows of one outcome only" becomes: a committed call writes its begin and success messages, a rolled-back call its failure messages only.

## Design

### The directive and the store

`BEGIN` is a third value of `OutboxOutcome`. It names a moment rather than an outcome; the enum keeps its name because a schema writes only its values (`on: BEGIN`), and a type rename buys nothing an author sees. In the store the moment is carried where every reader already looks for it: `graphitron_outbox_message.written_in`, the column whose comment says it is "the one fact the emitter, the key rule, the defects and the docs read, rather than each working the timing out from the outcome". A begin message gets a value of its own there, `BEFORE_WRITE`: in the field's transaction, before its write.

A `BEGIN` application is captured as every `@outbox` is (`GraphitronFieldEntries.outboxes` into `graphitron_ast_outbox_entry`, `outcome_ref = 'BEGIN'`) and derived by `Outboxes.derive` into `graphitron_outbox_message` with `outcome = 'BEGIN'` and `written_in = 'BEFORE_WRITE'`. Changes on the store side:

* `graphitron_outbox_message_rule.sql`: the outcome filter admits `BEGIN`; the `written_in` CASE gives `BEGIN` the value `BEFORE_WRITE` unconditionally, ahead of the arm that gives `SERVICE_COMMIT` to a service that owns its transactions; the default event is the coordinate followed by `.begin`. The existing duplicate rule (one `@outbox` per outcome on a field may leave `event` out) applies unchanged.
* `graphitron-model.sql`, `graphitron_outbox_message`: `CHECK (outcome IN ('BEGIN','SUCCESS','ERROR'))`; `written_in` admits `BEFORE_WRITE`; a new `CHECK ((outcome = 'BEGIN') = (written_in = 'BEFORE_WRITE'))` beside the `ERROR`/`AFTER_FIELD` one. The `outcome` comment stops calling the value "the outcome the message is written on", and the `written_in` comment gains the `BEFORE_WRITE` arm.
* `graphitron_outbox_key_rule.sql` is unchanged in shape: its `$result` arms are gated on `written_in = 'FIELD_TRANSACTION'` and its `$error` arm on `ERROR`, so a `BEFORE_WRITE` message resolves arguments, `$session` and `$scope` and nothing else, as the rule's comment ("gated on when the message is written, not on its outcome") intends.
* `graphitron_outbox_entry_defect_pair_rule.sql`: `ARGMAPPING_SOURCE_MISFIT` gains a timing arm for `BEFORE_WRITE`, beside the existing `AFTER_FIELD` and `SERVICE_COMMIT` ones, with the reason "a begin message is written before the field writes", covering `$result` and `$error`.
* A new defect, `OUTBOX_BEGIN_WITHOUT_FIELD_TRANSACTION`, raised by `graphitron_outbox_entry_defect_rule.sql` on a `BEGIN` message whose field's service owns its transactions (`graphitron_occurrence_producer_service.owns_transactions`), with a row in the defect catalogue in `graphitron-model.sql` beside `OUTBOX_NOT_A_WRITE` and its page under `defects/`.
* `directives.graphqls`: the `BEGIN` value and its description; the directive's description, which says a message is written when a write succeeds; and the `on` description, which also loses its stale sentence that `ERROR` is not generated yet. The `OUTBOX_NOT_A_WRITE` catalogue description ("An @outbox writes a message when a write succeeds") gets the same correction.

### Where the message is written

Graphitron already writes a `SUCCESS` message inside the write's transaction body: the write is wrapped in `OwnedScope.transactionResult`, which renders `inTransaction(dsl, tx -> { written = <write>; outbox<Field>(tx, env, written); return written; })`, and `ServiceEmission.written` renders the same around `host.body(env, DSL.using(tx))`. The begin message is the same body's first statement: `outboxBegin<Field>(tx, env)` before the write, or before `host.body(...)`. At that point the generated code knows the field statically and holds `env`, so arguments, `$scope.alias` and `$scope.operationName` read as they do for a success message, and `$session` reads through the same guarded accessor.

* `OutboxQuery`: `WrittenIn` gains `BEFORE_WRITE` and `Outcome` gains `BEGIN`; `Row` gains `beginMessages()` beside `successMessages()` and `failureMessages()`, and one predicate, true when the row has begin or success messages (the messages written in the field's transaction), which both emission sites read instead of testing `successMessages()` themselves. Today `TypeFetcherGenerator.outboxHook` filters on `!row.successMessages().isEmpty()` and `ServiceEmission.Outbox.writesSuccess()` gates the service wrapper; with those gates as they are, a field with only a begin message would get no hook and no wrapper, and its message would never be placed.
* `OutboxEmitter` renders the begin companion as it renders the success companion, for both the table and the function target, without the `written` parameter and without the no-rows return: the begin message is written before there are rows to count. The success companion is rendered only when the field has success messages.
* `TypeFetcherGenerator`: the `OutboxHook` seam gains `callBefore()` beside `callAfter(written)`, and the two renderers it reaches place it as the transaction body's first statement: `renderTransactionalKeyFetch` (which the single-row, encoded and re-entry callers go through) and `perRowLoop` (the bulk insert and the bulk delete), where it runs once before the loop, not once per row.
* `ServiceEmission.written` renders the begin call before `host.body(...)`.

What precedes the begin message in the field's transaction is reads only: the key lookup, the length check, the re-entry guard and the dialect and empty-input guards run before the transaction body and write nothing, and the session mount runs in autocommit before the field's transaction opens. A `@service`'s nested transactions are savepoints inside the body, after the begin call. A `@service` that writes through a connection of its own is outside the transaction, as the page already says for success messages.

### What follows from the placement

* **Failure.** A field that fails rolls its begin message back with its writes; its `ERROR` messages are written after the rollback as today. That includes a `@service` whose input a `VALIDATION` handler refuses after the begin call ran: the refusal rolls the field back, begin message included. A failure message is never preceded by a committed begin message from the same call.
* **No rows.** A write that matched nothing, or an `UPDATE` with nothing to set, commits its begin message and writes no success message. The field still commits, as today; rolling it back instead would change what a client sees on a not-found key and fire `ERROR` messages for it.
* **Several connections.** The begin message is written on the write's own transaction, the one the success message is written on. Other connections the field enlists (child reads under its payload) carry neither.
* **`ROLLBACK_ONLY`.** Under the rollback-everything development mode the begin message is written in the operation's transaction and discarded with everything else, like every other message.
* **Escape hatch.** With a caller-supplied `DSLContext` the begin message is written inside the same `inTransaction` body as the success message, and a `$session` source fails at request time, as it does for a success message. The transaction is the caller's, so the WAL ordering guarantee is stated for owned connections only.

## Implementation

* `graphitron-model`: `directives.graphqls`; `graphitron-model.sql` (`graphitron_outbox_message` checks and comments, the defect catalogue row and the `OUTBOX_NOT_A_WRITE` description); `graphitron/outbox/graphitron_outbox_message_rule.sql`, `graphitron_outbox_entry_defect_rule.sql`, `graphitron_outbox_entry_defect_pair_rule.sql`; the defect page for `OUTBOX_BEGIN_WITHOUT_FIELD_TRANSACTION` and the new arm on `ARGMAPPING_SOURCE_MISFIT.adoc`.
* `graphitron`: `OutboxQuery` (`WrittenIn.BEFORE_WRITE`, `Outcome.BEGIN`, `Row.beginMessages()` and the shared predicate); `OutboxEmitter` (the begin companion); `TypeFetcherGenerator` (`OutboxHook.callBefore()` placed by `renderTransactionalKeyFetch` and `perRowLoop`, and `outboxHook` reading the shared predicate); `ServiceEmission` (`written` and the `Outbox` gate).
* Fixtures: in `graphitron-sakila-db` `init.sql`, an `lsn pg_lsn DEFAULT pg_current_wal_insert_lsn()` column on `outbox`, and a probe table of its own with the same column for the execution test to write; in the sakila example schema, a mutation field on the probe table carrying a `BEGIN` and a `SUCCESS` message, and one carrying a `BEGIN` message only.
* Docs: `docs/manual/reference/directives/outbox.adoc` (description, signature, parameters, "Where a value comes from", When, On failure, Constraints, the relay section) from the draft above; `docs/manual/reference/mojo-configuration.adoc` § Transactional outbox (the `<payload>` goes on begin messages too); `docs/manual/how-to/relay-outbox-messages.adoc` (the paragraph above); `docs/manual/reference/directives/service.adoc` § transaction demarcation (begin messages are refused under `transactionControl: SERVICE`); the manual example `examples/outbox.graphql` gains a `Begin` fragment.

## Tests

* **Fact documents.** `facts/scenarios/outbox-begin.graphqls`: a field with `BEGIN` and `SUCCESS` messages and a field with a `BEGIN` message only; `graphitron_outbox_message` holds the `BEGIN` rows with `written_in = BEFORE_WRITE` and the `.begin` default event, and `graphitron_outbox_key` the argument, `$session` and `$scope` keys. `facts/defects/outbox-begin-misfits.graphqls`: `$result` and `$error` on a `BEGIN` message each give `ARGMAPPING_SOURCE_MISFIT` with the begin reason. `facts/defects/outbox-begin-service-commit.graphqls`: `on: BEGIN` on a service that owns its transactions gives `OUTBOX_BEGIN_WITHOUT_FIELD_TRANSACTION`.
* **Unit tier.** The begin companion is emitted code, so it is compiled and called, beside `OutboxArgumentEmitterExecutionTest` and `OutboxFailureEmitterExecutionTest` in `graphitron/src/test/java/no/sikt/graphitron/emit/`: an `OutboxBeginEmitterExecutionTest` that runs it against the table and the function target and reads back the message's type and payload.
* **Execution** (sakila):
  * The probe field with a `BEGIN` and a `SUCCESS` message: both messages and the probe row share one transaction id (`MutationScopeExecutionTest.transactionIds` reads `xmin`), and the begin message's `lsn` is lower than the probe row's, which is lower than the success message's. Each `lsn` is the WAL insert position when its row's default was evaluated, before the row's own WAL record, and one backend's statements are sequential, so this pins the begin message ahead of the written row, which is what the reader relies on.
  * The begin-only probe field: its message is written and committed.
  * A delete of a key that is not there: the begin message is committed and no success message is.
  * A failing write (the existing foreign-key case): no begin message survives; the `ERROR` message is written alone.
  * A `@service` field (`ServiceOutboxExecutionTest`): the begin message precedes the rows the service writes, in the same transaction. The same field with input a `VALIDATION` handler refuses: no begin message survives, and the `ERROR` message is written.
  * The function target (`OutboxFunctionExecutionTest`): the begin message reaches `outbox_emit`.
  * `ROLLBACK_ONLY`: the begin message is discarded with the operation.

## Relation to other items

* **R1113** (`@outbox`, In Review) is the directive this extends. Its "Later extension: related data as of the transaction" is how the closing message comes to carry related data the write did not change (a `@reference` path in `$result` becomes a join in the message's own `SELECT`); this item does not need it and does not block it.
* **R1129** (a consumer hook in every writing transaction, Spec, parked) serves the same consumer from the other side: no annotation, every mutation transaction that writes, including the several transactions a service that owns its transactions commits. This item is the per-field, schema-declared form; a field that needs a context message under `transactionControl: SERVICE` is R1129's case, which is why this item refuses it rather than approximating it. With both in a build, R1129's listener sees the begin message's insert as the transaction's first write, so the order is the hook's message, the begin message, then the rows.
* **R1201** (`@outbox` events are schema types, Backlog) changes how a message's body is built, not when it is written. A typed begin event reads no `$result`, as a typed `ERROR` event reads none, so its open question on `ERROR` messages covers `BEGIN` too; and its removal of the coordinate default takes the `.begin` default with it.

## Other solutions we've considered

* **Carry the moment on `outcome` alone, with `BEGIN` written in `FIELD_TRANSACTION`.** Every reader that gates on `written_in` (the `$result` arms of the key rule, the pair rule, the emitter) would have to add a test on the outcome, and a begin message on a service that owns its transactions would derive `SERVICE_COMMIT`, a value that means the last statements before a commit.
* **Write the begin message where the field's transaction opens** (the carrier's `enlist`). The carrier has neither the field's coordinate nor its `DataFetchingEnvironment` there, so it cannot read arguments or `$scope`; it opens for fields that only read; and it opens once per connection.
* **Write it just before the field's first write, found by an `ExecuteListener`** (R1129's mechanism). Needed when the write is not known statically. For a field that carries the directive it is: the generated transaction body is the write, so its first statement is the place.
* **Roll the begin message back when the write matched nothing**, with a savepoint around the write. Costs a savepoint on every call of the field to remove a message from the not-found case, which the transaction boundary already lets a reader handle; `MutationScopeExecutionTest` pins that a generated write takes no savepoint inside the field.
* **Always write the success message when the field has a begin message**, rows or not. Makes a success message's meaning depend on whether the field also has a begin message, and a success message with every `$result` key absent says nothing the commit does not.
* **A separate directive** (`@outboxBegin`). Every rule of `@outbox` (the channel, the common payload, events, duplicates, the defects) would be stated twice; the moment is a value of the existing `on` argument.
* **Prove the order with logical decoding** (a replication slot read in the test). The direct proof, but the test database does not run with `wal_level=logical`; the `lsn` default gives the same ordering fact from inside the transaction.

## Open questions

* Whether the consumer accepts a committed begin message in a transaction whose write wrote no rows. The plan writes it, for the reasons above; a consumer that cannot accept it would need the savepoint alternative. A consumer decision, not a design fork.
