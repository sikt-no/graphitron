---
id: R1129
title: "A consumer hook that runs first in every mutation transaction on an owned connection"
status: Spec
bucket: feature
priority: 6
theme: runtime-connection
depends-on: []
created: 2026-10-29
last-updated: 2026-12-15
---

# A consumer hook that runs first in every mutation transaction on an owned connection

## Goal

A consumer registers one hook on the runtime, and graphitron runs it first in every transaction a top-level mutation field opens on a connection graphitron owns: the field's own transaction on each connection it touches, and each outermost transaction a `@service` with `transactionControl: SERVICE` opens on the `DSLContext` graphitron handed it. The hook receives the transaction, the field (its coordinate, alias, response key, operation name and execution id, the members `@outbox` calls `$scope`), the connection's key, the request's `GraphQLContext` and, where the build declares one, the connection's session handle. So the consumer can put who and why into every mutation transaction in code, with no call per service and no schema annotation: a transactional logical message, a row in an audit table, or a transaction-local setting such as `set_config('app.trace_id', ..., true)` that triggers and functions read. Because nothing runs before it, what the hook writes comes before every row change of the transaction in the write-ahead log, and what it sets holds for the whole transaction. It runs whether or not the transaction goes on to write.

The item was split out of the one-transaction-per-mutation-field item (R1101) as a consumer convenience on top of the transaction control. Since then, `@outbox` begin messages (R1256) have given a declarative context message to every field that carries `@outbox`. Whether this hook or a wider `<begin>` closes what remains of the motivating consumer's gap is a decision for Alf or Filip; see Open questions.

## The consumer, and what it needs

The motivating consumer is FS admissions and the event log built on it. The event log derives every event from change data capture (CDC): the row changes a relay (embedded Debezium) reads from the PostgreSQL write-ahead log (WAL). A row change says what changed but not who changed it, because the actor lives in session settings (`set_config('app.claims', ...)`), and session settings are not written to the WAL. So each transaction also carries a *context message*, a transactional `pg_logical_emit_message` with the actor, which the event log joins to the row changes on the transaction id. Of its keys the event log reads the actor type, the actor, the application and an on-behalf-of applicant (all session data, none from field arguments) on every event, and an object id only to choose between several messages in one transaction. Two cases out of some sixty carry field data (a document number that the row change lacks), and those stay with `@outbox`.

What the reader needs is that a transaction has either no context or a context message before its first row change, so it can enrich row changes as they stream instead of buffering each transaction to its end. Logical decoding delivers a transaction's changes in WAL order, and within one transaction WAL order is statement order, so a message written as a transaction's first statement is decoded before every row change in it.

What graphitron offers today, on owned connections:

* **`@outbox` begin messages.** In a build that configures `<begin>`, every field with `@outbox` writes a begin message as the first statement of its transaction, and a service that owns its transactions gets a continuation message first in each later one (`docs/manual/reference/directives/outbox.adoc` § Begin messages). This covers a service that commits several times, which the consumer used to handle with a hand-written jOOQ `TransactionListener` per service.
* **The gap.** A mutation field without `@outbox` writes row changes with no context, so context depends on every author remembering the annotation.

The event log accepts a committed context message in a transaction that writes no rows: it holds no row change, so nothing is derived from it, and the transaction is counted as ignored. That was established for begin messages, and it is why this hook runs in every mutation transaction rather than only in those that write: the cost of a transaction that only reads is one message and the transaction id it assigns.

## Design

### Shape

The hook is an emitted interface the consumer implements beside its wiring and registers on the runtime:

```java
var runtime = Graphitron.runtime(SQLDialect.POSTGRES)
    .withMutationHook(tx -> DSL.using(tx.configuration())
        .select(DSL.function("pg_logical_emit_message", Object.class,
            DSL.inline(true), DSL.inline("audit"),
            DSL.val(json(tx.scope().operationName().orElse(null), tx.scope().coordinate(),
                tx.request().<String>get("traceId")))))
        .fetch());
var graphql = runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build();
graphql.execute(Graphitron.newOwnedExecutionInput(source, ...).query(query).build());
```

With that registered, a request against the sakila schema

```graphql
mutation AddFilms {
  a: createFilm(in: {title: "A", languageId: 1}) { id }
  b: createFilm(in: {title: "B", languageId: 999}) { id }   # foreign key violation
}
```

runs the hook twice. Each time it runs as the first statement of the field's own transaction, before the field's `INSERT`, with `tx.scope().coordinate()` equal to `Mutation.createFilm`, `responseKey()` equal to `a` and then `b`, and `operationName()` equal to `Optional.of("AddFilms")` (empty for an anonymous `mutation { ... }`). Field `a` commits its message and its row together, the message first in the WAL; field `b` rolls back both. A `@service` field with `transactionControl: SERVICE` whose service opens two transactions runs the hook twice, first in each, with the same scope.

### Which transactions get the hook

The rule: **the hook runs first in every outermost transaction opened on an owned connection while a top-level mutation field is current on the carrier.** The *carrier* (`OwnedConnections`) is the per-operation object that holds the request's connections and each mutation field's transactions; a field is current from the moment the instrumentation begins it until its settle starts. The cases the rule yields:

* **Hook.** A mutation field's own transaction, once per connection it touches (in a multi-tenant build, once per tenant connection). Each outermost transaction a `transactionControl: SERVICE` service opens, and the transaction graphitron opens after it returns for its success messages. A transaction opened by code the field runs, inside or after a service's own, while the field is current.
* **No hook.** A nested `transaction(...)` (a savepoint inside one that already ran it). A write a service makes in autocommit, outside any transaction (still named as an autocommit write, as today). A mutation field that touches no database. `@outbox(on: ERROR)` failure messages, written once the field has settled, on its connection or a fresh one. A transaction opened after an ordinary field's settle by an after-commit action (R1252). Any transaction in a query operation, a `Query` `@service`'s included.
* **Under `CommitPolicy.ROLLBACK_ONLY`** (the dev mode where each field is a savepoint in one discarded operation transaction): the hook runs first in each field's outermost savepoint and each outermost savepoint a service opens, and is discarded with everything else, so development behaves as production does.

The hook is not available on the escape hatch (a `DSLContext` the consumer passes in and whose transactions it owns): graphitron opens none of those transactions.

### Order against graphitron's own statements

The hook runs before anything graphitron writes in the transaction, `@outbox` begin and continuation messages included: the order is the hook, then the begin or continuation message, then the field's or service's statements. One order holds for every case, because the provider runs the hook in the one place every outermost transaction opens (see Plan). The other order cannot be had uniformly: a DML field's begin message is written by the field's transaction body, after the transaction opened, so a hook placed after it would need a call in every write emitter.

Two consequences, both stated in the user documentation. A setting the hook makes with `set_config(..., true)` is visible to a begin message written through a function target, so the two compose. And `outbox.adoc`'s "first statement" becomes "the first statement graphitron writes for the field, after anything a registered `MutationHook` does": in a build with `<begin>`, a hook that inserts rows a relay reads puts those rows before the context message, where the reader takes them as context-less. A hook in such a build writes messages or settings, not rows the relay reads.

### User documentation (draft)

> **Running code first in each mutation transaction.** Register a `MutationHook` on the runtime. Graphitron runs it first in every transaction a top-level mutation field opens on a connection graphitron owns: the field's own transaction on each connection it touches, and every outermost transaction a `@service` with `transactionControl: SERVICE` opens on the context graphitron handed it. It runs whether or not the transaction goes on to write, and before anything Graphitron writes in it, `@outbox` begin and continuation messages included.
>
> ```java
> var runtime = Graphitron.runtime(SQLDialect.POSTGRES)
>     .withMutationHook(tx -> DSL.using(tx.configuration())
>         .select(DSL.function("set_config", String.class,
>             DSL.inline("app.trace_id"), DSL.val(tx.request().<String>get("traceId")), DSL.inline(true)))
>         .fetch());
> ```
>
> The hook receives one `MutationTransaction`. `configuration()` is the transaction's jOOQ `Configuration`. `scope()` names the field with the members `@outbox` calls `$scope`, meaning the same values: `coordinate()` (`Mutation.createFilm`), `operationName()` and `alias()` (empty when there is none), `responseKey()` (the alias, else the field name) and `executionId()`. `connection()` is the connection's `ConnectionKey`; in a build with a `<tenantColumn>`, its `tenant()` is the tenant whose connection the transaction is on. `request()` is the request's `GraphQLContext`, where `Graphitron.newOwnedExecutionInput` put every context argument under its name. In a build whose `<sessionState>` names a `<handle>`, `handle()` is the session handle of the connection the transaction is on, typed. Field arguments are not offered, since they can carry personal data.
>
> Not every mutation transaction gets the hook: a nested `transaction(...)` runs inside one that already did; `@outbox(on: ERROR)` failure messages are written after the field has settled; a write a service makes outside any transaction has none to run in. Under `CommitPolicy.ROLLBACK_ONLY` the hook runs as it would in production, and is discarded with everything else.
>
> If the hook throws, the transaction it was opening is rolled back before anything else ran in it. On a field's own transaction the field fails; in a transaction a service opens, the service's `transaction(...)` call fails, and the field fails if the service lets it. The error is logged and redacted, and no `@error` channel can claim it.
>
> In a build with `@outbox` begin messages, the hook runs before the begin message, so a setting the hook makes is visible to a begin message written through a function. Rows the hook inserts come before the begin message too, where a reader of the change stream takes them as having no context: in such a build, have the hook write messages or settings.
>
> Typical uses: a transaction-local setting that audit triggers or functions read, a transactional `pg_logical_emit_message` carrying the actor and the request's trace id, or a row in an audit table.

### Plan

* **Emitted types, in every owned build.** Into `<outputPackage>.schema`, Java 17:
  * `MutationHook`, a functional interface: `void begin(MutationTransaction transaction)`.
  * `MutationTransaction`, a record: `Configuration configuration()`, `MutationScope scope()`, `ConnectionKey connection()`, `GraphQLContext request()`, and in a build whose store holds a handle row `H handle()`, typed from `SessionIdentityRows`, which reads `store_graph_session_handle`. One parameter rather than five, so a member added later does not break a consumer's lambda.
  * `MutationScope`, a record whose members are `$scope`'s: `String coordinate()`, `Optional<String> operationName()`, `Optional<String> alias()`, `String responseKey()`, `String executionId()`, each javadoc'd as equal to its `$scope` counterpart. One static factory computes them from an `ExecutionStepInfo`, an `ExecutionId` and the `OperationDefinition`. The instrumentation calls it, and so do the `@outbox` companions: `OutboxEmitter`'s inline reads of `env.getField().getResultKey()`, `env.getExecutionId()` and the operation name become reads of `MutationScope` built from the same `env`, so the vocabulary is spelled once.
  * `MutationHookException`, the wrapper for a hook's throw.

  Emitted unconditionally, like the carrier's mutation field scope it attaches to, which every owned build already carries. The emitter's inputs are store-backed rows only: the handle type from `SessionIdentityRows` and `ConnectionKey` from `ConnectionKeyShape`. The consumer implements the interface in the module that uses the generated code, so its compiler checks the signature: no plugin configuration, no reflection, no build-time signature rejection.
* **Registration.** `GraphitronRuntime.withMutationHook(MutationHook)` returns a copy carrying it, as `withFetcherErrorLog` does, through the runtime's all-fields copy constructor. No dialect is refused: running a hook as a transaction opens asks nothing of the database. The carrier, which already holds the runtime, reads the hook from it.
* **One open path, which runs the hook and the step.** `GraphitronTransactionProvider.open` becomes `open(OutermostStep step)`. Once its JDBC calls succeeded (autocommit off for a `TopLevel` scope, or the savepoint set for the outermost `Savepointed` one under `ROLLBACK_ONLY`), it pushes the scope, then runs the carrier's *outermost-opened callback*, then `step.outermostBegun`, and records `step` on the scope. All or nothing: when the callback or the step throws, `open` rolls back what it opened (a `TopLevel` scope rolls back and re-asserts autocommit; a `Savepointed` one rolls back to its savepoint), pops, and rethrows, so the stack is as it was. `begin` calls `open(outermost)` on an empty stack and records the scope on jOOQ's context only once `open` returned, so jOOQ's follow-up rollback after a failed `begin` finds nothing to close. The carrier's `enlist` calls `open(null)`, so a field's own scope never runs the step, structurally, where today that rests on the carrier's invariant. `begin`'s separate call to `outermostBegun` goes.
* **The step is closed on the scope that recorded it.** `commit`, `rollback` and `end` call `outermostClosed` on the step the closing outermost scope recorded, instead of on whatever the provider's `outermost` slot holds once the stack is empty. Behaviour is unchanged: every scope a service call opens closes before the fetcher's `finally` restores the previous step. This is the move R1252 states in "One scope state"; it lands here because this item rewrites `open` first. R1252 then adds its action list beside the recorded step.
* **The carrier's callback.** The provider takes the callback as a constructor parameter beside its `autocommitWrite` callback, a `Consumer<DSLContext>`, so it still knows nothing about hooks, handles or payloads. The carrier passes, for each connection it mints, one bound to that connection's `ConnectionKey` and lease. It does nothing when no hook is registered or no field is current, choosing the field as `enlist` does: on a scatter worker, the field that dispatched it (`SCATTER_FIELD`); otherwise `activeField`, which `settleField` clears before it ends any scope. Otherwise it calls the hook with a `MutationTransaction` of the transaction's configuration, the field's `MutationScope`, the connection's key, the request's `GraphQLContext` and the lease's handle. `writeOnFreshConnection`'s provider takes the same callback, which finds no current field there.
* **The field's scope.** The instrumentation builds the `MutationScope` in `beginFieldExecution` from the field's `ExecutionStepInfo` and the `ExecutionContext`'s execution id and operation definition, and hands it to `beginField`, which stores it on the `FieldScope` beside the path. The carrier is given the request's `GraphQLContext` when the instrumentation constructs it.
* **Hook failure routing.** The carrier wraps a hook's throw in `MutationHookException`. On a field's own transaction it fails the `enlist`, which fails every acquirer and so the field, as any failed open does. In a service's transaction it fails the service's `transaction(...)` call, as a refused begin message does. `ErrorRouter.claim` declines it. Its condition today, `isRequestRejection(thrown) || isOutboxFailure(thrown)`, becomes one predicate named for what it decides, `neverClaimed(thrown)`, over the three: a request rejection, which fails the request, and an outbox emit failure and a hook failure, which fail the field and take `surfaceClientErrorOrRedact`'s redacted path.
* **No hook registered.** Behaviour is unchanged.
* **Passages this changes.**
  * `GraphitronTransactionProviderGenerator`'s class javadoc keeps "knows nothing about hooks, handles, or payloads", and says that `open` runs the carrier's outermost-opened callback and the step, all or nothing. Its section "A step as each outermost transaction opens and closes" says the step runs from `open`, is recorded on the outermost scope, and is closed on that scope. The `open` and `begin` method javadocs follow.
  * `runtime-api.adoc` § Consumer hooks on `GraphitronRuntime`: the count of unconditional interfaces becomes four, the table gains a `MutationHook` row (`withMutationHook(hook)`), and the escape-hatch sentence says `MutationHook` has no escape-hatch form. Its rule "A hook that throws never fails the request: the default stands", true of the four hooks there today, is restated by whether the hook has a default to fall back to: a hook that tunes a default is contained on a throw, the default standing and one ERROR line logged; `MutationHook` has none, so a throw rolls back the transaction it was opening and fails its field, logged and redacted as an unclaimed exception, and the request carries on. The restatement must not say any other hook fails closed on a throw (`VouchedValueLimit` fails closed on its answer only), that a throwing `MutationHook` fails the request, or that it is logged as the contained one-line ERROR.
  * `ErrorRouter`'s class javadoc, which states the same containment rule, says `MutationHook` is the call into consumer code that does not go through it; `claim`'s javadoc names the hook failure beside the request rejection and the outbox emit.
  * `runtime-extension-points.adoc`: the sentence contrasting a session mount with "a mutation hook, which is a static method resolved from the schema" says what the hook is now; § The hook state contract, which forbids `SET LOCAL` in a session mount, points to `MutationHook` as where transaction-scoped state goes; § Transactions on the owned-connection path gains the hook and its order.
  * `outbox.adoc` (§ Begin messages, § A service that commits its own transactions, and the `@service` paragraph that calls the begin message the transaction's first statement) and `how-to/relay-outbox-messages.adoc` say the begin or continuation message is the first statement graphitron writes for the field, after a registered `MutationHook`, and what that means for rows a hook inserts.
  * R1252, which depends on this item: its "One scope state" finds the step already recorded on the scope and no per-scope state of this item's (this item keeps no `wrote` mark); its `TopLevel` success arm and its separate-list bullet lose the `FIRST_WRITE_OR_COMMIT` steps; its ordering test becomes `open` (the hook, then `outermostBegun`), the commit, `outermostClosed(true)`, then the action; its "Whether to build it" loses "both dialect families R1129's hook supports"; and its open fork on an action's transaction after an ordinary field's settle is settled as it recommends, no hook, by the rule above.

### Tests

Unit tier, compiling the emitted provider, carrier, `MutationHook`, `MutationTransaction` and `MutationScope` with `EmittedCodeHarness.compileFilesStrictly` from fact documents with and without a `<handle>` and a `<tenantColumn>`, and calling them over a fake connection:

* The callback runs once per outermost open, through both openers (`begin` on an empty stack, and `open(null)` as `enlist` calls it), and never for a nested scope.
* Through `begin` with a step installed, the order is the callback, then `outermostBegun`, then the body; through `open(null)` the step never runs.
* A throwing callback, and a throwing step, leave the stack as it was and the connection back in autocommit; under `ROLLBACK_ONLY`, rolled back to the savepoint.
* The step is closed on the scope that recorded it: a step installed after an outermost scope opened, or replaced while it is open, is not the one that scope's close calls.
* A test implementation of the interface compiles against each `MutationTransaction` shape, `handle()` typed as the declared class.

Execution tier, in `graphitron-sakila-example` beside `MutationScopeExecutionTest`, with a test `MutationHook` that records `pg_current_xact_id()`, `pg_current_wal_insert_lsn()`, the scope's members and a request value in a fixture table:

* Two `createFilm` fields, the second violating a foreign key: the first commits its hook row in the same transaction as its film row and before it (lower LSN), the second leaves neither.
* A mutation field that only reads gets the hook in its transaction; a mutation field that touches no database, and a query operation, get none.
* A `transactionControl: SERVICE` service that opens two transactions gets the hook first in each, with the same `MutationScope`; one that writes in autocommit gets none and is named as an autocommit write, as today; its success-message transaction gets the hook.
* In the `@outbox` begin fixture (`OutboxBeginExecutionTest`'s schema), a DML field and a service-owned transaction each order the hook's row, then the begin or continuation message, then the field's rows, by LSN; a begin message written through a function target reads a setting the hook made with `set_config(..., true)`.
* A field with `@outbox(on: ERROR)` that fails writes its failure messages with no hook.
* The hook throwing: on a field's own transaction the field fails with a redacted error, an `@error` channel on the field does not claim it, nothing is written, and the next field runs and commits; in a service's transaction, the service's `transaction(...)` call fails and nothing of that transaction is written.
* `ROLLBACK_ONLY`: the hook runs per field and per service-owned outermost savepoint, and everything is discarded at release.
* Multi-tenant: the hook runs once per tenant connection a field opens, with that connection's `ConnectionKey`.
* With a declared handle, the hook receives the handle of the connection it runs on.
* A hook failure, an outbox emit failure and a request rejection are each declined by `neverClaimed`, pinned by calling `claim` with each cause and an `@error` channel that would otherwise match.
* The `@outbox` companions' `$scope` values and the hook's `MutationScope` agree for one field under an alias.

## Other solutions we've considered

* **Before the transaction's first jOOQ write, else before commit, and only in a transaction that wrote.** It spares a transaction that only reads its message, which the event log does not need spared. In exchange, a listener sees only what jOOQ types as a write (a `select` of a function that writes is a read), the fallback needs a database probe of whether the transaction wrote and so a dialect restriction, a first write inside a savepoint that later rolls back takes the hook's statement with it while the scope believes the hook ran, and a transaction-local setting would work on one path and silently do nothing on the other. Begin messages chose the transaction's start for the same reasons.
* **Only before commit.** It puts the message last in the WAL, so a reader cannot enrich row changes before the transaction ends.
* **The hook as a second `OutermostStep`.** The step is one slot, installed by a service-controlled field's fetcher around its service call and never run on a field's own scope; the hook is registered once on the runtime and runs on both. Both now run from the one `open`, the hook first, so there is still one place an outermost transaction's opening work is done.
* **A `<mutationState>` static method reflected at build time.** Generation reflects a class compiled before it runs, which cannot see an emitted `MutationScope`; JDK-typed parameters recognised by reserved names would collide with context arguments bound by name; shipping the type in a runtime jar breaks the rule that generated code depends only on graphql-java, jOOQ and the JDK. A runtime-registered emitted interface follows `FetcherErrorLog`, and the consumer's compiler checks the signature.

## Open questions

* **Decision for Alf or Filip: does the consumer's gap close with this hook, or with `<begin>` on every mutation field?** What remains of the FS event log's gap is that a mutation field without `@outbox` writes rows with no context. A build option that makes the configured `<begin>` apply to every mutation field, with or without `@outbox`, would close it declaratively: the context message stays a store fact, its payload keeps `$session` and `$scope` typed and its refusals stay defects, and "what comes first in a transaction" keeps one mechanism. It costs a rewrite of `outbox.adoc`'s rule that begin messages are written on every field with `@outbox` or on none, an opt-in so existing builds keep working, and a wider refusal set for the builds that turn it on. If that is chosen, this hook's case rests on what the outbox cannot express (a transaction-local setting, an audit row written in code, anything that needs the request in code), and with no consumer for those yet, the item goes back to Backlog while the wider `<begin>` is filed. If both ship, the user documentation says which carries context: the begin message, with the hook for settings and code. The architect's reading is that the direction favours the declarative route for context; no page rules on declarative versus runtime extension.

## Architect consultation

`principles-architect` was consulted on taking the item up again after R1256, on the placement and the forks above. What it raised and what was done:

1. **One open path, not two "first in the transaction" mechanisms with different failure contracts.** Adopted: `open(OutermostStep step)` runs the callback and the step all or nothing, records the step on the scope, and states the order in one place; `enlist` passes `null`, so a field's scope never runs the step.
2. **Hook before the begin message falsifies `outbox.adoc`'s "first statement".** Adopted by choosing the order on purpose (the only one the provider can hold uniformly) and naming the `outbox.adoc` and relay how-to passages it restates, with what it means for rows a hook inserts.
3. **The direction favours closing the context gap declaratively, through `<begin>` on every mutation field.** Carried to Open questions as a decision for Alf or Filip, with what each answer does to this item.
4. **The selection rule decides more cases than the goal named.** Adopted: the rule is stated on the carrier's current field and its cases are enumerated. As the architect read the code, `settleField` clears the field before ending any scope, so R1252's after-commit action gets no hook, as R1252 recommends.
5. **`MutationScope` would be a second spelling of `$scope`.** Adopted: one factory, read by the instrumentation and the `@outbox` companions; the tenant moves out of the scope onto the `ConnectionKey`.
6. **Read only store-backed rows for the emitted types.** Adopted.
7. **Emit unconditionally.** Adopted (see the response to round 1).
8. **One predicate, named for what it decides.** Adopted: `neverClaimed`.
9. **No TypeSpec-shape inspection.** Adopted: the shapes are pinned by compiling the emitted units and calling them.
10. **Passages.** Taken into "Passages this changes", R1252's included.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01WkW2JJFiP6mekykcwbRePJ, 2026-12-10)

The goal is grounded in a named consumer (FS admissions' event log) and the two choices it turns on hold: running the hook only in a transaction that wrote answers the consumer's volume objection, and running it before the first write puts the context message ahead of the row changes in the WAL, which is what lets a reader enrich them as they stream. One contract with two trigger points (first jOOQ write, else commit) is clean, and the uses it cannot promise (`SET LOCAL`, `lock_timeout`) are kept out of the documentation. The shape follows `FetcherErrorLog` (an emitted interface registered on the runtime, no reflection, no runtime jar), and the symbols it builds on are in the tree (`RoutineWriteQuery`, `AutocommitWrites`, the provider's `preCommit`, `ServiceEmission`, `store_graph_session_handle`). The tests pin ordering by `txid` and WAL position. One finding holds it at Spec.

1. **A routine call counted as a write contradicts the goal's "a transaction that writes nothing gets no call".** The listener takes every `ROUTINE` as a write. A service in a mutation that calls a read-only database function through jOOQ (a lookup) then runs the hook, and on PostgreSQL the hook's message assigns the transaction an id it would not otherwise have had. What would satisfy: decide routines one way and say so, either leaving them to the commit-time probe (`pg_current_xact_id_if_assigned()` answers whether the routine wrote), at the cost of the message coming last for a procedure that writes, or keeping `ROUTINE` as a write and stating in the goal and the user documentation that a routine call counts as one.

   > **Response:** Dissolved by the placement. The hook now runs first in every outermost mutation transaction, as the transaction opens, so nothing decides whether a transaction wrote: no listener classifies statements, and a routine call, a read-only lookup included, changes nothing about whether the hook runs. The goal says outright that the hook runs whether or not the transaction writes, and grounds that in the event log counting a transaction with a context message and no row change as ignored.

Non-blocking:

* Under `ROLLBACK_ONLY` the fallback runs on the scope's own flag alone, so a write graphitron cannot see (raw JDBC, a `select` of a function that writes) gets no hook in that mode. Probably right for a development mode; one sentence in the user documentation makes the contract exact.

  > **Response:** Dissolved: there is no fallback. Under `ROLLBACK_ONLY` the hook runs first in each field's and each service-owned outermost savepoint, as in production; the user documentation says so.

* The probe `pg_current_xact_id_if_assigned()` needs PostgreSQL 13 or later, and `withMutationHook` refuses by dialect family only. State the minimum version, or refuse a dialect older than it.

  > **Response:** Dissolved: there is no probe and no dialect refusal. `withMutationHook` works on any dialect.

* The open question can be closed rather than left: emit `MutationHook`, `MutationScope` and `MutationHookException` only when the schema has a mutation root, a fact the store already states, so a build without mutations carries no hook it cannot trigger and the emitter reads what it emits from the store.

  > **Response:** Closed the other way, with the architect's reasoning: the hook types are emitted unconditionally, because the carrier's mutation field scope they attach to is emitted in every owned build, and gating only the hook would be a predicate one emitter evaluates and the runtime around it ignores. `runtime-api.adoc` holds both precedents (three unconditional hooks, `VouchedValueLimit` gated on a store fact); if gating is wanted it should gate the whole mutation field scope on `graphql_root_operation`. The emitter's inputs are store-backed rows only (`SessionIdentityRows`, `ConnectionKeyShape`).

* Name the `ExecuteListener` phase the hook runs in for the first write (`executeStart` runs the hook's statements between the write's prepare and execute, fine in JDBC but worth stating); the re-entry unit test already covers the rest.

  > **Response:** Dissolved: no `ExecuteListener` runs the hook. It runs from `open`, after the JDBC calls that open the transaction and before anything else runs in it.
