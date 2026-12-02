---
id: R1224
title: "@outbox on a transactionControl: SERVICE field writes its success messages in every transaction the service commits"
status: In Review
bucket: feature
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-01
last-updated: 2026-12-02
---

# @outbox on a transactionControl: SERVICE field writes its success messages in every transaction the service commits

## Goal

A mutation field with `@service(transactionControl: SERVICE)` and `@outbox` gets its success messages written inside the transactions its service commits, so each message sits in the same database transaction as the rows it explains, as it already does on every other `@outbox` field. Today such a field's success messages are written after the field settles, in a transaction of their own (`outbox.adoc` § When), which breaks the outbox's core promise (the message exists if and only if the write committed) and leaves a consumer that links row changes to their actor by transaction id with no actor at all: GitHub issue sikt-no/graphitron#590, where fs-plattform's event log reads the actor from a `pg_logical_emit_message` with the same transaction id as the WAL row changes. When this lands, graphitron writes the field's success messages as the last statements of every outermost transaction the service opens and commits on the `DSLContext` graphitron hands it, and only in a transaction that wrote something; a rolled-back transaction takes its messages with it. The consumer's hand-written jOOQ `TransactionListener` (`GrunnlagSporing` in opptak) and the services' own context-message code go away, and `@outbox` supplies `$scope.operationName`, which a service cannot know.

This amends what R1113 (`transactional-outbox-directive`) delivered for a `transactionControl: SERVICE` field: its after-the-field success write is the behaviour replaced here.

## Decisions taken

* **It replaces the after-the-field success write; there is no option** (Filip, 2026-12-01, recorded in `runtime-extension-points.adoc` § Transactions on the owned-path). Timing follows from `transactionControl`, which the author already states. A `perTransaction:` argument or an `on: COMMIT` outcome was considered and rejected: either splices timing into another axis and keeps two modes.
* **`ERROR` messages are unchanged**: written after the field, in a transaction of their own, also when the service committed (and messaged) transactions before it failed (Filip, 2026-12-01). One call can then leave both kinds.
* **No combined success message after the field.** The per-transaction messages are the field's success messages.
* **The escape hatch keeps today's behaviour** (Filip, 2026-12-01): off the owned path the success messages are still written once, after the service returns, in a transaction of their own. Nothing changes for a schema run that way, except that `$result` is refused on these messages on both paths, since the owned path cannot read it.
* **A jOOQ write outside any transaction is warned about** (Filip, 2026-12-01), once per calling method, knowing the check is partial (see Design § The autocommit warning).

The reporter confirmed the design on the issue (2026-12-01): warning is fine, and no field of theirs reads `$result` under `transactionControl: SERVICE`, so the refusal breaks nothing there. They run on the escape hatch today and move to owned connections and `SERVICE` together, so they get the per-transaction messages from that move on and write the message from their services until then.

## Design

### What the author sees

On a Mutation field whose `@service` says `transactionControl: SERVICE`, each `@outbox` (`on: SUCCESS`, the default) is written as the last statements of every outermost transaction the service opens and commits on the `DSLContext` graphitron hands it, in directive order, and only in a transaction that has written something. A transaction the service opens inside another joins it, as today, and adds no messages of its own. A rolled-back transaction takes its messages with it. A statement the service runs outside any transaction, and a write on a connection the service got elsewhere, carry no message.

The payload is built as it is today, from arguments, `$scope`, `$session` and the common payload, with one exception: **`$result` is refused at build** on such a message, because the message is written before the service returns. The refusal is the existing `ARGMAPPING_SOURCE_MISFIT`, with the reason "a message written in each transaction the service commits is written before the service returns, so there is no returned value to read".

If writing a message fails, the commit fails and jOOQ rolls the service's transaction back; the service's `transactionResult(...)` throws the outbox's own exception, which no `@error` channel claims (unchanged `OutboxEmitException` decline). A service that catches it carries on with that transaction's rows and message both gone.

Under the rollback-everything dev mode (`CommitPolicy.ROLLBACK_ONLY`) the service's outermost transaction is a savepoint inside the operation's discarded transaction, so its messages are written there and discarded with everything else. The "wrote something" guard may let a message through there for a service transaction that wrote nothing, since the operation transaction may already hold an id; nothing survives dev mode, so this is stated, not fixed.

On the escape hatch (`Graphitron.newGraphQL()` with a caller's `DSLContext`) the service's transactions run on a transaction provider graphitron does not own, so the messages cannot be attached to them. There they are written as today: once, after the service returns, in a transaction of their own, at most once. `runtime-extension-points.adoc` (the escape-hatch paragraph) and `outbox.adoc` say so.

On the owned path, a jOOQ write the service runs on the `DSLContext` graphitron handed it while no transaction is open (autocommit, outside `transaction(...)` / `transactionResult(...)`) logs a warning once per calling method: the write committed on its own and carries no outbox message. The check is partial, and `outbox.adoc` says what it cannot see: raw JDBC on the connection, a `select` of a function that writes, and writes a routine call makes.

### Store

The store says once that a service owns its transactions, and once when each message is written; the emitter, the refusal and the docs read those columns instead of each deriving them.

* `graphitron_occurrence_producer_service` gains `owns_transactions BOOLEAN NOT NULL`: whether the `@service` the call came from says `transactionControl: SERVICE`. Derived in `graphitron_occurrence_producer_service_rule` from `graphitron_ast_service_entry.transaction_control = 'SERVICE'` (NULL, the author writing nothing, is `false`), beside `validates`, by the same writer (`OccurrenceProducers`). Grain: one row per service producer occurrence, unchanged. The rule reaches `graphitron_ast_service_entry` through the call's directive application, as `ServiceEmission.serviceControlled` does today; the implementer confirms it stays within `ViewComplexityTest`'s join limit, or splits the derivation into a rule of its own.
* `graphitron_outbox_message` gains `written_in VARCHAR NOT NULL CHECK (written_in IN ('FIELD_TRANSACTION', 'SERVICE_COMMIT', 'AFTER_FIELD'))`, bound to `outcome` row by row with `CHECK ((outcome = 'ERROR') = (written_in = 'AFTER_FIELD'))` so a writer cannot pair them wrongly: where the message is written. `SUCCESS` on a field whose service producer owns its transactions is `SERVICE_COMMIT`; any other `SUCCESS` is `FIELD_TRANSACTION`; `ERROR` is `AFTER_FIELD`. Derived in `graphitron_outbox_message_rule` by a left join to `graphitron_occurrence_producer_service` on the occurrence the rule already reaches (`occurrence_*_ref`); `outbox` declares `occurrence-producers` upstream in `meta_stage_dependency`, so the read is legal. Writer and sweep unchanged (`Outboxes.messages`). Its comment follows `outcome`'s: the one fact the emitter, the key rule, the defects and the docs read. The grain is where the generated code writes the message on the owned path: the store cannot see the path, which the deployment chooses, so the comment says that off the owned path a `SERVICE_COMMIT` message is written once after the service returns, and that `$result` is refused on it there too (the ruling above).
* The key rule decides the refusal. `graphitron_outbox_key_rule.sql` resolves a `$result` key only on a message written in the field's transaction, after the value exists: every `$result` arm (the two DML arms, bare and `$result.`, and the service-value arm, "A $result over a service's returned value") reads `m.written_in = 'FIELD_TRANSACTION'` in place of `m.outcome = 'SUCCESS'`. Under the CHECK the DML arms keep the same rows, and the service-value arm stops resolving `$result` on a `SERVICE_COMMIT` message, which is what leaves the entry unkeyed for the defect rule to explain. The `$error` arm stays on `m.outcome = 'ERROR'`: `$result` depends on timing and `$error` on outcome, and each gate reads the one fact it depends on. The service-value arm's header comment says why it is gated on timing. Because the store then holds no `RESULT` key on a `SERVICE_COMMIT` message, `OutboxEmitter.renderService` can drop its `result` parameter for those rows (Emitter below).
* The `ARGMAPPING_SOURCE_MISFIT` rule (`graphitron_outbox_entry_defect_pair_rule` and the `pair_defect` CTE in `graphitron_outbox_entry_defect_rule.sql`, which carry the same SQL) explains what the key rule declined, reading the same column. `outbox_unkeyed` carries the stored `written_in` from `graphitron_outbox_message` next to `outcome` (it does not join `graphitron_occurrence_producer_service` to work the timing out again), and its comment's "on which outcome" becomes "on which outcome and timing". In the `WHERE`, the `$result.` disjunct `(rl.key_name IS NOT NULL OR u.outcome = 'ERROR')` becomes `(rl.key_name IS NOT NULL OR u.written_in <> 'FIELD_TRANSACTION')`, which admits both refusals in one disjunct (bare `$result` is already admitted). In the `CASE`, the `$result` arms read `written_in`, one arm per value other than `FIELD_TRANSACTION`: `AFTER_FIELD` keeps today's reason ("an ERROR message is written after the rollback, when nothing the call wrote is left"), and `SERVICE_COMMIT` gains the reason above, both ahead of the `$error` arms. The `$error`-on-`SUCCESS` arm stays on `outcome`.
* Readers move: `ServiceEmission.serviceControlled` reads `owns_transactions` instead of joining `graphitron_ast_service_entry` itself. `graphitron_write_entry_defect_rule`'s `SERVICE_TRANSACTION_OUTSIDE_MUTATION` keeps reading the authored token, since it judges what was written where, before any occurrence exists.

### Emitter

* `OutboxQuery.Message` carries `writtenIn` (an enum mirroring the column), read from `graphitron_outbox_message.written_in`. `Row.successMessages()` keeps its meaning.
* `ServiceEmission.written`, service-controlled arm: instead of `afterSettle`, the wrapper installs the success companion on the transaction provider of the `DSLContext` it was handed for the duration of the service call:

```java
static String outboxServiceWriteOneWritten(DataFetchingEnvironment env, DSLContext dsl) throws Exception {
    var provider = GraphitronTransactionProvider.of(dsl);       // null off the owned path
    if (provider == null) {                                      // escape hatch: today's write, after return
        var answered = Fetchers.outboxServiceWriteOneCall(env, dsl);
        GraphitronTransactionProvider.owned(dsl).transactionResult(tx -> {   // via OwnedScope.transactionResult
            Fetchers.outboxOutboxServiceWriteOne(DSL.using(tx), env);
            return null;
        });
        return answered;
    }
    provider.requireOutboxDialect();                             // refuses before the service runs
    var previous = provider.beforeOutermostCommit(tx -> Fetchers.outboxOutboxServiceWriteOne(tx, env));
    try {
        return Fetchers.outboxServiceWriteOneCall(env, provider.warningAutocommitWrites(dsl));
    } finally {
        provider.beforeOutermostCommit(previous);
    }
}
```

  Names are the implementer's to settle; the shape is the commitment: installed before the call, removed in `finally`, on the provider of the connection the service was handed. A service mutation writes on one tenant connection (refused otherwise), so one provider is the right grain. The escape-hatch write is rendered through `OwnedScope.transactionResult`, as today's is: `OwnedScopeSeamGuardTest` refuses an emitted transaction rendered any other way.
* `OutboxEmitter.renderService` loses its `result` parameter for a `SERVICE_COMMIT` row (no `$result` leaf can reach it); the `FIELD_TRANSACTION` companion keeps it. One companion serves both paths: the provider's pre-commit step on the owned path, the after-return write on the escape hatch.
* Deleted: `ServiceEmission.afterSettle` (its escape-hatch half survives inline in the wrapper above); in `MutationFieldScopeEmitter`, `onFieldSuccess`, the field scope's `onSuccess` and `successEvents`, and the settle branch that writes them. The failure path (`onRollback`, `afterRollback`) is untouched.

### Emitted transaction provider

`GraphitronTransactionProvider` gains one slot and one step:

* `beforeOutermostCommit(PreCommit step)` sets the step and returns the previous one; `PreCommit` is a nested functional interface `void run(DSLContext tx)`. `static GraphitronTransactionProvider of(DSLContext dsl)` returns the provider bound to `dsl`'s configuration, or `null`.
* In `commit(ctx)`, after the `rollbackOnly` check and before `close(closing, false)`, inside the same `try`: when a step is set, `closing` is not `Joined`, and `closing` is the bottom of the stack (`scopes.size() == 1`), and the transaction has written something, run the step on `DSL.using(ctx.configuration())`. A throw leaves the scope open, so jOOQ's follow-up rollback closes it exactly once, the contract the provider already states.
* "Has written something" is a private `transactionWrote(Configuration)` on the provider, one query on the open transaction, switched on the configuration's dialect family: PostgreSQL `select pg_current_xact_id_if_assigned() is not null`, Oracle `select dbms_transaction.local_transaction_id from dual` is not null; any other family is refused, since `@outbox` targets are PostgreSQL and Oracle only. The refusal is made by `requireOutboxDialect()`, which the wrapper calls before installing the step, so an unsupported dialect fails the request before the service writes anything rather than rolling its work back inside every commit. The dialect is read at run time from the configuration the pinned connection was bound with, because the store does not state a dialect and the deployment chooses it, not the schema; the architect's preference for a captured dialect fact is noted, and adding one is out of scope here.
* The carrier's own field scopes (`open` / `end`) never run the step: the step is set only around a service-controlled call, and such a field opens no scope of graphitron's.

### The autocommit warning

The provider also hands out the `DSLContext` the service gets: `warningAutocommitWrites(dsl)` returns `dsl` over a configuration derived with one more `ExecuteListener` appended (`Configuration.deriveAppending`, so the session handle in `data()`, the provider, and any listener a consumer adds survive). Its `executeStart` warns when the statement is a write (`ExecuteContext.type()` is `WRITE` or `BATCH`; jOOQ 3.20.11 reports `WRITE` for `INSERT`, `UPDATE` and `DELETE` with or without `RETURNING`, fetched or executed, and for a plain-SQL write, and `READ` for a `select` of a function) and the provider has no open scope, naming the calling method found by the same stack walk `reportConsumerJoin` uses, once per calling method for the life of the process (a set beside `REPORTED_JOINS`), and naming the field. It never refuses: the statement runs. Under dev mode the connection's autocommit is off but no scope of the service's is open, so the warning fires there too, as it should, since production would have committed the write on its own. Off the owned path there is no provider and no warning; the escape hatch writes its messages after return anyway.

This is also the seam R1129's transaction-start hook would use: a begin phase beside this pre-commit phase on the same stack, not a second mechanism.

### Docs

* `outbox.adoc`: § When, the `transactionControl: SERVICE` paragraph is rewritten to the behaviour above (per outermost transaction, the "wrote something" guard, nested scopes, autocommit statements and other connections carry no message, the autocommit warning and what it cannot see, dev mode, the escape hatch writing after return as today); the opening "a call that commits writes its success messages and no failure message" is qualified for service-controlled fields; the `$result` row says it is refused on such a field.
* `service.adoc` § transaction-demarcation: the `@outbox` sentence follows.
* `runtime-extension-points.adoc`: the ruling paragraph becomes the stated behaviour, keeping the attribution.
* The `ARGMAPPING_SOURCE_MISFIT` fragment needs no change: its text is general and the reason is in the detail.

## Retired vocabulary

`onFieldSuccess`, `afterSettle`, `successEvents`, the field scope's `onSuccess`; the prose "its messages follow the field's outcome" and "at most once" applied to success messages of a service-controlled field.

## Architect consultation

`principles-architect` was consulted at filing and on this spec. Taken: replace rather than add a mode; state ownership and timing once in the store; reuse `ARGMAPPING_SOURCE_MISFIT`; the guard in SQL; one provider seam shared with R1129; the `written_in`/`outcome` CHECK; the defect rule reading the stored column; the dialect refused before the service runs; a unit test for the wrapper. On the round 1 revision: the key rule's `$result` arms read `written_in = 'FIELD_TRANSACTION'` (an allow-list on the timing fact) rather than adding a `written_in <> 'SERVICE_COMMIT'` exclusion beside the outcome predicate, under the decide-once principle; the defect rule's `$result` arms read the same column, so the refusal and its reason cannot drift; the `written_in` grain is stated for the owned path; the fact document pins the absent key row. Diverged: the dialect is read at run time rather than captured, since the store states none and the deployment chooses it (the architect judged this defensible). Raised and decided by Filip: the escape hatch keeps today's write, so no break there.

## Tests

* **Unit** (`GraphitronTransactionProviderGeneratorTest` or beside it): the emitted provider compiled and driven over a connection: the step runs on the outermost commit only, not on a `Joined` commit nor on the carrier's `end`; a throwing step leaves the scope open and the follow-up rollback closes it; `beforeOutermostCommit` restores the previous step.
* **Unit, the wrapper**: the emitted service-controlled wrapper compiled and called (as `FillEmitterTest` does): the step is installed before the service call and the previous one restored in `finally`, also when the service throws; an unsupported dialect is refused before the service is called; off the owned path the messages are written once after the service returns.
* **Unit, the warning**: a jOOQ `INSERT` with no open scope warns once naming the calling method, a second one from the same method does not, one inside `transactionResult` does not, and a `SELECT` does not; the statement runs in every case.
* **Fact documents**: `scenarios/` pins `owns_transactions` on a service-controlled and a plain service producer, and `written_in` for all three values; `defects/outbox-service-result.graphqls` (or a sibling) pins `$result` and `$result.<member>` refused on a service-controlled `SUCCESS` message with the new reason, and no `graphitron_outbox_key` row for either key, so the guarantee `renderService` relies on is pinned where the store produces it; the existing `ERROR` + `$result` refusal keeps its reason, now read off `written_in`.
* **Execution, PostgreSQL** (`ServiceOutboxExecutionTest`, the sakila fixtures `outboxServiceWriteOne` and `outboxServiceOwnThenThrow` and new siblings):
  * a service committing two transactions leaves two messages, each with the transaction id of its rows (`xmin` of the written row equals the message row's);
  * a transaction that only reads leaves no message;
  * a transaction the service rolls back leaves no message and no rows;
  * a nested `transactionResult` inside the outer one adds no message;
  * a service that commits and then throws leaves its success message and its `ERROR` message;
  * the message failing to write rolls back that transaction's rows;
  * dev mode leaves nothing;
  * a service that writes outside a transaction commits its row with no message and logs the warning once;
  * off the owned path the message is written after the service returns, as today (`offTheOwnedPath_aServiceControlledField_writesItsMessageAtOnce_afterItsServiceReturned` kept, its `$result` key dropped).
* **Retirement**: the retired names gone from main and test sources (grep at the Done gate).

## Implementation

Shipped in `8e336dd` (`feat(R1224)!`), one commit, verified by a full `mvn install -Plocal-db -T 1C` on the tree rebased onto trunk. Where it departs from the plan's wording:

* **The warning's callback.** The provider holds no logger, so the carrier names the write: the provider's one constructor takes a second `Consumer<String>` (`autocommitWrite`) beside `consumerJoin`, and the carrier's `warnAutocommitWrite` keeps the once-per-method set (`REPORTED_AUTOCOMMIT_WRITES`, beside `REPORTED_JOINS`) and logs the method and the running field's path. The stack walk moved into a shared static `caller()` that `reportConsumerJoin` now uses too; the listener is a nested class of the provider so its frames are skipped by the provider's own name.
* **`requireOutboxDialect(DSLContext dsl)`** takes the context, since the provider holds a `Connection` and no dialect.
* **The write probe runs on the raw JDBC connection,** not through jOOQ, so no `ExecuteListener` (the warning's or a consumer's) sees it. PostgreSQL's probe is `select pg_current_xact_id_if_assigned()`, which needs PostgreSQL 13 or later. A row lock counts as a write, which `outbox.adoc` says (the round 2 note).
* **`PreCommit`'s name lives on `OwnedScope`** (`OwnedScope.preCommit(provider)`), since `emit` does not import `rewrite.generators`; the generator reads the constant from there.
* **`renderService`** keeps its `resultType` parameter and leaves the `result` parameter off where `Row.successWrittenOnServiceCommit()`; it throws if a `$result` leaf reaches such a row, which the store's key rule makes unreachable.
* **The wrapper unit test** (`ServiceCommitWrapperTest`) compiles `ServiceEmission.serviceCommits` (package-private for it) beside the real emitted provider. The warning's once-per-method is the carrier's, so it is pinned at the execution tier (`aWriteOutsideAnyTransaction_commitsWithNoMessage_andIsWarnedAboutOncePerCallingMethod`); the provider's unit test pins the naming, the scope check and that a `SELECT` is not reported.
* **Fact documents.** `owns_transactions` is pinned in `scenarios/occurrence-producer` (a new `Mutation.runFilmOwned`), since a second document pinning that relation trips `FactExpectationTest.duplicatePinsDoNotGrow`. `written_in`'s three values are pinned in `scenarios/outbox-error-outcome` and the new `scenarios/outbox-service-transactions`; the refusal, with no `graphitron_outbox_key` row for `$result` or `$result.<member>`, in the new `defects/outbox-service-commit-result` rather than `defects/outbox-service-result`, whose path relations a new path field would have re-pinned.
* **Execution fixtures.** `outboxServiceWriteOne`'s service writes in autocommit, so on the owned path it now carries no message; it stays for the escape-hatch test, and six new `MutationScopeService` fixtures (`outboxServiceCommitTwice` and siblings, events defaulted to their coordinates since events are unique) carry the owned-path cases in `MutationScopeExecutionTest`. The message-failure case makes the service's transaction read-only after its write. `aServiceControlledField_thatFailsAfterItsServiceCommitted_writesItsFailureMessageOnly` became `..._writesItsSuccessAndItsFailureMessages`.
* **A latent bug went with the deletions:** `afterSettle` called `onFieldSuccess`, which the carrier emitted only when the graph had an `ERROR` message.

Take-up consultation with `principles-architect`: it raised (1) an inner join to `graphitron_ast_service_entry` would drop producer rows for a configured application with no source position: the rule uses a correlated `EXISTS`, which drops nothing; (2) keep logging on the carrier behind the existing callback seam: taken, as above; (3) pass the configuration for the dialect: taken; (4) the retirement grep would hit `"afterSettle"` in the provider test's field-name list: removed. Retirement grep at handover: `onFieldSuccess`, `afterSettle`, `successEvents`, `field.onSuccess` and the "follow the field's outcome" prose have no hits outside `roadmap/`.

## Reviewer findings

### Round 1 (Spec → Ready, 2026-12-01, session_01FY5UvvfckZcatAu4yUSHUg): request revisions

The goal is clear and reachable. Every symbol, relation, fixture and test the spec names exists as named, and the provider seam is the right one to extend. The `scopes.size() == 1` test holds in dev mode too, because a service-controlled field's acquisition only turns autocommit off and pushes no scope. `outbox` → `occurrence-producers` is declared in `meta_stage_dependency`. One gap fails question 2: as written, the `$result` refusal cannot fire for the case it exists for.

**Question 2: the `$result` refusal is planned in the wrong rule.** Store § third bullet puts the refusal in `outbox_unkeyed`, the CTE shared by `graphitron_outbox_entry_defect_pair_rule.sql` and `graphitron_outbox_entry_defect_rule.sql`. But `outbox_unkeyed` admits only entries with `NOT EXISTS (... graphitron_outbox_key ...)`, meaning entries the key rule did not resolve. `graphitron_outbox_key_rule.sql`'s service-value arm (the `UNION ALL` branch "A $result over a service's returned value", `WHERE ... m.outcome = 'SUCCESS'`) resolves a well-formed `$result` or `$result.<member>` on every `SUCCESS` message of a `SERVICE` producer, service-controlled ones included. Two consequences follow. A carriable `$result` on a `SERVICE_COMMIT` message gets a `graphitron_outbox_key` row, never reaches `outbox_unkeyed`, and raises no defect. And the key then reaches `OutboxEmitter.renderService`, which the plan has dropping its `result` parameter for exactly these rows. Today `ERROR` stays out of that arm through `m.outcome = 'SUCCESS'`, and that exclusion is what lets the defect rule's `ERROR` + `$result` arm see the entry.

What would satisfy it: add the key rule to Store. Its service `$result` arm (and the DML `$result` arms, if `written_in` is meant to be checked independently of producer kind) stops resolving when `m.written_in = 'SERVICE_COMMIT'`, so the entry falls into `outbox_unkeyed` and the new `CASE` arm names it. Then restate the `outbox_unkeyed` bullet to match: `$result` is already in the defect rule's `WHERE`, and `$result.%` needs the new `written_in` disjunct because `rl.key_name` is only set for a path that lands. The planned fact document (`$result` and `$result.<member>` refused on a service-controlled `SUCCESS` message) pins exactly this, so the Tests section needs no change.

> Response (author revision, 2026-12-01): taken, in the shape the architect recommended over a bare exclusion. Store gains a key-rule bullet: every `$result` arm of `graphitron_outbox_key_rule.sql` reads `m.written_in = 'FIELD_TRANSACTION'` in place of `m.outcome = 'SUCCESS'`, so the service-value arm no longer keys `$result` on a `SERVICE_COMMIT` message, and the DML arms keep the same rows under the CHECK. The defect-rule bullet is restated as explaining what the key rule declined: its `$result.` `WHERE` disjunct and its `$result` `CASE` arms read `written_in` (`AFTER_FIELD` keeps the rollback reason, `SERVICE_COMMIT` gets the new one). The planned fact document also pins that no `graphitron_outbox_key` row exists for either key.

**Non-blocking.**

* The wrapper sketch's escape-hatch arm opens `dsl.transaction(...)` directly. `OwnedScopeSeamGuardTest` refuses any emitted transaction not rendered through `OwnedScope.transactionResult`, so the implementer keeps today's `OwnedScope.transactionResult(outbox.provider(), "dsl")`. The sketch says names are the implementer's, so this is a note, not a finding.

  > Response: the sketch now renders the escape-hatch write as `GraphitronTransactionProvider.owned(dsl).transactionResult(...)`, and the Emitter section says it goes through `OwnedScope.transactionResult` because of `OwnedScopeSeamGuardTest`.
* The autocommit warning keys on `ExecuteContext.type()` being `WRITE` or `BATCH`. Before relying on that, confirm how jOOQ 3.20 classifies an `insertInto(...).returning(...).fetch()`, which is a `ResultQuery`. If it reports `READ`, the warning misses the most common service write shape. That belongs in `outbox.adoc`'s list of what the check cannot see, or the check should also look at the rendered statement.

  > Response: confirmed against jOOQ 3.20.11 over a `MockConnection`. `INSERT`, `UPDATE` and `DELETE`, with or without `RETURNING` and fetched or executed, report `WRITE`; a plain-SQL insert reports `WRITE`; a batch reports `BATCH`; a `select` of a function reports `READ`, which is already on the list of what the check cannot see. The autocommit-warning section states this.

### Round 2 (Spec → Ready, 2026-12-01, session_01FY5UvwHefxwWLJ9Uy3cEEe): sign off

Both questions pass. The goal reads cleanly: on a `transactionControl: SERVICE` field, the success messages move from one after-the-field write into each outermost transaction the service commits on the handed `DSLContext`, so the message shares the transaction id of the rows it explains. `$result` is refused on those messages, the escape hatch keeps writing after return, and a write outside any transaction gets a warning. The plan extends the seams already in the tree: the emitted `GraphitronTransactionProvider`'s commit path, which the owned path's `DSLContext` already carries (`dsl.configuration().set(provider)`), and timing and ownership stated once in the store. The round 1 finding is resolved where it belongs, since the key rule's `$result` arms now gate on `written_in`.

**Non-blocking.**

* Execution tests: `ServiceOutboxExecutionTest` runs only on the escape hatch (`Graphitron.newGraphQL()` over the caller's `DSLContext`). The owned-path and dev-mode cases listed under it need the owned runtime, which `MutationScopeExecutionTest` sets up. That class also holds `aServiceControlledField_thatFailsAfterItsServiceCommitted_writesItsFailureMessageOnly`, which asserts no `MarkerOwnThrown` message, the opposite of the "commits then throws leaves both" decision, so it has to be rewritten rather than kept. The `outboxServiceWriteOne` fixture has no `$result` key, so the escape-hatch test has nothing to drop.
* "Has written something": on PostgreSQL `SELECT ... FOR UPDATE` assigns a transaction id, and on Oracle a row lock starts a local transaction. A transaction that only locks rows therefore gets a message. Worth one clause in `outbox.adoc`, and the "only reads" execution case should use a plain read.
