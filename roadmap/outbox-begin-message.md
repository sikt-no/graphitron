---
id: R1256
title: "A mutation field with @outbox writes a begin message before its writes, so a change-data-capture reader has the context before the row changes"
status: Spec
bucket: feature
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# A mutation field with @outbox writes a begin message before its writes, so a change-data-capture reader has the context before the row changes

## Goal

Every mutation field that carries `@outbox` writes a *begin message* in its transaction before any statement that writes for the field, whether or not the field says anything about it. What a begin message carries is configured once, in the plugin's `<outbox>` block, and a field can override it with `@outbox(on: BEGIN, ...)`. A `@service` that commits its own transactions gets the begin message as the first statement of the first transaction it opens, and a *continuation message* as the first statement of each later one: the same context under an event of its own, with the operation's execution id linking it to the begin message. A reader of the database's change stream (change data capture, CDC: a relay that reads row changes from the PostgreSQL write-ahead log) can then rely on one rule: every transaction graphitron writes for a field with `@outbox` has a context message before its first row change, and a transaction without one, whatever wrote it, has no context. A reader that meets a row change before any context message knows at once that the transaction has none, instead of buffering every transaction to its end. The field's success or failure message ends the call's messages. A mutation field without `@outbox` writes no messages, as today.

Today (`facts/scenarios/outbox-two-events`) a field's messages are all written after its write:

```graphql
type Mutation {
  createFilm(in: FilmCreateInput!): Film
    @mutation(typeName: INSERT)
    @outbox(event: "FilmCreated",
            argMapping: "filmId: $result.id, title: in.title, languageId: in.languageId")
}
```

When this lands, the same schema, with a begin message configured,

```xml
<outbox>
  <table>outbox</table>
  <payload>execution: $scope.executionId, operation: $scope.operationName</payload>
  <begin>
    <event>Context</event>
    <payload>actor: $session.userId</payload>
  </begin>
</outbox>
```

writes a `Context` message carrying `actor`, `execution` and `operation` before the film row, and `FilmCreated` after it, in the same transaction. A field whose context needs one of its own arguments overrides the configured begin message:

```graphql
type Mutation {
  createFilm(in: FilmCreateInput!): Film
    @mutation(typeName: INSERT)
    @outbox(on: BEGIN, argMapping: "actor: $session.userId, title: in.title")
    @outbox(event: "FilmCreated",
            argMapping: "filmId: $result.id, title: in.title, languageId: in.languageId")
}
```

## The consumer, and what it needs

The consumer is FS admissions' event log, which derives its events from CDC on the PostgreSQL WAL. A row change says what changed but not who changed it, because the actor lives in session settings, which the WAL does not record. On every event the log reads the actor type, the actor, the application and an on-behalf-of applicant, all session data; it reads an object id only to choose between several messages in one transaction, and field data in two cases (a document number the row change lacks). It never derives an event from a context message alone.

What it needs is an invariant rather than an option: *a transaction has either no context, or a context message before its first row change.* With that, a transaction whose first row change is not preceded by a context message has none, and the reader derives its events at once as having an unknown actor. Changes made without a mutation (direct SQL, migrations, replication, jobs) are context-less and handled that way. A begin message each field opts into would let a field break the invariant by omission, and the reader would have to buffer every transaction to its end again; so every field that writes messages at all writes a begin message. Logical decoding delivers a transaction's changes in WAL order, and within one transaction WAL order is statement order, so a message written before a transaction's first writing statement is decoded before every row change in it.

Some of its services commit several times on purpose: the change first, a recalculation after it, so the change stands if the recalculation fails. Each is a transaction of its own in the WAL, delivered in commit order among other sessions' transactions, and nothing in the WAL says which connection wrote it. The recalculation needs the actor as much as the change does, so each of those transactions carries a context message too. The reader holds no state across transactions: it acknowledges the begin message's transaction before the next one arrives, and after a restart between the two it would have nothing to remember. So each later transaction restates the begin message's context, and carries the operation's execution id, which the reader stores on each event so the transactions of one call are grouped when the events are read rather than held in the reader.

The end of a transaction's changes is its commit, not its last message. Deferred constraint triggers run during `COMMIT`, after the field's success message, and can write or delete rows (opptak has four, on its replica tables, that delete a row just inserted). The success message carries what is known after the write; it does not close the transaction's row changes.

The event log accepts a committed begin message in a transaction whose write wrote no rows: it holds no row change, so nothing is derived from it.

## User documentation (draft)

The draft below is the change to `docs/manual/reference/directives/outbox.adoc` and `docs/manual/reference/mojo-configuration.adoc`; the other pages it touches are listed under Implementation.

> **SDL signature**
>
> ```graphql
> directive @outbox(event: String, argMapping: String, on: OutboxOutcome = SUCCESS) repeatable on FIELD_DEFINITION
> enum OutboxOutcome { BEGIN, SUCCESS, ERROR }
> ```
>
> | Name | Default | Description |
> |---|---|---|
> | `event` | on `SUCCESS` the field's coordinate (`Mutation.createFilm`), on `ERROR` the coordinate followed by `.failed`, on `BEGIN` the configured begin event, else the coordinate followed by `.begin` | … |
> | `on` | `SUCCESS` | When the message is written: `BEGIN`, before the field writes; `SUCCESS`, after the write succeeds; `ERROR`, after the field failed. |
>
> **Begin messages.** A field with `@outbox` writes a begin message in its transaction before the statement that makes the field's write, or before the service runs on a `@service` field. It commits with the field's writes and rolls back with them. A reader of the database's change stream sees it ahead of every row change the field made, so it is where the context of those changes goes: who acted, the operation, the object the call is about. Every field with `@outbox` writes one, so a reader can tell a transaction with context from one without by what comes first.
>
> What a begin message carries is configured in the `<outbox>` block's `<begin>` element. On one field, `@outbox(on: BEGIN, event: ..., argMapping: ...)` replaces it: its `argMapping` instead of the configured one, its `event` if it names one. A field carries at most one `on: BEGIN`. The common `<payload>` goes on begin messages as on every other.
>
> A begin message is written before anything is known about the outcome, so it reads only what is known then: the field's arguments, `$session` members and `$scope`. `$result` and `$error` on a `BEGIN` message are refused at build (`ARGMAPPING_SOURCE_MISFIT`). An id the write generates (the key of an inserted row) cannot be in it; a begin message for an insert names the object only by what the client sent.
>
> A begin message does not promise a success message. A call that wrote no rows (an `UPDATE` or `DELETE` that matched nothing, or an `UPDATE` whose input sets no column) writes its begin message and commits, and writes no success message, as today. The end of a field's changes in the change stream is the transaction's commit, not its success message: deferred constraint triggers run at commit, after the success message.
>
> **A service that commits its own transactions** (`transactionControl: SERVICE`). The service may commit several times, and each commit is a transaction of its own. When the service opens its first transaction on the `DSLContext` it was handed, graphitron writes the begin message as that transaction's first statement; each later transaction it opens gets a *continuation message* as its first statement. Every transaction the service opens therefore has a context message ahead of everything the service does in it, whether it writes or only reads. A continuation message carries what the field's begin message carries, the configured begin payload or the field's own `on: BEGIN` mapping, evaluated again in its transaction, under the begin message's event followed by `.cont`; the build requires the common `<payload>` to read `$scope.executionId` when any field can write a continuation message, so a reader can group the transactions of one call. A transaction the service rolls back takes its message with it, and if that was the begin message, the next transaction gets the begin message instead. A nested transaction gets no message of its own: it is inside one that has. If a context message fails to write, the transaction is rolled back and the service's call that opened it fails.
>
> The service writes through the `DSLContext` it was handed, inside a transaction it opened on it. A write through a connection of the service's own is not supported in a service whose field carries `@outbox`, and a write outside any transaction commits on its own with no context, as graphitron already warns.
>
> When the field has ended, graphitron writes its success messages in a transaction of their own on the field's connection, if the service committed a transaction, and they read what the service returned (`$result`). If they fail to write, the field fails and its failure messages follow. A field that failed writes its failure messages, after whatever its service had already committed.
>
> On the escape hatch (`Graphitron.newGraphQL()` with your own `DSLContext`) the transaction is yours, so what you wrote in it before the field ran comes before the begin message. A service that commits its own transactions there gets no context messages, and its success messages are written after it returns, in a transaction of their own.
>
> **`$scope.executionId`** (in "Where a value comes from"): the id graphql-java gave the operation, the same for every message of every field in it; it is unique as far as the configured `ExecutionIdProvider` makes it (by default a UUID). The mutation fields of one operation run one after another, so a reader matching a continuation message to the latest begin message with its execution id finds its own field's.

> **`<outbox>`, `<begin>`** (mojo configuration). What every begin message carries, unless a field overrides it:
>
> ```xml
> <outbox>
>   <function>sporing.sporing_endring</function>
>   <payload>kjoring: $scope.executionId, felt: $scope.coordinate, operasjon: $scope.operationName</payload>
>   <begin>
>     <event>Kontekst</event>
>     <payload>aktor: $session.aktor</payload>
>   </begin>
> </outbox>
> ```
>
> `<event>` names the begin message's event; without it a begin message's event is the field's coordinate followed by `.begin`. `<payload>` is an argMapping, read like the common `<payload>`: `$scope` and `$session.<member>` only, since it goes on every field's begin message. The common `<payload>` is added to it, and a key in both fails the build. Without `<begin>`, every field with `@outbox` still writes a begin message, carrying the common `<payload>` only. Every begin message may share one event, and so may every continuation message: the schema-wide rule that two `@outbox` cannot share an event covers `SUCCESS` and `ERROR` messages, not context messages.

The `How-to: Relay outbox messages` page gains a section on reading context: on graphitron's owned connections, every transaction written for a field with `@outbox` has a begin or continuation message before its first row change; a transaction whose first row change comes before any such message has no context; a continuation message carries the same context as its begin message, and the execution id in the common payload groups the transactions of one call; a transaction ends at its commit, and row changes between the success message and the commit are the commit's (deferred triggers); a committed transaction can hold a begin message and nothing else from the field, when its write wrote no rows. Its "one call writes rows of one outcome only" becomes: a committed call writes its context messages and its success messages, a failed call its failure messages, after whatever its service had already committed.

## Design

### The directive, the configuration and the store

`BEGIN` is a third value of `OutboxOutcome`. It names a moment rather than an outcome; the enum keeps its name because a schema writes only its values (`on: BEGIN`), and a type rename buys nothing an author sees. The continuation message has no `on:` value: no field overrides it.

Context messages are one grain, the coordinate: a field has exactly one begin message, and a field whose service owns its transactions one continuation message besides. They get a relation of their own rather than rows in `graphitron_outbox_message`, which is keyed by the directive application (`coordinate`, `ordinal`, a foreign key to `graphql_directive_application`, and the application's source position): a configured begin message and a continuation message have no application.

* `graphitron_outbox_context_message (graph_name, coordinate, kind)`, `kind` `BEGIN` or `CONT`, with the `event` and a nullable `applied_ordinal`, a foreign key to the field's `on: BEGIN` application: set when the field overrides its begin message, null when the row is derived from the configuration, which is the provenance a derived fact records. A row exists for every coordinate with at least one `@outbox` application (`BEGIN`), and for every such coordinate whose service owns its transactions (`graphitron_occurrence_producer_service.owns_transactions`) a second (`CONT`). The `BEGIN` event is the application's `event`, else the configured `<begin><event>`, else the coordinate followed by `.begin`; the `CONT` event is the `BEGIN` event followed by `.cont`. Derived by a rule beside `graphitron_outbox_message_rule.sql`, staged in `Outboxes.derive`.
* `graphitron_outbox_context_key`, keyed like `graphitron_outbox_key` but by `(coordinate, kind)`: an applied begin message's keys are its `argMapping`'s (arguments, `$session`, `$scope`); a configured begin message's are the begin payload's; a continuation message's are its begin message's. The common payload is added to each, as it is to every message.
* `graphitron_outbox_message` keeps `SUCCESS` and `ERROR` only; its outcome filter skips `on: BEGIN` applications, which the context relation holds.
* Configuration capture (`StoreEntries.outbox`): the `<begin>` element's event lands beside the target in `store_graph_outbox`, and its payload entries in `store_graph_outbox_payload_entry`, whose key `(graph_name, position)` gains the payload the entry belongs to, common or begin; `OutboxConfig` parses `<begin><payload>` as it parses `<payload>`, failing the configuration on a payload that does not parse.
* `$scope.executionId`: a fourth `$scope` member beside `coordinate`, `operationName` and `alias`. `$scope` is admitted at the outbox site only (`ArgMappingSigil.Site.admitsScopeSigil`), and the member list is literal in two rules today: the `SCOPE_MEMBER_UNKNOWN` `NOT IN` list in `graphitron_argmapping_pair_entry_defect_pair_rule.sql` and the `IN` list in `graphitron_outbox_key_rule.sql`; both gain it, as do the `SCOPE_MEMBER_UNKNOWN` catalogue description in `graphitron-model.sql` and its page (`defects/SCOPE_MEMBER_UNKNOWN.adoc`, "three members"). The stale mention of the tenant in `ArgMappingSigil.SCOPE_PREFIX`'s javadoc goes with it.
* Defects. A defect on a configured begin message or a continuation message is reported at each `@outbox` application of the field, as the common payload's defects are today; one on an applied begin message at that application.
  * `ARGMAPPING_SOURCE_MISFIT` (`graphitron_outbox_entry_defect_pair_rule.sql`) gains, as its first arm so no `$error` arm answers before it, `$result` or `$error` in an applied begin message's `argMapping`, with the reason "a begin message is written before the field writes".
  * `OUTBOX_PAYLOAD_INVALID` covers the begin payload as it covers the common one (a source other than `$scope` or `$session`; a repeated key, checked per payload; a key the begin payload shares with the common payload), and is raised at each `@outbox` application of a field with a continuation message when no common-payload entry of `store_graph_outbox_payload_entry` is bound to `$scope.executionId`.
  * A new `OUTBOX_BEGIN_REPEATED` on a field with more than one `on: BEGIN`, with a row in the defect catalogue in `graphitron-model.sql` beside `OUTBOX_NOT_A_WRITE` and a page under `defects/`.
* `$result` on a success message of a service that owns its transactions is admitted. The `SERVICE_COMMIT` arm of `ARGMAPPING_SOURCE_MISFIT` says it is refused because the message is "written before the service returns"; the message is now written after, so it reads the returned value as a success message in graphitron's own transaction does. The arm goes, and the `written_in` column comment's `SERVICE_COMMIT` arm becomes "a success message of a service that owns its transactions: after the field ends, in a transaction of its own".
* `directives.graphqls`: the `BEGIN` value and its description; the directive's description, which says a message is written when a write succeeds; and the `on` description, which also loses its stale sentence that `ERROR` is not generated yet. The `OUTBOX_NOT_A_WRITE` catalogue description ("An @outbox writes a message when a write succeeds") gets the same correction.

### Where the message is written, when graphitron owns the transaction

Graphitron already writes a `SUCCESS` message inside the write's transaction body: the write is wrapped in `OwnedScope.transactionResult`, which renders `inTransaction(dsl, tx -> { written = <write>; outbox<Field>(tx, env, written); return written; })`, and `ServiceEmission.written` renders the same around `host.body(env, DSL.using(tx))`. The begin message is the same body's first statement: `outboxBegin<Field>(tx, env)` before the write, or before `host.body(...)`. At that point the generated code knows the field statically and holds `env`, so arguments, `$scope` and `$session` read as they do for a success message.

* A new `OutboxContextQuery` reads `graphitron_outbox_context_message` and its keys, beside `OutboxQuery`. The emission sites' gates (`TypeFetcherGenerator.outboxHook`'s `!row.successMessages().isEmpty()`, `ServiceEmission.Outbox.writesSuccess()`) read whether the field has a begin message rather than testing success messages, so a field whose only `@outbox` is `on: ERROR` still gets its begin message placed. The success companion is rendered only when the field has success messages.
* `OutboxEmitter` renders the begin and continuation companions as it renders the success companion, for both the table and the function target, without the `written` parameter and without the no-rows return; `scopeLeaf` and its needs-flags read `executionId`.
* `TypeFetcherGenerator`: the `OutboxHook` seam gains `callBefore()` beside `callAfter(written)`, and the two renderers it reaches place it as the transaction body's first statement: `renderTransactionalKeyFetch` (which the single-row, encoded and re-entry callers go through) and `perRowLoop` (the bulk insert and the bulk delete), where it runs once before the loop, not once per row.
* `ServiceEmission.written` renders the begin call before `host.body(...)`.

What precedes the begin message in the field's transaction is reads only: the key lookup, the length check, the re-entry guard and the dialect and empty-input guards run before the transaction body and write nothing, and the session mount runs in autocommit before the field's transaction opens. A `@service`'s nested transactions are savepoints inside the body, after the begin call.

### Where the message is written, when the service owns its transactions

On a `@service` with `transactionControl: SERVICE` the field opens no transaction; the service opens and commits its own on the `DSLContext` graphitron hands it, `GraphitronTransactionProvider.warningAutocommitWrites(dsl)`, a configuration carrying graphitron's transaction provider, which is what opens each of the service's transactions. Today `ServiceEmission.serviceCommits` installs the success companion as the provider's `PreCommit` step (`beforeOutermostCommit`), which writes a success message before each outermost commit of a transaction the `transactionWrote` probe says wrote. That is replaced:

* **The step.** `PreCommit` and `beforeOutermostCommit` give way to one step interface installed on the provider around the service call and restored after it, the way `beforeOutermostCommit` is today: `outermostBegun(DSLContext tx)`, which the provider calls when it has opened an outermost transaction (autocommit off) and before it hands the transaction to the service, and `outermostClosed(boolean committed)`, which the provider calls when the outermost transaction commits or rolls back. A nested scope calls neither. If `outermostBegun` throws, the provider rolls the transaction back and the service's `transaction(...)` call fails with the outbox's own exception (`OutboxEmitException`); nothing of the service's has run in it.
* **Begin or continuation.** `serviceCommits` installs a step that writes the begin message until the call has one committed, and the continuation message after: `outermostClosed(true)` after a begin message makes it committed, `outermostClosed(false)` leaves it pending, so a begin message the service rolled back is written again in its next transaction.
* **The end.** After the field ends, `serviceCommits` writes the success messages in a transaction of their own on the field's connection when the call committed a transaction. This is what its escape-hatch branch (`provider == null`, `outbox.adoc` § When, last paragraph) already does after the service returns; both paths now write the success message that way, and the owned path differs only by the step. A success message that fails to write fails the field, and its failure messages follow through the carrier's registration (`OutboxEmitter.registration`), which is unchanged.
* **What goes.** The `transactionWrote` probe and `requireOutboxDialect`, which exists so the probe can run, are deleted with `PreCommit` and `beforeOutermostCommit`; `@outbox` on a service that owns its transactions is no longer limited to PostgreSQL and Oracle, and `service.adoc` says so.

### What follows from the placement

* **Failure.** A field that fails in graphitron's transaction rolls its begin message back with its writes; its `ERROR` messages are written after the rollback as today. That includes a `@service` whose input a `VALIDATION` handler refuses after the begin call ran. A service that owns its transactions keeps what it committed, context messages included, and its failure messages follow them.
* **No rows.** A write that matched nothing, or an `UPDATE` with nothing to set, commits its begin message and writes no success message. The field still commits, as today; rolling it back instead would change what a client sees on a not-found key and fire `ERROR` messages for it.
* **Several connections.** The begin message is written on the write's own transaction, the one the success message is written on. Other connections the field enlists (child reads under its payload) write nothing for the field.
* **`ROLLBACK_ONLY`.** Under the rollback-everything development mode every message is written in the operation's transaction and discarded with everything else.
* **Escape hatch.** With a caller-supplied `DSLContext` the begin message is written inside the same `inTransaction` body as the success message, and a `$session` source fails at request time, as it does for a success message. The transaction is the caller's, so the invariant is stated for owned connections only. A service that owns its transactions there runs on a provider graphitron does not own, so no step is installed and no context message is written; its success messages are written after it returns, as today.
* **Existing schemas.** Every field that carries `@outbox` today starts writing a begin message, a relay sees event types it has not seen before, and a service-owned field's success message moves from each commit to the end. The implementation commit is breaking (`feat(R1256)!`), its footer naming the new messages and the moved one.

## Implementation

* `graphitron-model`: `directives.graphqls`; `OutboxConfig` and `StoreEntries.outbox` (the `<begin>` element); `graphitron-model.sql` (`graphitron_outbox_context_message`, `graphitron_outbox_context_key`, the payload-entry key, the `written_in` comment, the `OUTBOX_BEGIN_REPEATED` catalogue row, and the `OUTBOX_NOT_A_WRITE` and `SCOPE_MEMBER_UNKNOWN` descriptions); `Outboxes.derive` and the context rules beside `graphitron/outbox/graphitron_outbox_message_rule.sql`; `graphitron_outbox_message_rule.sql`, `graphitron_outbox_key_rule.sql`, `graphitron_outbox_entry_defect_rule.sql`, `graphitron_outbox_entry_defect_pair_rule.sql`, `graphitron_argmapping_pair_entry_defect_pair_rule.sql`; `ArgMappingSigil`; the defect pages for `OUTBOX_BEGIN_REPEATED`, `ARGMAPPING_SOURCE_MISFIT`, `OUTBOX_PAYLOAD_INVALID` and `SCOPE_MEMBER_UNKNOWN`.
* `graphitron-maven-plugin`: `OutboxBinding` reads `<begin>`.
* `graphitron`: `OutboxContextQuery`; `OutboxQuery` (no `$result` refusal reason for `SERVICE_COMMIT`); `OutboxEmitter` (the begin and continuation companions, `scopeLeaf`); `TypeFetcherGenerator` (`OutboxHook.callBefore()` placed by `renderTransactionalKeyFetch` and `perRowLoop`, and the gate); `ServiceEmission` (`written`, the `Outbox` gate, and `serviceCommits` installing the step and writing the success messages after the field); `GraphitronTransactionProviderGenerator` (the step interface, called from the provider's outermost begin, commit and rollback, and the deletions above).
* Fixtures: in `graphitron-sakila-db` `init.sql`, an `lsn pg_lsn DEFAULT pg_current_wal_insert_lsn()` column on `outbox` and on `mutation_scope_marker`, and a probe table of its own with the same column; in the sakila example, a `<begin>` in the `<outbox>` configuration and `$scope.executionId` in its common payload, a mutation field on the probe table carrying a `SUCCESS` message, one overriding its begin message, and a `@service` in graphitron's transaction that writes the probe table; in `MutationScopeService`, a service that rolls its first transaction back and then commits one, behind a schema field.
* Docs: `docs/manual/reference/directives/outbox.adoc` (description, signature, parameters, "Where a value comes from" including the `$result` row for services that own their transactions, When, On failure, Constraints, the relay section) and `docs/manual/reference/mojo-configuration.adoc` (the `outbox` row and § Transactional outbox) from the draft above; `docs/manual/how-to/relay-outbox-messages.adoc` (the section above); `docs/manual/reference/directives/service.adoc` § transaction demarcation (a context message first in each transaction the service opens, the success message after the field, writes only through the handed `DSLContext`, and no dialect limit); the manual example `examples/outbox.graphql` gains a `Begin` fragment.

## Tests

* **Configuration.** `OutboxConfigTest`: a `<begin><payload>` that does not parse fails the configuration; one that parses is kept as written; `<begin>` without `<event>` is accepted.
* **Fact documents.** `facts/scenarios/outbox-begin.graphqls`: with a configured `<begin>`, a field with only a `SUCCESS` message and a field with only an `ERROR` message each get a configured `BEGIN` row (null `applied_ordinal`, the configured event, keys from the begin and common payloads); a field with its own `on: BEGIN` gets that one, with its `argMapping`'s argument, `$session` and `$scope` keys; without `<event>`, the event is the coordinate followed by `.begin`; and a field without `@outbox` gets no row. `facts/scenarios/outbox-service-transactions.graphqls` (existing) gains its service-owned field's `CONT` row, with the begin event followed by `.cont` and the begin message's keys, and its success message admitting `$result`. `facts/defects/outbox-begin-misfits.graphqls`: `$result` and `$error` on a `BEGIN` message each give `ARGMAPPING_SOURCE_MISFIT` with the begin reason. `facts/defects/outbox-begin-repeated.graphqls`: two `on: BEGIN` on one field give `OUTBOX_BEGIN_REPEATED`. `facts/defects/outbox-begin-payload.graphqls`: an argument source in the begin payload, a key repeated in the begin payload, a key shared with the common payload, and a service-owned field with a common payload that does not read `$scope.executionId`, each give `OUTBOX_PAYLOAD_INVALID` at the field's `@outbox` applications. `facts/defects/outbox-service-commit-result.graphqls` (existing) changes from refusing `$result` to admitting it.
* **Unit tier.** The new companions are emitted code, so they are compiled and called, beside `OutboxArgumentEmitterExecutionTest` and `OutboxFailureEmitterExecutionTest` in `graphitron/src/test/java/no/sikt/graphitron/emit/`: an `OutboxBeginEmitterExecutionTest` that runs a configured begin, an overriding begin and a continuation companion against the table and the function target and reads back each message's type and payload, the execution id included. `GraphitronTransactionProviderGeneratorTest`, over its `MockConnection` harness, replaces `preCommitStep_*`, `aThrowingPreCommitStep_*`, `beforeOutermostCommit_returnsTheStepItReplaces` and `requireOutboxDialect_refuses*` with: `outermostBegun` runs once when an outermost transaction opens, before anything runs in it, and not for a nested scope; a throwing `outermostBegun` rolls the transaction back and fails the begin; `outermostClosed` reports commit and rollback; and the step is restored after the call. `ServiceCommitWrapperTest` pins `serviceCommits`: the step installed and restored, the success messages written after the call when a begin message committed and not when none did, and the escape-hatch branch writing them after the call.
* **Execution** (sakila):
  * The probe field with a `SUCCESS` message and the configured begin message: both messages and the probe row share one transaction id (`MutationScopeExecutionTest.transactionIds` reads `xmin`), and the begin message's `lsn` is lower than the probe row's, which is lower than the success message's. Each `lsn` is the WAL insert position when its row's default was evaluated, before the row's own WAL record, and one backend's statements are sequential, so this pins the begin message ahead of the written row, which is what the reader relies on.
  * The overriding probe field: its own begin message is written, with the argument it maps, and the configured one is not.
  * A field without `@outbox`: its transaction holds no message.
  * A delete of a key that is not there: the begin message is committed and no success message is.
  * A failing write (the existing foreign-key case): no begin message survives; the `ERROR` message is written alone.
  * A `@service` in graphitron's transaction that writes the probe table (`ServiceOutboxExecutionTest`): the begin message's `lsn` is lower than the probe row's, in the same transaction. The same field with input a `VALIDATION` handler refuses: no begin message survives, and the `ERROR` message is written.
  * Services that own their transactions (`MutationScopeExecutionTest`): `aServiceThatCommitsTwice_writesABeginThenAContinuation_andItsSuccessAfter` replaces `aServiceControlledField_writesAMessageInEachTransactionItsServiceCommits_withThatTransactionsId`: the first transaction holds the begin message with a lower `lsn` than its `mutation_scope_marker` row, the second a continuation message ahead of its row, carrying the begin message's payload again, the success message is in a third transaction, and all three carry the same execution id. `aTransactionThatOnlyReads_carriesNoMessage` becomes `aTransactionThatOnlyReads_carriesItsContextMessage`. `aFirstTransactionTheServiceRollsBack_takesItsBeginMessage_andTheNextTransactionWritesIt` is new. `aServiceThatOpensNoTransaction_writesNoSuccessMessage` is new. `aServiceControlledField_thatFailsAfterItsServiceCommitted_writesItsSuccessAndItsFailureMessages` becomes `..._writesItsBeginAndItsFailureMessages`. The test named `aTransactionNestedInsideTheServicesOwn_..._andTheOutermostCommitWritesTheMessageOnce` is renamed for what it now pins: one context message, at the outermost transaction's start, and none for the nested one. `aMessageThatFailsToWrite_rollsBackTheTransactionItWasWrittenIn` becomes `aContextMessageThatFailsToWrite_failsTheTransactionItOpens`, over the fixture's `outbox_refuse_marked` trigger and a field whose begin message overrides to carry the marker; and `aSuccessMessageThatFailsToWrite_failsTheField_andWritesItsFailureMessages` is new.
  * The escape hatch: `ServiceOutboxExecutionTest.offTheOwnedPath_aServiceControlledField_writesItsMessageAtOnce_afterItsServiceReturned` is kept.
  * The function target (`OutboxFunctionExecutionTest`): the begin message reaches `outbox_emit`.
  * `ROLLBACK_ONLY`: every message is discarded with the operation.

## Relation to other items

* **R1113** (`@outbox`, In Review) is the directive this extends. Its "Later extension: related data as of the transaction" would let a success message carry related data the write did not change; no consumer has asked for it, and this item neither needs nor blocks it.
* **R1129** (a consumer hook in every writing transaction, Spec, parked) would put context in every writing transaction, with no annotation. This item keeps context to fields with `@outbox` and writes it when the provider opens a service's transaction; R1129's placement before the first write is its own, chosen so a transaction that only reads carries nothing. With both in a build, R1129's listener sees the begin message's insert as the transaction's first write, so the order is the hook's message, the begin message, then the rows.
* **R1201** (`@outbox` events are schema types, Backlog) changes how a message's body is built, not when it is written. A typed begin event reads no `$result`, as a typed `ERROR` event reads none, so its open question on `ERROR` messages covers `BEGIN` too; it also has to say what the configured `<begin>` and the continuation message become when events are types, and its removal of the coordinate default takes the `.begin` default with it.
* **Jobs** (opptak's `opptak-jobb`) write outside graphitron's mutation fields; their transactions are context-less under this item, and giving them context is a change in opptak.

## Other solutions we've considered

* **A begin message each field opts into with `on: BEGIN`.** Leaves the invariant to every field's author: one field without it writes row changes with no context ahead of them in a transaction the reader cannot tell from one that has context to come, so the reader buffers every transaction to its end again.
* **A begin message in every writing mutation transaction, `@outbox` or not** (R1129's scope). Writes messages for mutations nobody asked to describe.
* **Refuse `@outbox` under `transactionControl: SERVICE`.** Removes a shipped capability, while graphitron's transaction provider already opens the service's transactions, which is where a context message can go first.
* **A begin message in only the first of a service's transactions.** The later ones reach the reader with no context and nothing linking them to the call, so their row changes get no actor; a recalculation after the change is exactly such a transaction.
* **A continuation message with the execution id only**, the reader finding the context in the begin message it remembers. The reader would need a durable store of open calls, expiry for a call whose end message never comes, and to hold its acknowledgements across transactions; a context message that restates the context is read on its own.
* **A context message before a service transaction's first write**, found by the provider's `ExecuteListener`, so a transaction that only reads carries none. The listener sees only what jOOQ types as a write: a `select` of a function that writes, a `SELECT ... FOR UPDATE` and a `TRUNCATE` would come before the message, and the step needs a mark per scope that a rolled-back savepoint clears and a re-entry guard for its own insert. Writing at the transaction's start costs, per transaction that only reads, the message and the transaction id it assigns, so its commit writes to the WAL; the consumer counts such a transaction as ignored.
* **Keep context messages in `graphitron_outbox_message`.** Its key, foreign key and source position belong to a directive application, which a configured begin message and a continuation message do not have.
* **Write the begin message where the field's transaction opens** (the carrier's `enlist`). The carrier has neither the field's coordinate nor its `DataFetchingEnvironment` there, so it cannot read arguments or `$scope`; it opens for fields that only read; and it opens once per connection.
* **Roll the begin message back when the write matched nothing**, with a savepoint around the write. Costs a savepoint on every call of the field to remove a message the reader already ignores; `MutationScopeExecutionTest` pins that a generated write takes no savepoint inside the field.
* **A separate directive or a field-level flag for the begin message.** Every rule of `@outbox` (the channel, the common payload, events, the defects) would be stated twice; the moment is a value of the existing `on` argument.
* **Prove the order with logical decoding** (a replication slot read in the test). The direct proof, but the test database does not run with `wal_level=logical`; the `lsn` default gives the same ordering fact from inside the transaction.

## Reviewer findings

### Round 1 (Spec → Ready: not signed off)

Reviewed with the `principles-architect` consulted. Every file, rule, method and test the spec names exists under that name, and its description of the current code holds. The goal is clear and viable, and the runtime half extends shapes already in the tree (`OutboxOutcome`, `OutboxHook`, the provider's step). What blocks Ready is the store shape, one gap in the Implementation list, and two decisions that belong to Alf or Filip.

1. **Blocking: taking applied `on: BEGIN` out of `graphitron_outbox_message` forks the key and defect derivations, and the spec's own defect arm cannot fire.** The begin-message `ARGMAPPING_SOURCE_MISFIT` arm is added to `graphitron_outbox_entry_defect_pair_rule.sql`, which reads only `graphitron_outbox_message` and anti-joins `graphitron_outbox_key`; under this design an applied begin message is in neither. `graphitron_outbox_context_key` would need copies of `graphitron_outbox_written_key_rule.sql` and of the argument, `$scope` and `$session` arms of `graphitron_outbox_key_rule.sql` (which reach `graphitron_argmapping_landing`, keyed by `(coordinate, ordinal)`), and every misfit reason would need a context twin; the `$scope` member list would be literal in a third rule. The reason the spec gives for a separate relation (no directive application) holds for a configured begin and a continuation message, not for an applied `on: BEGIN`, which is an application. `modeling-discipline.adoc` § "A missing fact is a capture question first" asks for extending the relation that nearly holds the fact. A shape to weigh: applied `on: BEGIN` stays in `graphitron_outbox_message` (`outcome = 'BEGIN'`, a `written_in` of its own) so the existing key and defect rules serve it with one new reason; the per-field context relation holds only what is per field (event, placement, whether a continuation follows, provenance); only the configured begin needs keys of its own, and those are `$scope`/`$session` entries that need no landing. `OutboxQuery.Row` could then carry the begin message beside `successMessages()` and `failureMessages()` instead of a second `OutboxContextQuery`.
2. **Settle with 1: `applied_ordinal` is null exactly when the row is configured,** which `fact-model.adoc` (grain) and `modeling-discipline.adoc` (supertype per source) make a `source` column with an applied subtype, not a nullable column.
3. **Blocking: `$result` on a service-owned success message would still get no key.** Both `$result` arms of `graphitron_outbox_key_rule.sql` gate on `m.written_in = 'FIELD_TRANSACTION'` (lines 77, 80, 163). Deleting only the `SERVICE_COMMIT` misfit arm leaves the keys unresolved, and the defect rule's fallthrough then raises a misfit with a generic reason. The Implementation list should name the gate change ("written after the call returned"), and say whether `SERVICE_COMMIT` keeps its name now that it means "after the field, in a transaction of its own".
4. **Placement should be a stored fact.** The begin message goes either first in the field's transaction body or in the provider's `outermostBegun`; with no column saying which, `OutboxContextQuery` and `ServiceEmission` each infer it from `owns_transactions` or from a `CONT` row existing. A `written_in`-style column (and the occurrence reference `graphitron_outbox_message` carries) states it once, as the `written_in` comment in `graphitron-model.sql` already argues for messages.
5. **The `CONT` row's keys copy the `BEGIN` row's.** The same fact stored twice, merged and swept twice; the continuation companion can render from the begin message's keys.
6. **Decision for Alf or Filip, before the placement is fixed: the consumer stance contradicts R1129.** R1129 (`mutation-transaction-hook.md`, the consumer paragraph and the rejected alternative "Call the hook unconditionally when the outermost scope opens") records that FS admissions declined a message in transactions that write nothing. This item adopts that placement for service transactions, citing the opposite stance (a read-only transaction carries its context message). State which stance is current, propose the matching edit to R1129, and say whether R1129's step list rides on `outermostBegun`/`outermostClosed`, so the provider does not end up with two hook mechanisms.
7. **Decision for Alf or Filip: the break for existing schemas.** "Every `@outbox` field writes a begin message, with or without `<begin>`" is a deliberate break (`graphitron-principles.adoc` § "Existing schemas keep working"); the item should say who signed it off, and weigh the alternative that writing begin messages depends on `<begin>` being configured, which keeps the invariant build-wide (no field can omit it) and leaves builds without `<begin>` unchanged.
8. **The invariant and the success-message transaction.** For a service that owns its transactions, the success messages are written "in a transaction of its own" with no context message ahead of them, as are failure messages after a rollback. Under the Goal's rule ("a transaction without one has no context") the reader classifies that transaction as context-less. Say in the Goal and the relay how-to that a transaction holding only graphitron's own messages is outside the rule, or give it a continuation message first.
9. **Follow-ups, fold in while revising.**
   * The configuration discriminator on `store_graph_outbox_payload_entry` is the right shape; name the readers that must filter `payload = 'COMMON'` (`graphitron_outbox_written_key_rule.sql`, `graphitron_outbox_entry_defect_rule.sql`), the home of the begin mapping string beside `store_graph_outbox.payload_mapping`, and the changed grain sentence of its `meta_relation` row.
   * The new relations need `meta_relation` rows (owner `outbox`) with grain sentences and entries in the `outbox` stage's write list in `graphitron-model.sql`.
   * The deletion list misses `OwnedScope.preCommit`, `OwnedScope.PRE_COMMIT_INTERFACE_NAME` and the provider javadoc section "A step before the outermost commit"; add a `## Retired vocabulary` section (`PreCommit`, `beforeOutermostCommit`, `transactionWrote`, `requireOutboxDialect`, the old meaning of `SERVICE_COMMIT`).
   * A throwing `outermostBegun`: the provider's documented contract records a scope only once every JDBC call succeeded and leaves the rollback to jOOQ's follow-up call, and under `ROLLBACK_ONLY` the outermost scope is a savepoint, not autocommit off. Say which state the step runs in and update the provider javadoc to match.
