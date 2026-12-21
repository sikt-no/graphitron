---
id: R1129
title: "A build can have every mutation field write a begin message, with or without @outbox"
status: In Progress
bucket: feature
priority: 6
theme: runtime-connection
depends-on: []
created: 2026-10-29
last-updated: 2026-12-21
---

# A build can have every mutation field write a begin message, with or without @outbox

## Goal

A build that configures `@outbox` begin messages can say they cover every mutation field, not only the fields that carry `@outbox`. With `<fields>EVERY_MUTATION</fields>` in the plugin's `<begin>` block, every top-level mutation field that can change rows (an `@mutation` write, a `@routine` write, a `@service`) writes the configured begin message as the first statement of its transaction, and a service that owns its transactions writes the continuation message first in each later one, exactly as a field with `@outbox` does today. A *begin message* is the outbox message graphitron writes first in a field's transaction, carrying who acted and why, so that a reader of the database's change stream knows a transaction's context before its first row change. So a build turns context on for all its mutations in one place, with no annotation per field, and the reader's rule "a transaction graphitron writes for a mutation has a context message before its first row change" no longer depends on every author remembering `@outbox`. No mutation field that changes rows is skipped. A build without the setting writes what it writes today.

In the sakila example's begin fixture, with `<fields>EVERY_MUTATION</fields>`:

```graphql
type Mutation {
  # Today and with the setting: the begin message, then the row, then the success message.
  beginInsertMarker(in: MarkerInput!): Marker
      @mutation(typeName: INSERT)
      @outbox(event: "MarkerInserted", argMapping: "marker: in.marker")

  # Today: no begin message. With the setting: the configured begin message before the service runs.
  beginNone(marker: String!): String
      @service(service: {
          className: "no.sikt.graphitron.rewrite.test.services.MutationScopeService",
          method: "writeOne"
      })
}
```

Decision (Filip, 2026-12-15): close the consumer's gap declaratively, through the outbox, rather than with a consumer hook run in every mutation transaction. The hook is recorded under Other solutions.

## The consumer, and what it needs

The motivating consumer is FS admissions and the event log built on it. The event log derives every event from change data capture (CDC): the row changes a relay (embedded Debezium) reads from the PostgreSQL write-ahead log (WAL). A row change says what changed but not who changed it, because the actor lives in session settings, and session settings are not written to the WAL. So each transaction also carries a *context message*, which the event log joins to the row changes on the transaction id. Of its keys the event log reads the actor type, the actor, the application and an on-behalf-of applicant (all session data, none from field arguments) on every event, and an object id only to choose between several messages in one transaction. Two cases out of some sixty carry field data (a document number that the row change lacks), and those stay with a field's own `@outbox`.

What the reader needs is that a transaction has either no context or a context message before its first row change, so it can enrich row changes as they stream instead of buffering each transaction to its end. Logical decoding delivers a transaction's changes in WAL order, and within one transaction WAL order is statement order, so a message written as a transaction's first statement is decoded before every row change in it. The event log accepts a committed context message in a transaction that writes no rows: it holds no row change, so nothing is derived from it, and the transaction is counted as ignored.

Begin messages (`docs/manual/reference/directives/outbox.adoc` § Begin messages) give exactly that to every field with `@outbox`, including a service that commits several times, and the configured begin payload reads only `$scope` and `$session` members, which is what the event log's keys are. What remains is that a mutation field without `@outbox` writes row changes with no context. This item closes that.

Since R1228's early commit, a field that writes through graphitron commits its write and then reads its result in a fresh transaction. The begin message is written by the field's transaction body, so it lands in the write transaction and never in the read: the context goes where the rows are, with nothing for the consumer to get right.

## Design

### The configuration

`<begin>` gains one element, `<fields>`, which says which fields write a begin message:

* `WITH_OUTBOX`, the default and today's behaviour: every field that carries `@outbox`, a field whose only `@outbox` is `on: ERROR` included.
* `EVERY_MUTATION`: every top-level mutation field that can change rows, that is one whose fetcher is an `@mutation` write (`INSERT`, `UPDATE`, `DELETE`), a `@routine` write or a `@service`, with or without `@outbox`. Such a field is a *mutation writer* below. A mutation field that only reads (a lookup on the mutation root, `@lookupKey` on a field that says `@splitQuery`) writes no rows, so it needs no context and gets none.

A field with `@outbox(on: BEGIN, ...)` overrides the configured message under either value, as today. Fields under a payload are not top-level mutation fields, and none of them writes through graphitron: a child `@routine` is a join, and a child `@service` is a read. They run in the transaction the early commit opens for the field's reads, which holds no begin message (the Tests section pins this).

### Which fields, and what refuses

Every mutation writer gets a begin message under `EVERY_MUTATION`; no shape is refused or skipped for want of one. Today:

* An `@mutation` write and a `@service` in graphitron's transaction get the begin message before the write or before the service runs (`BEFORE_WRITE`), and a `@service` with `transactionControl: SERVICE` gets it first in its first transaction and a continuation first in each later one (`TRANSACTION_START`). These are the paths a field with `@outbox` already takes; the field needs no `@outbox` to take them.
* A `@routine` write gets no begin message today: its transaction holds the routine call and a projection of the routine's result columns, and `@outbox` on it is refused (`OUTBOX_NOT_A_WRITE`). This item gives it one, written first in that transaction, before the call. Without it, a build with any routine mutation could not turn the setting on, and skipping the field silently would break the reader's rule. `@outbox` messages on a routine write stay refused; only the configured begin message reaches it, since it reads nothing the routine returns.
* A `@service` whose fetcher the service emitter does not generate is not a shape this item refuses: those verdicts are generator bugs that throw, not schemas the model admits and the generator then turns away. A mutation writer with no context row under `EVERY_MUTATION` is the same kind of fault, and the `outbox` stage raises it as one.

The defects that a begin message can draw are reported today at an `@outbox` application, because every field that wrote one had one. Under `EVERY_MUTATION` a build may have no `@outbox` at all, so the faults that are facts of the configuration are also reported where the configuration states them, as configuration defects:

* no outbox target (`OUTBOX_NO_TARGET`) at `<outbox>`;
* a target that does not resolve (`OUTBOX_TARGET_INVALID`) at `<outbox>`;
* each configured payload's faults (`OUTBOX_PAYLOAD_INVALID`) at the payload's own element: `<outbox><payload>` for the common payload, `<outbox><begin><payload>` for the begin payload.

A payload's faults are its refused entries, one detail part each, as `key: source`: an entry whose key the same payload names at another position, and an entry no fill reaches. A key both payloads name is refused once, at `<outbox><begin><payload>`, naming the begin payload's entry. That is the more specific mapping, just as `OUTBOX_KEY_CONFLICT` reports a key an `@outbox` mapping shares with the common payload at the `@outbox`. One mistake draws one finding, so the common entry is not refused for it.

In a build with a `transactionControl: SERVICE` mutation writer, a common payload with no key reading `$scope.executionId` or `$scope.responseKey` adds one more part at `<outbox><payload>`, with today's detail. As today, that part is added only where the common payload has no refused entry, since the refused entry may be the very key. Every fault in a payload is then reported in one round, and an element holds one defect, as `graphitron_configuration_defect`'s key requires.

The arms that report at each `@outbox` stay as they are: the first offending entry, then the execution keys once no entry offends. No defect is reported at a field without `@outbox`.

### User documentation (draft)

In `mojo-configuration.adoc` § Transactional outbox, the `<begin>` bullet:

> `<begin>` turns begin messages on: a field then writes a begin message first in its transaction, before its write or before its service runs, so a reader of the database's change stream sees the context of the field's changes ahead of them. `<fields>` says which fields write one:
>
> * `WITH_OUTBOX` (the default): every field with `@outbox`.
> * `EVERY_MUTATION`: every top-level mutation field that can change rows, `@outbox` or not: an `@mutation` write, a `@routine` write or a `@service`. A mutation field that only reads writes none.
>
> ```xml
> <outbox>
>   <function>emit_outbox</function>
>   <payload>execution: $scope.executionId, response: $scope.responseKey</payload>
>   <begin>
>     <fields>EVERY_MUTATION</fields>
>     <event>Context</event>
>     <payload>actor: $session.userId, operation: $scope.operationName</payload>
>   </begin>
> </outbox>
> ```
>
> Any other value of `<fields>` fails the build (`OUTBOX_BEGIN_FIELDS_INVALID`). With `EVERY_MUTATION`, a fault in the outbox configuration is reported at the configuration element it is in, whether or not any field carries `@outbox`.

The same section's opening, which says the block holds where the messages of every `@outbox` field go and that a schema with an `@outbox` field and no block fails the build naming the field, and its rule that a block naming both or neither of `<table>` and `<function>` "is reported at every `@outbox` it affects", each gain the `EVERY_MUTATION` case: the block also serves every mutation writer, and its faults are then also reported at the block.

In `outbox.adoc` § Begin messages, the rule "Begin messages are written on every field with `@outbox` or on none" becomes:

> Begin messages are written on every field with `@outbox`, on every mutation field that can change rows (`<fields>EVERY_MUTATION</fields>`), or on none. A field without `@outbox` writes the configured begin message, and a service that owns its transactions the configured continuation, exactly as a field with `@outbox` and no `on: BEGIN` does; it writes no success or failure message. On a `@routine` write the begin message is the transaction's first statement, before the routine is called.

In `how-to/relay-outbox-messages.adoc`, the rule a reader relies on, "every transaction written for a field with `@outbox` has a begin or continuation message before its first row change", names the setting: with `EVERY_MUTATION`, every transaction graphitron writes for a mutation does, so a transaction whose first row change has no context ahead of it was written by something other than a graphitron mutation (direct SQL, a migration, a job), or by a service outside any transaction it opened.

The parameter table's `outbox` row in `mojo-configuration.adoc` ("Where the messages of every `@outbox` field go ... Omit when no field uses `@outbox`") gains the same case: under `EVERY_MUTATION` the block also serves every mutation writer, and it is needed whenever the schema has one.

The defects reference is built from the guidance fragments under `graphitron-model/src/main/resources/no/sikt/graphitron/model/defects/`. It gains `OUTBOX_BEGIN_FIELDS_INVALID.adoc`. `OUTBOX_NO_TARGET.adoc`, `OUTBOX_TARGET_INVALID.adoc` and `OUTBOX_PAYLOAD_INVALID.adoc` each open "Reported at every `@outbox`", and each adds that under `EVERY_MUTATION` the fault is also reported at its configuration element. `OUTBOX_PAYLOAD_INVALID.adoc` also says that there every refused entry is one part of the detail, and that a key both payloads name is reported at the begin payload, which names it again.

### Plan

* **Configuration capture.** `OutboxBeginBinding` gains `String fields`, and `store_graph_outbox_begin` a `fields` column: an open `VARCHAR` holding the value as written, `NULL` where `<fields>` is absent, written by `StoreEntries.outbox` beside `event` and `payload_mapping`. The column states what the build file says; deciding it is a rule's. A rule in the `outbox` stage (in the implementation, the `configuration` stage; see Implementation notes) raises `OUTBOX_BEGIN_FIELDS_INVALID` (new `meta_defect` row and catalogue text) as a configuration defect at `<outbox><begin><fields>` for a value other than the two, and every reader takes `NULL` as `WITH_OUTBOX`. `OutboxConfig.Begin` reads the stored value; it gains no enum of its own.
* **Configuration defects at the outbox's elements.** `graphitron_configuration_defect`'s `parameter` `CHECK` widens to the outbox's elements (`outbox`, `outboxPayload`, `outboxBeginPayload`, `outboxBeginFields`) and its generated `place` renders them as the build file nests them (`<outbox>`, `<outbox><payload>`, `<outbox><begin><payload>`, `<outbox><begin><fields>`). Superseded in the implementation by the `configuration` stage writing them (see Implementation notes): the `outbox` stage writes the `EVERY_MUTATION` arms named above, and the `<fields>` arm, into it: no target, target invalid, and each payload's `OUTBOX_PAYLOAD_INVALID` with one detail part per refused entry. It writes them through `ConfigurationDefects.write`, from a rule of its own, as the `tenant-columns` stage does. That makes the `outbox` stage a third writer of the relation beside `tenant-columns` and `configuration`, declared as they are, and the tenant column's multi-part detail is the precedent for the parts.
* **A refused payload entry is a stored absence.** `graphitron_outbox_payload_key_rule.sql` already leaves out an entry no fill reaches. It now also leaves out:
  * an entry whose key the same payload names at another position;
  * a begin entry whose key the common payload names. The common entry is kept, since its key is refused at the begin payload.

  Every configured-entry fault is then `store_graph_outbox_payload_entry` minus `graphitron_outbox_payload_key`, and the defect rules read that anti-join instead of restating the predicate. Three arms read it: the `@outbox` arm in `graphitron_outbox_entry_defect_rule.sql`, the new configuration arms, and the execution-key gate in `graphitron_outbox_begin_entry_defect_rule.sql`. Today the predicate is written out in both rules. One visible change follows: the `@outbox` arm's detail for a key both payloads name now names the begin entry, the common one being kept. Nothing else it reports changes. A refused entry carries nothing into a message, and an error defect stops generation, so no message is ever written short.
* **One relation says whose transaction a mutation writer writes in.** Today "a root producer on the mutation root that changes rows, and whether graphitron or the service owns the transaction" is re-derived where it is read: `OUTBOX_NOT_A_WRITE`'s service arm joins the producer to `graphql_root_operation`, the context rule reads `owns_transactions`, `ServiceEmission.writing` repeats the join in jOOQ, and the routine write defect rule repeats it again. A new relation, `graphitron_occurrence_mutation_writer` (key graph and coordinate; `kind`, one of the write kinds, `ROUTINE` or `SERVICE`; `transaction_owner`, `GRAPHITRON` or `SERVICE`), states it once, written by the `occurrence-producers` stage as its anchoring step from the producer, its service subtype and the mutation root, with a foreign key to `graphitron_occurrence_producer` on `(graph_name, coordinate, kind)` `ON DELETE CASCADE`. Grain: "one top-level mutation field whose producer can change rows". The context rule, `OUTBOX_NOT_A_WRITE`'s service arm and `ServiceEmission.writing` read it; the routine write defect rule may. The pickup confirms the `occurrence-producers` stage's `meta_gatherer_dependency` already reaches the mutation root.
* **Derivation: the context relation states every field that writes a begin message.** `graphitron_outbox_context_rule.sql` takes its population from one statement: the mutation writers joined to the graph's begin row, where the row's `fields` is `EVERY_MUTATION` or the field has an `@outbox` message. Placement reads `transaction_owner` (`TRANSACTION_START` where it is `SERVICE`, else `BEFORE_WRITE`), and the event is decided as today (the field's own `on: BEGIN`, else the configured one, else the coordinate followed by `.begin`); the message rule that decides them the same way for an applied `on: BEGIN` is unchanged. `graphitron_outbox_context` gains a foreign key to `graphitron_occurrence_mutation_writer` `ON DELETE CASCADE`, which holds since `OUTBOX_NOT_A_WRITE` keeps `@outbox` to writers. Its grain sentence becomes "one field that writes a begin message, in one graph that configures begin messages", and its comment follows. It keeps one owner, the `outbox` stage, and its existing `source` column (`APPLIED`, `CONFIGURED`), which is already the shape for its two sources. The `outbox` stage raises a mutation writer with no context row under `EVERY_MUTATION` as a generator fault.
* **Emission reads the context at its own grain.** `OutboxQuery` reads one `Begin` per `graphitron_outbox_context` row, by coordinate, beside its message rows. `Row` still requires a message and an `@outbox` position; its `begin` component moves to the `Begin` read at context grain, so a begin message has one source. A field without `@outbox` has a `Begin` and no `Row`. `OwnedTransactionBody.render` takes the field's `Begin` as well as its `Row`, writes the begin companion from the first, and the success companions from the second where there is one. `ServiceEmission.serviceCommits` installs its step from the `Begin` for a service that owns its transactions. The begin companion's rendering moves off `Row` with it:
  * `OutboxEmitter.renderBegin`, `beginCall`, `beginMethodName` and `continuationMethodName` take the `Begin` and the field's coordinate, as do `beginLike` and `prelude`, which reach the begin today through `Row.onlyBegin`.
  * `ServiceEmission.Outbox` holds an optional `Row` beside the `Begin`, and its `wrapsCall` and `writesBegin` read the `Begin`.

  A field without `@outbox` has no failure callback and writes no failure message.
* **Routine writes go through the transaction body.** `RoutineWriteEmitter.captureTransaction` renders its write as an `OwnedTransactionBody.Expression`, so a routine write gets the begin companion first exactly as a DML write does, with no routine arm in `OutboxQuery.Producer` and `Row` unchanged.
* **No setting.** A build without `<fields>`, or with `WITH_OUTBOX`, derives the same context rows and emits the same code as today.
* **Passages this changes.** The user documentation passages above, including `mojo-configuration.adoc`'s section opening, its both-or-neither rule and its parameter table's `outbox` row, and the three guidance fragments named there. The comments in `graphitron_outbox_entry_defect_rule.sql` and `graphitron_outbox_begin_entry_defect_rule.sql` that describe the first offending entry. `graphitron_outbox_payload_key_rule.sql`'s comment and `graphitron_outbox_payload_key`'s table comment ("One entry of a configured outbox payload a fill reaches"), which then also say what a duplicated or shared key leaves out. `OutboxBeginBinding`'s and `OutboxConfig.Begin`'s javadoc ("turns begin messages on for every field with `@outbox`"). The `OutboxQuery` class javadoc and `OutboxQuery.Row`'s requirement of a begin through its row. `ServiceEmission.writing`'s javadoc, which then reads a relation instead of deriving one. The `RoutineWriteEmitter` class javadoc, whose "two-statements rule" says the write transaction holds the routine call and a projection and nothing else: it holds the begin message first where the build configures one. `graphitron_outbox_context`'s grain sentence and comment, and `graphitron_configuration_defect`'s `parameter` and `place` comments.
* **R1252** depended on this item when it planned a hook in the transaction provider. This item no longer touches the provider, so R1252's `depends-on` and its sentences on this item's per-scope state, its first-write steps, its hook in the ordering test and its restatement of the runtime-hook rule go; R1252 makes the move of recording `OutermostStep` on the scope itself, as it already states. That edit is R1252's.

### Tests

Fact documents, under `graphitron-model/src/test/resources/facts/`, with `@withConfiguration(outboxBegin: true, outboxBeginFields: EVERY_MUTATION)` (`FactDocuments` gains the key):

* A scenario with an `@mutation` insert, a `@service` in graphitron's transaction, a `transactionControl: SERVICE` service, a `@routine` write, a mutation field that only reads (`@lookupKey` with `@splitQuery`) and a child `@service` under a mutation field's result, none with `@outbox`, and one field with `@outbox(on: BEGIN)`: `graphitron_occurrence_mutation_writer` holds the first four and the overriding one with their transaction owner, and `graphitron_outbox_context` holds the first four as `CONFIGURED` with their placement and the overriding one as `APPLIED`, and nothing for the reading field or the child. `graphitron_occurrence_producer` holds those two as a `ROOT` `LOOKUP` and a `CHILD` `SERVICE`, so their absence is not vacuous. Its near miss under `WITH_OUTBOX` holds the same writers and only the field with `@outbox` in the context.
* Configuration defect documents: under `EVERY_MUTATION` with no `@outbox` in the schema, a build with no outbox target draws `OUTBOX_NO_TARGET` at `<outbox>`, and one whose common `<payload>` lacks `$scope.executionId` beside a `transactionControl: SERVICE` field draws `OUTBOX_PAYLOAD_INVALID` at `<outbox><payload>`, each with its near miss under `WITH_OUTBOX` drawing nothing; `<fields>` with an unknown value draws `OUTBOX_BEGIN_FIELDS_INVALID` at `<outbox><begin><fields>`.
* Payload faults at the configuration, under `EVERY_MUTATION` with no `@outbox`:
  * A common `<payload>` with an entry no fill reaches (`actor: $session.usrId`) and a key it names twice draws one `OUTBOX_PAYLOAD_INVALID` at `<outbox><payload>`, with both entries as parts, in position order. `graphitron_outbox_payload_key` holds neither.
  * A key both payloads name draws `OUTBOX_PAYLOAD_INVALID` at `<outbox><begin><payload>` naming the begin entry, and nothing at `<outbox><payload>`.
  * A common payload with a refused entry beside a `transactionControl: SERVICE` field draws no execution-key part.
  * The near miss under `WITH_OUTBOX` draws no configuration defect.
* `defects/outbox-begin-payload-shared-key.graphqls`, which pins the `@outbox` arm's detail for a shared key, names the begin entry.

Unit tier: a routine-shaped case in `OwnedTransactionBodyExecutionTest`, an `Expression` write with a `Begin` and no `Row`, writing the begin message before the call in one transaction.

Execution tier, in `graphitron-sakila-example`: a second generate execution over `outbox-begin.graphqls` with `<fields>EVERY_MUTATION</fields>`, beside `rewrite-generate-outbox-begin`, with a test beside `OutboxBeginExecutionTest`:

* `beginNone` writes the configured begin message ahead of its row, by LSN, under its write's transaction id, and no success message; in the existing execution `aFieldWithoutOutbox_writesNoBeginMessage` still holds.
* A `transactionControl: SERVICE` field without `@outbox` writes the begin message first in its first transaction and the continuation first in the next.
* A `@routine` write added to the fixture writes the begin message before the routine's row changes, in the same transaction.
* The transaction an early-committed write reads its result in holds no begin message.
* A field that rolls back takes its begin message with it.

### Implementation notes

Where the implementation departs from the plan above, and why:

* **The configuration stage writes the outbox's configuration defects, not the outbox stage.** `DefectSupertype.stage` prunes `graphitron_defect` and its details by stage alone, so a stage writing two defect subtypes deletes the rows of the one it wrote first. The `outbox` stage already writes `graphitron_entry_defect`; the `EVERY_MUTATION` arms and the `<fields>` arm are UNION arms of `graphitron_configuration_defect_rule.sql` instead, and `meta_stage_dependency` gains `configuration` on `outbox`, whose relations they read. The `outbox` stage is no writer of `graphitron_configuration_defect`. Superseded by R1273: the prune is now sliced by stage and kind, the four `EVERY_MUTATION` arms are the `outbox` stage's (`outbox/graphitron_outbox_configuration_defect_rule.sql`), `configuration` keeps the `<fields>` arm, and `configuration` no longer depends on `outbox`.
* **The block's own parameter is `outboxTarget`, rendered at `<outbox>`.** A parameter spelled `outbox` is a literal `DefectStageGateTest` reads as the stage a row names, the stage of that name being `outbox`; the place is the same.
* **Why a target fails is stored once.** `graphitron_outbox_target_fault` (graph, `fault`), written by the `outbox` stage, holds the reason text the `@outbox` arm used to compute inline; that arm and the block arm both read it rather than restating the judgement. The column is `fault` rather than `reason`, which would give it the payload signature of the deprecation pair in `SupertypeSignatureGateTest`, a sibling nobody decided about.
* **The execution-key arm at `<outbox><payload>`** reads the continuation relation once per graph (its first row) and joins the begin row from there, so `RulePlanGateTest` sees no partition read per row.
* **Emission.** `OutboxQuery.Begin` carries its coordinate, target and node keys, and `Row` and `Begin` share a sealed `Site` that the emitter's helpers take; `Rows.at` returns a `FieldOutbox` holding both, read together, which `OwnedTransactionBody.render`, `InsertEmitter`, `DeleteEmitter`, `RoutineWriteEmitter` and `ServiceEmission.Outbox` take. A `Row` holds no `BEGIN` message, so a field whose only `@outbox` is `on: BEGIN` has a `Begin` and no `Row`.
* **The sakila fixture** gains a routine, `mutation_scope_mark` in `init.sql`, and four fields without `@outbox` in `outbox-begin.graphqls` (an insert whose result is read after its commit, the routine write, a service owning its transactions, a service that throws), generated again by `rewrite-generate-outbox-every-mutation` and run by `OutboxEveryMutationExecutionTest`.

## Other solutions we've considered

* **A consumer hook the runtime runs first in every mutation transaction.** A `MutationHook` registered with `GraphitronRuntime.withMutationHook`, given the transaction, the field's `$scope` members, the connection's key, the request's `GraphQLContext` and the session handle. It reaches what a payload mapping cannot (a transaction-local setting that row-level security reads, an audit row computed in code, a value only the request context holds), but it carries context in code the build cannot check, it needs the consumer to tell a field's write transaction from the transaction its reads run in after the early commit, it would run before the begin message and so restate `outbox.adoc`'s "first statement" rule, and a build with both would have two mechanisms for one concern. The context message needs none of what only code can do. The hook's last design is in this file's history (`f0e3cc149`), for a consumer that needs code in every transaction.
* **`@outbox` on every mutation field.** It needs an annotation on every field, and context depends on every author remembering it, which is the gap.
* **Refuse, or skip, a field the begin message cannot reach.** A defect for it would refuse a schema the model admits, which is a fault in the model rather than the schema; skipping it would let a reader take its rows as context-less, so the setting would promise less than its name. Every mutation writer the model admits gets a context row instead, and one that does not is a generator fault.
* **Leave routine writes refused under `EVERY_MUTATION`.** Smaller, but a build with any routine mutation could not turn the setting on.
* **`fields` as `NOT NULL DEFAULT 'WITH_OUTBOX'` with a `CHECK`.** It would refuse an unknown value with a constraint violation instead of a defect at the element the author wrote, and store a decision rather than what the build file says.
* **Report the configuration's faults at each field without `@outbox`.** There is no `@outbox` application to report at, and a field position would point the author at a schema that is not at fault.
* **Report a key both payloads name at both elements.** That is one mistake drawing a second finding that adds nothing. The begin payload is the more specific mapping, and the place where the author resolves the clash.
* **First offending entry at the configuration, as at each `@outbox`.** That ordering exists only because one row fits a key. With one detail part per refused entry, the author sees every fault in a payload in one round.
* **A relation of each payload's first offending entry, read by every arm.** It would store a derivation that the payload-key rule should make. With the refusal decided there, the fault is the relation's absence, and every arm reads one anti-join.
* **Move the `@outbox` arms to one part per entry as well.** It is consistent, but it changes what an author sees at every `@outbox`, which this item has no need to change. It belongs to an item of its own.

## Open questions

None. Round 2 closed the element's name and values: `<fields>` with `WITH_OUTBOX` and `EVERY_MUTATION` reads well beside `<dialect>` and the directive enums the setting sits next to.

## Architect consultation

The hook design was consulted on twice, on taking the item up again after R1256 and once R1228's early commit put a second outermost transaction in every field that writes through graphitron; those records are in this file's history (`f0e3cc149`). The second consultation carried the declarative alternative to the decision that chose it.

`principles-architect` was consulted on this design once it was drafted. What it raised and what was done:

1. **State whose transaction a producer runs in once, at producer grain.** "Root producer on the mutation root that changes rows" was re-derived by the context rule, `OUTBOX_NOT_A_WRITE`, `ServiceEmission.writing` and the routine write defect rule. Adopted: `graphitron_occurrence_mutation_writer`, written by `occurrence-producers`, read by the first three, with the context relation's foreign key into it.
2. **Drop the refusal for a field the begin message cannot reach.** The service emitter's not-emitted verdicts are generator bugs, not a shape the model admits; a refusal of one would be a fault in the model. Adopted: the draft's refusal code and its open question are dropped, and a writer with no context row is raised as a generator fault.
3. **Report the configuration's faults at the configuration under `EVERY_MUTATION`.** Adopted: four arms into `graphitron_configuration_defect`, whose `parameter` check and `place` rendering widen; the `@outbox` arms stay.
4. **Store `fields` as written.** Adopted: an open `VARCHAR`, `NULL` when absent, read as `WITH_OUTBOX`, and an unknown value is `OUTBOX_BEGIN_FIELDS_INVALID` at `<outbox><begin><fields>`.
5. **A defect for a field without `@outbox` would sit at its fetcher directive, not its definition.** Moot: with the configuration's faults at the configuration, none remains.
6. **Route the routine write through `OwnedTransactionBody`, and read the context at its own grain.** Adopted: an `Expression` write, one `Begin` per context row in `OutboxQuery`, no routine arm in `Producer`, `Row` keeping its message invariant.
7. **Tests and passages.** Adopted: the unit-tier routine case, the `mojo-configuration.adoc` section opening and both-or-neither rule, the defects reference, the `OutboxQuery` class javadoc and `ServiceEmission.writing`. No retired vocabulary: the hook's names never reached the docs or the code.

It was consulted again on the revision for round 2's finding, the payload faults at the configuration. What it raised and what was done:

1. **Decide the refusal once, in the payload-key rule, so the fault is the relation's absence** (`defects-as-facts.adoc` § Ownership). Without that, the new arm would be a third copy of the "offending configured entry" predicate, which is written out in both outbox defect rules today. Adopted: the payload-key rule also leaves out a duplicated key and a begin entry sharing the common payload's key, and every arm reads the anti-join.
2. **At the configuration, one defect per element with a part per refused entry, not first-wins** (§ Detail and subtype relations). Adopted, with the missing execution keys as one more part, added only where no entry is refused. The `@outbox` arms keep first-wins.
3. **Report a shared key at one element, and say why in the reference prose.** Adopted: reported at `<outbox><begin><payload>`, and `OUTBOX_PAYLOAD_INVALID.adoc` says so.
4. **Name the guidance fragments among the passages.** Adopted: `OUTBOX_NO_TARGET.adoc`, `OUTBOX_TARGET_INVALID.adoc` and `OUTBOX_PAYLOAD_INVALID.adoc`, each of which opens "Reported at every `@outbox`".

It was consulted at handover, on the implementation. What it raised and what was done:

1. **The configuration-stage placement states a rule only in code.** "One defect subtype per stage" is on no page; the outbox arms read only `outbox`-stage relations, so by `defects-as-facts.adoc` § Ownership they belong to `outbox`, and `graphitron_configuration_defect_rule.sql` grew to eight arms, at `ViewComplexityTest`'s ceiling. Its stronger shape: slice `DefectSupertype`'s prunes by `(stage, kind)` and move the arms to `graphitron/outbox/graphitron_outbox_configuration_defect_rule.sql`. Not adopted here: splitting the arms into a second rule file in the same stage needs `ConfigurationDefects.write` to stage the union of two rules, since a second `write` in one stage prunes the first's rows, so the split is the same change as the slice. Decided (Filip, 2026-12-16): a stage may raise defects of more than one kind of place, pruned by `(stage, kind)`. The candidate passage for `defects-as-facts.adoc` § Ownership and the move of the arms are R1273.
2. **`OutboxQuery` still assembles an applied begin message in Java** from the field's raw messages by ordinal, filters `BEGIN` out of `Row` after the fetch, and splits the coordinate on `.`. Its stronger shape drives the begin read from `graphitron_outbox_context` with its keys as a nested `MULTISET`, names from the field, and `outcome <> 'BEGIN'` in the message queries. Not adopted here; filed as R1288, since it rewrites the emitter's whole read rather than the begin half this item moves.
3. **The writer relation is not yet read where it answers.** `OutboxQuery.services`/`coordinates` and `ServiceEmission.serviceControlled` still derive producer kind and transaction owner, and `TypeFetcherGenerator` keeps its `producer() instanceof Write/Service` filters (pre-existing, now through `FieldOutbox.withRow`). Not adopted here; R1288, with item 2.
4. **`graphitron_outbox_target_fault` is the right relation; its rule restates the target rule's predicates.** Adopted: `fault` stays text, its comment says "display material, never a dimension". Storing the named table's resolved roles, key and first unfilled column once beside `graphitron_outbox_named_table`, so both rules filter the same rows, is R1289.
5. **The execution-key test is spelled in two rules, and the `EVERY_MUTATION` gates read the raw string.** Under `EVERY_MUTATION` a block fault is reported at `<outbox>` and at each `@outbox`. Its follow-up for Alf and Filip: report the block's faults at the configuration under both values and delete the `@outbox` arms, which changes the documented "reported at every `@outbox`" rule and wants an item of its own. Not adopted here; filed as R1290.
6. **Hygiene: the Plan said the `outbox` stage writes the configuration defects.** Adopted: those sentences now point at the Implementation notes.

It was consulted at handover again, on round 3's rework. What it raised and what was done:

1. **The writer rule's kind filter restates the relation's `CHECK`, and would drop a non-writer silently; probe `@lookupKey` with `@splitQuery` on the mutation root.** The rework's first draft said the model admits no read-only mutation field. The probe found that it does, so the filter is live: it is what keeps the lookup out. The draft's comment changes were reverted, and the field joined the scenario.
2. **The draft's `mojo-configuration.adoc` sentence promised more than holds** ("every mutation field writes a begin message"). Moot with 1: the bullet keeps its approved wording.
3. **R1290 dropped follow-up 5's clause on the raw `'EVERY_MUTATION'` comparisons.** Adopted: its goal names the four it dissolves and the two that stay.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01WkW2JJFiP6mekykcwbRePJ, 2026-12-10)

The goal is grounded in a named consumer (FS admissions' event log) and the two choices it turns on hold: running the hook only in a transaction that wrote answers the consumer's volume objection, and running it before the first write puts the context message ahead of the row changes in the WAL, which is what lets a reader enrich them as they stream. One contract with two trigger points (first jOOQ write, else commit) is clean, and the uses it cannot promise (`SET LOCAL`, `lock_timeout`) are kept out of the documentation. The shape follows `FetcherErrorLog` (an emitted interface registered on the runtime, no reflection, no runtime jar), and the symbols it builds on are in the tree (`RoutineWriteQuery`, `AutocommitWrites`, the provider's `preCommit`, `ServiceEmission`, `store_graph_session_handle`). The tests pin ordering by `txid` and WAL position. One finding holds it at Spec.

1. **A routine call counted as a write contradicts the goal's "a transaction that writes nothing gets no call".** The listener takes every `ROUTINE` as a write. A service in a mutation that calls a read-only database function through jOOQ (a lookup) then runs the hook, and on PostgreSQL the hook's message assigns the transaction an id it would not otherwise have had. What would satisfy: decide routines one way and say so, either leaving them to the commit-time probe (`pg_current_xact_id_if_assigned()` answers whether the routine wrote), at the cost of the message coming last for a procedure that writes, or keeping `ROUTINE` as a write and stating in the goal and the user documentation that a routine call counts as one.

   > **Response:** Dissolved: the item no longer has a hook or a listener. Whether a field gets a begin message is decided in the store, from the field's producer, not by classifying statements at runtime. A `@routine` mutation field is a write and gets one, first in its transaction; a database function a service calls inside its own work is part of that service's transaction, which has its begin message already, so nothing assigns a transaction an id because of the call.

Non-blocking:

* Under `ROLLBACK_ONLY` the fallback runs on the scope's own flag alone, so a write graphitron cannot see (raw JDBC, a `select` of a function that writes) gets no hook in that mode. Probably right for a development mode; one sentence in the user documentation makes the contract exact.

  > **Response:** Dissolved: there is no fallback. The begin message is a statement of the field's transaction body, written under `ROLLBACK_ONLY` as in production and rolled back with the rest.

* The probe `pg_current_xact_id_if_assigned()` needs PostgreSQL 13 or later, and `withMutationHook` refuses by dialect family only. State the minimum version, or refuse a dialect older than it.

  > **Response:** Dissolved: there is no probe. The begin message goes through the configured outbox target, as it does today.

* The open question can be closed rather than left: emit `MutationHook`, `MutationScope` and `MutationHookException` only when the schema has a mutation root, a fact the store already states, so a build without mutations carries no hook it cannot trigger and the emitter reads what it emits from the store.

  > **Response:** Dissolved: no hook types are emitted. What the build emits follows from `graphitron_outbox_context`, so a build without mutation writers, or without `EVERY_MUTATION`, emits nothing new.

* Name the `ExecuteListener` phase the hook runs in for the first write (`executeStart` runs the hook's statements between the write's prepare and execute, fine in JDBC but worth stating); the re-entry unit test already covers the rest.

  > **Response:** Dissolved: no `ExecuteListener` is involved. The begin message is written by the transaction body before the write, as for a field with `@outbox` today.

### Round 2: Spec → Ready, revisions requested (session_01FY5Uvvb7NjyYD2xPHa2jwy, 2026-12-15)

The goal reads clearly without the plan: a build that sets `<fields>EVERY_MUTATION</fields>` gets its configured begin message first in the write transaction of every top-level mutation field that can change rows, with no `@outbox` per field, so the event log's actor and application keys reach every mutation; a build without it is unchanged. The design extends what is in the tree rather than standing anything beside it: the context relation keeps its one owner and its `source` column, the configuration defects join a relation two stages already write, the routine write moves onto `OwnedTransactionBody` instead of gaining an arm of its own, and `graphitron_occurrence_mutation_writer` replaces four restatements of one join that are in the tree as described. Its `occurrence-producers` stage already reads `graphql_root_operation`, so the pickup check the plan names comes back yes, and the `outbox` stage already declares a read of `occurrence-producers`. One finding holds it at Spec.

1. **Under `EVERY_MUTATION`, a fault in the common `<payload>` is reported nowhere when no field carries `@outbox`, and the faulty key silently drops out of every begin message.** (Question 1: the outcome as specified.) The configured payloads' faults are one arm today, `graphitron_outbox_entry_defect_rule.sql` from line 167: a key one payload names twice, a key both payloads name, and an entry no fill reaches. It is driven `FROM graphitron_outbox_message`, so it reports at each `@outbox` and fires nowhere without one. The plan lists the configuration-level arms it adds: no target, target invalid, "a fault in the configured begin payload" at `<outbox><begin><payload>`, and the missing `$scope.executionId`/`$scope.responseKey` at `<outbox><payload>`. The common payload's own entry faults are not among them. A begin message carries the common payload's keys first (`OutboxQuery.begin` reads `graphitron_outbox_payload_key` for both payloads), and an entry no fill reaches is left out of that relation. So `<payload>actor: $session.usrId</payload>` in the common payload of a build with no `@outbox` builds green and writes begin messages without the actor, which is the key the event log reads on every event and the gap this item closes. What would satisfy: name the common payload's entry faults among the `EVERY_MUTATION` configuration arms, at `<outbox><payload>`. Also say where a key both payloads name is reported, since it is a fact of both elements; today's ordering ("the common payload's before the begin one's") suggests `<outbox><payload>`. Add a configuration defect document for one of them with its `WITH_OUTBOX` near miss, beside the two the Tests section has.

   > **Response:** Revised, after consulting `principles-architect` again (Architect consultation, second list). Each configured payload's faults are now reported at its own element under `EVERY_MUTATION`, one detail part per refused entry: the common payload's at `<outbox><payload>`, the begin payload's at `<outbox><begin><payload>` (Design § Which fields, and what refuses). A key both payloads name is reported once, at `<outbox><begin><payload>` rather than `<outbox><payload>`, because that is the more specific mapping, as `OUTBOX_KEY_CONFLICT` reports a key an `@outbox` shares with the common payload at the `@outbox`. The missing execution keys become one more part at `<outbox><payload>`, added only where no entry is refused. The refusal is decided once, in `graphitron_outbox_payload_key_rule.sql`, so every arm reads one anti-join instead of a third copy of the predicate (Plan § A refused payload entry is a stored absence). Tests adds the documents, including `actor: $session.usrId`.

Open question, closed: `<fields>` with `WITH_OUTBOX` and `EVERY_MUTATION` reads well beside the plugin's one other enumerated element (`<dialect>`, `POSTGRES` or `ORACLE`) and the directive enums the setting sits next to (`typeName: INSERT`, `transactionControl: SERVICE`). Nothing to weigh against.

> **Response:** Taken: Open questions now records it as closed.

Non-blocking:

* *Design § The configuration*: "Fields under a payload ... their writes run in the top-level field's transaction, which already has its message" no longer holds since the early commit. A payload's fields run in the fresh read transaction `OwnedConnections.commitWrite` opens, which the Consumer section and the Tests section both say holds no begin message. The scoping to top-level fields is still right, because no graphitron write sits under a payload (a child `@routine` is a join and a child `@service` a read), but that is the reason to give.

  > **Response:** Done: Design § The configuration now gives that reason.

* *Plan § Emission*: the begin companion is rendered from a `Row` today. `OutboxEmitter.renderBegin`, `beginCall`, `beginMethodName` and `continuationMethodName` all take one, as do `beginLike` and `prelude` through `Row.onlyBegin`. `ServiceEmission.Outbox` requires a non-null `Row`, and its `wrapsCall`/`writesBegin` read through it. A field with a `Begin` and no `Row` needs all of these keyed off the `Begin` and its coordinate. That follows from "a begin message has one source", but naming the call sites saves the implementer finding them.

  > **Response:** Done: Plan § Emission names these call sites, and `ServiceEmission.Outbox` holds an optional `Row` beside the `Begin`.

* *Passages this changes*: the `outbox` row of `mojo-configuration.adoc`'s parameter table ("Where the messages of every `@outbox` field go ... Omit when no field uses `@outbox`") is a separate passage from the section opening, and goes stale in the same way.

  > **Response:** Done, in Plan § Passages and the user documentation draft, which says what the row gains.

### Round 3: In Review → Done, rework requested (session_01FY5UvtK2SabNunrA4onXAn, 2026-12-21)

The implementation is correct, and it is the change the spec approved. On trunk at `dbcd763`, `mvn install -Plocal-db -T 1C` is green. `graphitron_occurrence_mutation_writer` is in the tree with its grain, its foreign key to the producer and its `meta_relation` row. The context rule, `OUTBOX_NOT_A_WRITE` and `ServiceEmission.writing` read it. A writer with no context row under `EVERY_MUTATION` throws as a generator fault. The payload-key rule decides each refusal once, and the arms read the anti-join. Routine writes render through `OwnedTransactionBody.Expression`. The user documentation and the guidance fragments say what the draft said. R1273's move of the four arms is recorded in Implementation notes. Every case in the execution tier is in `OutboxEveryMutationExecutionTest` and passes, `beginNone` among them, and the unit-tier routine case is in `OwnedTransactionBodyExecutionTest`. No delivered test asserts on generated method bodies. One finding sends it back.

1. **Three cases the Tests section names are missing from the fact documents, and nothing records why.** (Question 2: the completeness evidence the spec named.)
   * *The entry no fill reaches at the configuration.* Tests § Payload faults names "a common `<payload>` with an entry no fill reaches (`actor: $session.usrId`) and a key it names twice", and round 2's response promised it ("Tests adds the documents, including `actor: $session.usrId`"). It is the case round 2's finding was about: the actor key silently missing from every begin message in a build with no `@outbox`. `defects/outbox-every-mutation-payload.graphqls` pins a duplicated key and a shared key. No document under `EVERY_MUTATION` holds an unreachable entry. I checked the behaviour with a scratch document, since removed: a common payload of `execution: $scope.executionId, response: $scope.responseKey, actor: $session.usrId` under `EVERY_MUTATION`, with one `@mutation` insert and no `@outbox`, draws one `OUTBOX_PAYLOAD_INVALID` at `<outbox><payload>`, part 0 `actor: $session.usrId`. So the code is right, but no test in the tree would catch it regressing.
   * *A mutation field that only reads.* The scenario was to hold one, with no writer row and no context. `scenarios/outbox-begin-every-mutation.graphqls` has none. A scratch probe found that the model does not admit one: `film(filmId: Int! @lookupKey @field(name: "film_id")): Film` on `Mutation` draws `FIELD_WITHOUT_FETCHER`. If that holds, the case cannot be built. The Tests section should then say so, and Design § The configuration's "A mutation field that only reads ... gets none", repeated in `mojo-configuration.adoc`, should be checked against it rather than left to describe a field nobody can write.
   * *A field under a payload.* The scenario was to hold one with no context row (Design: "the Tests section pins this"). The scenario has none. The execution test pins the runtime side: the read transaction after the early commit holds no begin message. Nothing pins the store side: a child producer stays out of `graphitron_occurrence_mutation_writer`.

   What would satisfy: add the unreachable session entry to `defects/outbox-every-mutation-payload.graphqls`, or put it in a document of its own, with its parts. Add a child producer under a mutation payload to `scenarios/outbox-begin-every-mutation.graphqls`, so the exact-rows claims on the writer and context relations show it absent. Then record the read-only mutation field as not admitted, in Tests, in Design § The configuration and, if it is so, in the user documentation, or add it if some shape does admit it. Where a named case is left out on purpose, say so in Implementation notes.

   > **Response:** Done, all three.
   > * `defects/outbox-every-mutation-payload.graphqls`'s common payload gains `actor: $session.usrId` against a session handle that offers no such member. It is part 2 of the one `OUTBOX_PAYLOAD_INVALID` at `<outbox><payload>`, after the duplicated key's two entries, and `graphitron_outbox_payload_key` holds no `actor`.
   > * `scenarios/outbox-begin-every-mutation.graphqls` gains `Film.titleLowercase`, a child `@service` under the results of `createFilm` and `renameFilm`. The document claims it is a `CHILD` `SERVICE` producer, so its absence from the exact rows of the writer and context relations is not vacuous.
   > * The read-only mutation field is admitted, though not in the shape the probe tried: `graphitron_producer_claim_rule.sql` claims `@lookupKey` at the query root or on a field that says `@splitQuery`, and the second holds on the mutation root too. So `Mutation.filmByKey(filmId: Int! @lookupKey @field(name: "film_id")): Film @splitQuery` joins the scenario, claimed as a `ROOT` `LOOKUP` producer, with no defect, and absent from the writer and context rows. Design § The configuration and `mojo-configuration.adoc` were right to describe it; Design now names the shape. The writer rule's kind filter is what keeps it out.

Non-blocking:

* The architect's handover follow-ups 2 to 5 say "a follow-up" and name no item. Those are: the begin read driven from `graphitron_outbox_context`, the writer relation read by `OutboxQuery.services`/`coordinates` and `ServiceEmission.serviceControlled`, the target-fault predicates stated once, and block faults at the configuration under both values. Filing them as Backlog items at the Done gate would keep them from living only in a deleted file.

  > **Response:** Filed now, as Backlog: R1288 (follow-ups 2 and 3, one change to the emitter's read), R1289 (4) and R1290 (5, for Alf and Filip since it changes a documented rule). The handover list names them.
* `RoutineWriteEmitter`'s class javadoc still opens its two-statements rule with "and nothing else", and two sentences later says the begin message is written first. Leading with the begin message would read straighter.

  > **Response:** Done: the rule now opens with the begin message, where the store states one, then the call and the projection.
