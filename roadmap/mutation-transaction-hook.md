---
id: R1129
title: "A consumer hook that runs once in every mutation transaction that writes"
status: Spec
bucket: feature
priority: 6
theme: runtime-connection
depends-on: []
created: 2026-10-29
last-updated: 2026-12-11
---

# A consumer hook that runs once in every mutation transaction that writes

## Goal

A consumer registers one hook on the runtime, and graphitron calls it once inside every transaction a mutation commits on a connection graphitron owns, provided the transaction wrote something: the transaction a top-level mutation field opens, and each outermost transaction a `@service` with `transactionControl: SERVICE` commits on the `DSLContext` graphitron handed it. The hook receives the field's coordinate, alias, path and operation name, the request context and the session handle, so who and why can be attached to every write (a transactional logical message, a row in an audit table) without one call per service and without a schema annotation. When the write goes through jOOQ the hook runs just before the transaction's first write, so what it writes comes first in the transaction; otherwise it runs just before the commit. A transaction that writes nothing gets no call.

It was Phase 3 of the one-transaction-per-mutation-field item (R1101), split out because that item is the transaction control and this is a consumer convenience on top of it. The open question it carried, whether a consumer needs it beside `@outbox`, now has an answer; see the next section.

## The consumer, and what it needs

The motivating consumer is FS admissions and the event log built on it. The event log derives every event from change data capture (CDC): the row changes a relay (embedded Debezium) reads from the PostgreSQL WAL. A row change says what changed but not who changed it, because the actor lives in session settings (`set_config('app.claims', ...)`), and session settings are not written to the WAL. So each writing transaction also carries a *context message*, a transactional `pg_logical_emit_message` with the actor, which the event log joins to the row changes on the transaction id. The context message is never an event on its own. Of its keys the event log reads the actor type, the actor, the application and an on-behalf-of applicant (all session data, none from field arguments) on every event, and an object id only to choose between several messages in one transaction. Two cases out of some sixty carry field data (a document number that the row change lacks), and those stay with `@outbox`.

Today the consumer writes the context message in two ways, and each has a gap this item closes:

* **`@outbox` on each mutation field.** Every field needs an annotation, and a field without one writes row changes with no known actor.
* **By hand, from services that commit several times.** Some services commit the change first and a recalculation after it, deliberately, so the change stands if the recalculation fails. One `@outbox` per field would join those commits into one transaction or miss the later ones, so the consumer installs a jOOQ `TransactionListener` that writes the message just before every outermost commit that wrote something. That is this item's behaviour, written by hand per service.

The consumer has weighed "a context message in every writing transaction" and deferred it, partly because it did not want a message for every transaction. Running the hook only in transactions that wrote answers that: a field or a service transaction that changed nothing writes no message. The consumer also wants the message early in the transaction's WAL, ahead of the row changes, so a reader can enrich row changes as they stream instead of buffering each transaction to its end; logical decoding delivers a transaction's changes in WAL order, so a message written before the first write is decoded before every row change of that transaction.

The consumer moves to graphitron-owned connections now, so an owned-build-only hook reaches it.

## Design

### Shape

The hook is an emitted interface the consumer implements beside its wiring and registers on the runtime:

```java
var runtime = Graphitron.runtime(dataSource, SQLDialect.POSTGRES)
    .withMutationHook((tx, scope, request) ->
        tx.dsl().select(DSL.function("pg_logical_emit_message", Object.class,
            DSL.inline(true), DSL.inline("audit"),
            DSL.val(json(scope.operationName().orElse(null), scope.fieldCoordinate(),
                request.<String>get("traceId"))))).fetch());
```

With that registered, a request against the sakila schema

```graphql
mutation AddFilms {
  a: createFilm(in: {title: "A", languageId: 1}) { id }
  b: createFilm(in: {title: "B", languageId: 999}) { id }   # foreign key violation
}
```

runs the hook twice, each time inside the field's own transaction just before its `INSERT`, with `scope.fieldCoordinate()` equal to `Mutation.createFilm` and `scope.operationName()` equal to `Optional.of("AddFilms")` (empty for an anonymous `mutation { ... }`). Field `a` commits its message and its row together, the message first in the WAL; field `b` rolls back both. A `@service` field with `transactionControl: SERVICE` whose service commits twice runs the hook twice, once in each transaction, with the same scope.

### When the hook runs: one contract, two trigger points

The guarantee is: **once inside every outermost writing transaction, before it commits**. How early inside it depends on how the write was made:

* **Before the first jOOQ write.** A listener on the connection's configuration sees each statement jOOQ reports as `WRITE`, `BATCH` or `ROUTINE` while an outermost scope is open; on the first in a scope it runs the hook, then lets the statement run. A routine call is taken to write: a mutation that calls one is there to change something. The hook's own statements pass the listener without triggering it again.
* **Before a `@routine` write.** Graphitron emits a `@routine` mutation as a `select` from the routine's result table, which jOOQ reports as `READ`, so the listener would not see it. The store already knows the coordinate is a routine write (`RoutineWriteQuery`), so its emitted body marks the scope as written, running the hook, just before the call.
* **Else before commit.** When the scope closes with a commit and the hook has not run, graphitron asks whether the transaction wrote (`pg_current_xact_id_if_assigned()` on PostgreSQL, `dbms_transaction.local_transaction_id` on Oracle) and, if it did, runs the hook then. This catches writes graphitron cannot see coming: a `select` of a function that writes inside a service, raw JDBC on the connection, a trigger fired by a read.

The user documentation states the guarantee, and states first-write as what the jOOQ path does. It does not offer `SET LOCAL` or `lock_timeout` as uses: they work when the hook runs before the first write and silently do nothing on the fallback path, and a consumer cannot tell which path a transaction will take.

### User documentation (draft)

> **Running code in each mutation transaction.** Register a `MutationHook` on the runtime. Graphitron calls it once inside every transaction a mutation commits on a connection graphitron owns, if the transaction wrote something: the transaction a mutation field opens, and every outermost transaction a `@service` with `transactionControl: SERVICE` commits on the context graphitron handed it. A transaction that writes nothing does not call it. The call comes before the commit; when the first write goes through jOOQ it comes just before that write, so what the hook writes precedes the transaction's own writes.
>
> ```java
> var runtime = Graphitron.runtime(dataSource, SQLDialect.POSTGRES)
>     .withMutationHook((tx, scope, request) -> audit(tx, scope, request.get("traceId")));
> ```
>
> `tx` is the transaction's jOOQ `Configuration`. `scope` names the field: `fieldCoordinate()` (`Mutation.createFilm`), `fieldName()`, `alias()` (empty when the field is not aliased), `path()` (the result path, `/a`) and `operationName()` (empty for an anonymous operation); in a `<tenantColumn>` build also `tenant()`, the tenant whose connection the transaction is on (empty for the default source). `request` is the request's `GraphQLContext`, where the generated factory put every contextArgument under its name. When the build declares a session `<handle>` type, the hook receives the handle of the connection it runs on too, typed, as a fourth parameter; the session is mounted before the transaction begins, so the hook sees it. Field arguments are not offered, since they can carry personal data.
>
> If the hook throws, the transaction rolls back and the field fails; the error is logged and redacted, and no `@error` channel can claim it. In a multi-tenant build the hook runs once per writing transaction on each tenant connection the field touches. The hook needs PostgreSQL or Oracle; `withMutationHook` refuses a runtime on any other dialect.
>
> Typical uses: a transactional `pg_logical_emit_message` carrying the actor and the request's trace id, or a row in an audit table.

### Plan

* **Emitted types, in every owned build.** `MutationHook`, a functional interface in `<outputPackage>.schema`: `void begin(Configuration transaction, MutationScope scope, GraphQLContext request)`, with a fourth parameter typed as the declared session handle when the build declares one, read from the store's handle row (`store_graph_session_handle`); a build with no declared handle gets the three-parameter shape. `MutationScope`, a record: `String fieldCoordinate()`, `String fieldName()`, `Optional<String> alias()`, `String path()`, `Optional<String> operationName()`, and in a `<tenantColumn>` build `Optional<K> tenant()`. `MutationHookException`, the wrapper for a hook's throw. The consumer implements the interface in the module that uses the generated code, so its compiler checks the signature: no plugin configuration, no reflection and no build-time signature rejections.
* **Registration.** `GraphitronRuntime.withMutationHook(MutationHook)` returns the runtime, as `withFetcherErrorLog` does, and refuses a dialect outside the PostgreSQL and Oracle families there, once, rather than per call. The runtime carries the hook through the carrier into each pinned connection's `GraphitronTransactionProvider` at construction, the way the autocommit-write callback reaches it today.
* **The provider owns the steps.** `GraphitronTransactionProvider` keeps one ordered list of steps in place of its single `preCommit` slot. A step carries what it runs and its timing as two independent values: `FIRST_WRITE_OR_COMMIT` (the hook) or `BEFORE_COMMIT` (`@outbox` messages of a service that owns its transactions, as today). The hook is installed once, at construction; the outbox step stays installed and restored around each service call, as `ServiceEmission` does now. At commit the hook's fallback runs before the outbox messages.
* **"This scope wrote" is decided once, on the scope.** One `ExecuteListener` owned by the provider replaces `AutocommitWrites`: a `WRITE` or `BATCH` with no scope open is named to the carrier as an autocommit write, as now; one with an outermost scope open marks that scope `wrote` and, the first time, runs the scope's `FIRST_WRITE_OR_COMMIT` steps. `ROUTINE` counts as a write here, and a `@routine` write's emitted body marks its scope the same way through the provider before its call, since its `select` from the routine's result reads as `READ`; one marking method serves both. The `transactionWrote` probe runs only at commit and only when `wrote` is unset, so the per-database-transaction probe never decides for a scope the listener already saw. Under `ROLLBACK_ONLY`, where a field's outermost scope is a savepoint inside one operation transaction, the probe would answer for earlier fields too; the fallback there runs on the scope's own flag alone.
* **The provider is told which field a scope belongs to.** The carrier passes the `MutationScope` and the connection's session handle as arguments: to `open()` for a field's own scope, and to the step install for a service that owns its transactions, keyed by the same `serviceControlled` coordinate. Nothing is ambient. The instrumentation builds the scope in `beginFieldExecution` from the field's `ExecutionStepInfo`, with the operation name captured in `beginExecuteOperation`, and the carrier adds the connection's tenant.
* **Both close paths run the fallback.** `commit` (a jOOQ `TransactionContext`, the service's transactions) and `end` (the carrier's field scope) each run the unrun `FIRST_WRITE_OR_COMMIT` steps on a written scope before closing it. A step that throws leaves the scope open, so the rollback that follows closes it exactly once.
* **Hook failure routing.** A throw is wrapped in `MutationHookException`, rolls back the transaction it ran in, and marks the field failed. `ErrorRouter.claim` declines a chain carrying it, so no `@error` channel turns an infrastructure fault into business data; the ordinary `surfaceClientErrorOrRedact` path then logs and redacts it. The router already declines a rejected mount and a failed outbox emit in one condition, so this makes that condition one predicate over all three infrastructure faults (mount, outbox emit, hook) rather than a third arm.
* **No hook registered.** Behaviour is unchanged; the step list holds only what `@outbox` installs.
* **One source for the handle.** The hook's handle parameter reads `store_graph_session_handle` and nothing else, so the interface is fixed before any consumer implements it.
* **Passages this changes.** The provider's javadoc says it "knows nothing about hooks, handles, or payloads"; after this it runs the steps it is given, with the scope and handle passed to it, and the javadoc says so. Its "A step before the outermost commit" section becomes the step list's. `runtime-api.adoc` § Consumer hooks on `GraphitronRuntime` gains a `MutationHook` row (`withMutationHook(hook)`), and its rule "a hook that throws never fails the request: the default stands", true of the four hooks there today, is restated by whether the hook has a default to fall back to: a hook that tunes a default is contained on a throw, the default standing and one ERROR line logged; `MutationHook` has none, so a throw rolls back the transaction it ran in and fails its field, logged and redacted as an unclaimed exception, and the request carries on. The restatement must not say any other hook fails closed on a throw (`VouchedValueLimit` fails closed on its answer only), that a throwing `MutationHook` fails the request, or that it is logged as the contained one-line ERROR. The `ErrorRouter` class javadoc, which states the same containment rule, says `MutationHook` is the call that does not go through it. (R1252, which depends on this item, leaves the passage to it.)

### Tests

Unit tier, compiling the emitted provider and calling it over a fake connection: a step triggered by the listener; the fallback step at commit; a scope that writes nothing calls no step; the hook's own statement re-entering the listener runs nothing; a throwing step leaves the scope for the rollback; under `ROLLBACK_ONLY` a field scope that wrote nothing runs no fallback after an earlier field wrote.

Execution tier, with a test `MutationHook` that records `txid_current()`, `pg_current_wal_insert_lsn()`, the coordinate, the operation name and a request value in a fixture table:

* Two `createFilm` fields, the second violating a foreign key: the first commits its hook row in the same transaction as its film row (same `txid`) and before it (lower LSN), the second leaves neither.
* The payload of a DML mutation, including a batched sub-field, resolves inside the field's transaction (same `txid`).
* A mutation field that touches no database, or reads only, calls no hook; a query operation calls no hook.
* A `@routine` mutation calls the hook once, before the routine's call (lower LSN than the routine's row changes).
* A service that owns its transactions and calls a jOOQ procedure (`ROUTINE`) calls the hook before the call.
* A service whose only write is a `select` of a function that writes calls the hook once, at commit.
* A `transactionControl: SERVICE` service that commits twice calls the hook twice, in two transactions, with the same `MutationScope`; one that writes in autocommit calls no hook and is named as an autocommit write, as today.
* A `transactionControl: SERVICE` field with `@outbox` writes the hook's statement and the outbox message in each committed transaction, the hook's first.
* The hook throwing: the field fails with a redacted error, an `@error` channel on the field does not claim it, nothing is written, and the next field runs and commits.
* Operation name: named and anonymous operations.
* `ROLLBACK_ONLY`: the hook runs per writing field and everything is discarded at release.
* Multi-tenant: the hook runs once per writing connection with that connection's `tenant()`. R1119 replaces the carrier's `Optional<tenantKey>` routing value with a generated `ConnectionKey` in every build that writes the routing slot; `tenant()` then reads its tenant part.
* With a declared handle, the hook receives the handle of the connection it runs on, and the session was mounted before the transaction began (the hook reads a value the mount set).
* A hook failure and an outbox emit failure and a rejected mount are each declined by the one router predicate, pinned by calling `claim` with each cause and an `@error` channel that would otherwise match.
* `withMutationHook` on a runtime with an unsupported dialect is refused.

Pipeline tier: `MutationHook`'s signature is three parameters, or four when the store's handle row names a handle type, the fourth typed as that class; `MutationScope` is a record whose `tenant()` is typed from the tenant column's catalog type; `MutationHookException` is emitted in every owned build.

## Other solutions we've considered

* **Call the hook when the field's scope opens** (in `enlist`, right after `openField()`; this item's earlier draft). It writes in every field transaction, including those that change nothing, which is the volume the consumer declined, and it never reaches the transactions a service that owns its transactions commits, which are where the consumer writes the context by hand today.
* **Call the hook only before commit.** Simplest, and it already exists for `@outbox` on service-owned transactions. It puts the message last in the transaction's WAL, so a reader cannot enrich row changes before the transaction ends. It remains the fallback.
* **Call the hook unconditionally when the outermost scope opens, and accept a message in transactions that write nothing.** Gives `SET LOCAL` a reliable place, but writes the volume the consumer declined, and on PostgreSQL the message itself assigns a transaction id, so nothing after it can tell whether the transaction wrote.
* **A `<mutationState>` static method reflected at build time.** The method would take the emitted `MutationScope`, but generation reflects a class compiled before it runs, which cannot see an emitted type. Binding the scope as JDK-typed parameters recognised by reserved names would collide with payload contextArguments bound by name, and shipping `MutationScope` in a runtime jar would break the rule that generated code depends only on graphql-java, jOOQ and the JDK. A runtime-registered emitted interface follows `FetcherErrorLog`, and the consumer's compiler checks the signature.
* **A hook in the transaction provider that keeps the fetcher-owned transaction.** Rejected in the earlier draft because the provider saw no field, `@service` mutations would write outside any transaction, and the payload would be read after commit. Each field now has its own transaction (R1101), and this design tells the provider which field a scope belongs to, so the provider is where the hook lives.
* **Leaving the context to `@outbox`.** It needs an annotation on every field, and on a service that commits several times it either joins the commits or misses the later ones; the consumer writes the context by hand for exactly those services.

## Open questions

* Whether the hook's emission should depend on anything in the store. Today it is emitted unconditionally in every owned build, which fits that no schema fact governs it; no page states a rule either way.
* Whether the hook runs in every transaction, writing or not. R1256 (`@outbox` begin messages) concluded that for a field with `@outbox` the context message is written whether or not the transaction writes: it is the first statement of every transaction the provider opens for a service that owns its transactions, and the FS event log counts a transaction with no row changes as ignored. That conclusion is for fields that opted into `@outbox`; whether the same holds for this item's scope, every writing mutation transaction without an annotation, is to be investigated when this item is taken further.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01WkW2JJFiP6mekykcwbRePJ, 2026-12-10)

The goal is grounded in a named consumer (FS admissions' event log) and the two choices it turns on hold: running the hook only in a transaction that wrote answers the consumer's volume objection, and running it before the first write puts the context message ahead of the row changes in the WAL, which is what lets a reader enrich them as they stream. One contract with two trigger points (first jOOQ write, else commit) is clean, and the uses it cannot promise (`SET LOCAL`, `lock_timeout`) are kept out of the documentation. The shape follows `FetcherErrorLog` (an emitted interface registered on the runtime, no reflection, no runtime jar), and the symbols it builds on are in the tree (`RoutineWriteQuery`, `AutocommitWrites`, the provider's `preCommit`, `ServiceEmission`, `store_graph_session_handle`). The tests pin ordering by `txid` and WAL position. One finding holds it at Spec.

1. **A routine call counted as a write contradicts the goal's "a transaction that writes nothing gets no call".** The listener takes every `ROUTINE` as a write. A service in a mutation that calls a read-only database function through jOOQ (a lookup) then runs the hook, and on PostgreSQL the hook's message assigns the transaction an id it would not otherwise have had. What would satisfy: decide routines one way and say so, either leaving them to the commit-time probe (`pg_current_xact_id_if_assigned()` answers whether the routine wrote), at the cost of the message coming last for a procedure that writes, or keeping `ROUTINE` as a write and stating in the goal and the user documentation that a routine call counts as one.

Non-blocking:

* Under `ROLLBACK_ONLY` the fallback runs on the scope's own flag alone, so a write graphitron cannot see (raw JDBC, a `select` of a function that writes) gets no hook in that mode. Probably right for a development mode; one sentence in the user documentation makes the contract exact.
* The probe `pg_current_xact_id_if_assigned()` needs PostgreSQL 13 or later, and `withMutationHook` refuses by dialect family only. State the minimum version, or refuse a dialect older than it.
* The open question can be closed rather than left: emit `MutationHook`, `MutationScope` and `MutationHookException` only when the schema has a mutation root, a fact the store already states, so a build without mutations carries no hook it cannot trigger and the emitter reads what it emits from the store.
* Name the `ExecuteListener` phase the hook runs in for the first write (`executeStart` runs the hook's statements between the write's prepare and execute, fine in JDBC but worth stating); the re-entry unit test already covers the rest.
