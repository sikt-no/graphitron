---
id: R1233
title: "Nested transactions on the owned path take a savepoint instead of joining the outermost one"
status: In Progress
bucket: bug
priority: 1
theme: runtime-connection
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# Nested transactions on the owned path take a savepoint instead of joining the outermost one

## Goal

On the owned-connection path (the execution mode where graphitron pins one connection per operation and owns its lifecycle, `runtime.newGraphQL(schema)`), a `transaction(...)` or `transactionResult(...)` that a `@service` opens inside a transaction that is already open takes a savepoint, as it does under jOOQ's default provider everywhere else: leaving it normally keeps its writes, leaving it by an exception undoes exactly its writes, and a service that catches that exception carries on in a transaction that is still usable and commits the rest. Today such a scope is flattened into the outermost transaction: it takes no savepoint, and a failure inside it fails the whole outermost transaction even when the service caught it. That breaks services that tolerate failure per item, which is what blocks FS opptak from moving to owned connections. This holds inside the transaction graphitron opens for a mutation field, inside one a `transactionControl: SERVICE` service opens itself, and inside one a Query `@service` opens. Graphitron's own generated writes take no savepoint: inside an open transaction they run in it rather than opening one.

The consumer case, from opptak's quota batch on a `transactionControl: SERVICE` field (shape reduced to the point):

```java
public static BatchResult addQuotas(DSLContext ctx, List<QuotaInput> items) {
    return ctx.transactionResult(outer -> {
        var failures = new ArrayList<ItemError>();
        for (var item : items) {
            try {
                outer.dsl().transaction(inner -> insertQuota(inner.dsl(), item));
            } catch (NotAuthorizedException e) {
                failures.add(ItemError.of(item, e));      // skip this item, keep the others
            }
        }
        return new BatchResult(failures);
    });
}
```

With one unauthorised item, the batch should commit every other item and report the one failure. Today the whole batch fails with the item's error and nothing commits (`KvoteMutationsIT.batchLeggTilUtdanningstilbudKvoterAnnetLaerestedManglerTilgang` and `batchFjernUtdanningstilbudKvoterKvoteIBruk`, red on graphitron 10.0.0-RC60 in fs-plattform's BAT-514 step 0). After this item it behaves as it does on the escape hatch, where the consumer supplies the `DSLContext` and jOOQ's default provider runs the transactions.

The rule is recorded as a ruling (Alf, 2026-12-02) in `docs/architecture/reference/runtime-extension-points.adoc` § "Transactions on the owned-connection path". The join rule it withdraws gave a service's nested `transactionResult` a different meaning on the owned path than everywhere else, and its premise that graphitron offers no per-field opt-out no longer holds since `transactionControl: SERVICE`.

## What changes for a consumer

* A caught nested failure no longer fails the field or the outermost transaction: the nested scope's writes are rolled back to its savepoint, and everything else the field wrote commits when the field succeeds. A field still rolls back as a whole when its fetcher, or anything under it, throws, whether or not an `@error` channel claims the exception, and when a GraphQL error lies under its path. Those rules are untouched.
* On PostgreSQL a failed statement inside a nested scope no longer leaves the transaction aborted for the service: the rollback to the savepoint makes it usable again. A failed statement outside any nested scope still aborts the transaction, and the field is still reported as failed on that account.
* The field error "A nested transaction in this field failed; the field's writes were rolled back" and the per-method warning "… joined the enclosing transaction … and took no savepoint" are gone. No other error text changes. In particular, the `transactionControl: SERVICE` prefix "The service failed; graphitron rolled nothing back …" stays.
* Each nested scope a service opens is a savepoint, and on PostgreSQL a savepoint that writes is a subtransaction. A transaction with more than 64 writing subtransactions overflows the backend's cache and slows visibility checks across the cluster until it ends. That cost is the service's own choice, exactly as on the escape hatch, and the reference page says so as advice to service authors. Graphitron enforces nothing about it.
* Dev mode (`CommitPolicy.ROLLBACK_ONLY`, which discards every write at the end of the operation) behaves as production does: a nested scope is a savepoint inside the field's savepoint, or inside the service's own transaction, which is itself a savepoint there.

This is a breaking change in what commits: a service that relied on a caught nested failure still failing its field now commits the field's other writes. The commit carries `!` and a `BREAKING-CHANGE:` footer, and the Done changelog line opens with "Breaking:".

## Implementation

Terms used below. A *scope* is one entry on the emitted provider's stack of open transactions: the field's own (opened by the connection carrier, the per-operation runtime object that hands out the pinned connection and settles each mutation field), or one jOOQ opened through `begin`. `TopLevel` is a scope that turned autocommit off; `Savepointed` is a scope that holds a JDBC savepoint.

### `GraphitronTransactionProviderGenerator`, the emitted `GraphitronTransactionProvider`

* **`begin` on a non-empty stack takes a savepoint.** A private `nest()` calls `connection.setSavepoint()` and only then pushes a `Savepointed` scope, so a refused savepoint (on PostgreSQL, `25P02` inside an aborted transaction) records no scope. `begin` turns the `SQLException` into `DataAccessException("Could not begin transaction")`, and jOOQ's follow-up rollback finds no scope and leaves the enclosing one untouched, which is the existing all-or-nothing open contract. An empty stack still goes through `open()`, unchanged. `open()` keeps refusing a non-empty stack, with its message reworded to say that a nested scope is opened by `begin`.
* **Closing needs no new code.** `close` already dispatches `Savepointed`: on failure it rolls back to the savepoint, otherwise it releases it through `releaseSavepoint`, which tolerates Oracle's unsupported release. A nested scope reaches it through the existing `commit` and `rollback`. `rollback` loses its `Joined` arm. `commit` and `end` lose their rollback-only throws.
* **The pre-commit step runs on the outermost commit only.** The guard becomes `preCommit != null && scopes.size() == 1 && transactionWrote(...)`; the `!(closing instanceof Joined)` conjunct goes. A nested savepoint's commit runs no step, since `scopes.size() > 1`.
* **`inTransaction(DSLContext dsl, TransactionalCallable<T> body)`, a new public static, replaces `owned(dsl)`.** It is the head `OwnedScope.transactionResult` renders.
  * Where `of(dsl)` is a provider whose stack is non-empty, it runs `body.run(dsl.configuration())` directly and makes no JDBC call.
  * A thrown `RuntimeException` or `Error` propagates unchanged; any other `Throwable` is wrapped as `new DataAccessException("Rollback caused", cause)`. That matches what `DSLContext.transactionResult` throws, so a generated fetcher's failure reaches `ErrorRouter` the same way on both arms.
  * Otherwise it returns `dsl.transactionResult(body)`. On the owned path with an empty stack that opens a `TopLevel` (or, under `ROLLBACK_ONLY`, a `Savepointed`) scope; off the owned path it is jOOQ's default provider, unchanged.
* **The configuration mark goes.** `owned`, `isOwn`, `OWN_SCOPE_KEY` and `isOwn`'s use in `begin` are deleted. With them goes the leak where the `@outbox` service arm handed the service a context that carried the mark (`ServiceEmission.written`'s `DSL.using(tx)`).
* **Deleted:**
  * the `Joined` nested type, `join(boolean)`, and the `rollbackOnly`, `consumerFailure` and `cause` fields on `Scope`;
  * `markRollbackOnly`, `reportConsumerJoin`, and the `consumerJoin` field with its constructor parameter.
  * The constructor becomes `(Connection, CommitPolicy, Consumer<String> autocommitWrite)`.
  * `caller()` stays, since `AutocommitWrites.executeStart` uses it.
* **The class javadoc's "Every close names the scope its open recorded" and join paragraphs** are rewritten to the savepoint rule.

### `OwnedScope`

`transactionResult(provider, dsl)` renders `$T.inTransaction($L, tx -> `. The caller still appends the body and the closing parenthesis, so the call sites need no change:

* `TypeFetcherGenerator.renderTransactionalKeyFetch` and `perRowLoop`;
* `RoutineWriteEmitter.captureTransaction`;
* `OutboxEmitter.renderFailed`;
* `ServiceEmission.written` and `serviceCommits`.

The class javadoc says what the seam is for now: graphitron's own write takes no savepoint inside an open scope. `preCommit` and `provider` are unchanged. `OwnedScopeSeamGuardTest` keeps guarding that no emitter renders a transaction any other way, retargeted to the new head.

### `MutationFieldScopeEmitter` and the carrier (`ConnectionRuntimeClassGenerator`)

* **`settleField`** drops the rollback-only arm of its scan, along with the `nested` cause it carried and the report it returned. The rest of settling stays as is:
  * the failed flag, an error under the path and a timed-out key;
  * the PostgreSQL `select 1` probe that catches an aborted transaction;
  * commit ordering.
* **Deleted:**
  * `NestedScopeFailedException` (`NESTED_SCOPE_FAILED_CLASS_NAME`, `nestedScopeFailedType`);
  * `reportedJoins` / `REPORTED_JOINS` and `warnConsumerJoin`.
  * `entryFor` and `writeOnFreshConnection` build the provider with the three-argument constructor.
  * The class javadoc's "Every jOOQ transaction inside the field then joins it" and its `NestedScopeFailedException` paragraph are rewritten.
* **Unchanged:** the `enlist` branch for a service-controlled field under `ROLLBACK_ONLY` (autocommit off, no scope). The service's first `begin` is still a `Savepointed` outermost scope there, and its nested ones are now savepoints too.

### Error reporting

* **`ErrorRouterClassGenerator`**: the settle-failure method loses its `NestedScopeFailedException` arm.
* **`GraphitronConnectionInstrumentationGenerator.settle`**: loses its `NestedScopeFailedException` arm (`fieldReported()`).

### Documentation, in the same change

* **`docs/architecture/reference/runtime-extension-points.adoc` § "Transactions on the owned-connection path":**
  * The ruling paragraph loses its last sentence ("Until the runtime is changed to match …").
  * The paragraph after it ("Inside the field there is one transaction and no savepoints …") is replaced by the savepoint rule and the PostgreSQL subtransaction advice from "What changes for a consumer".
  * The `ROLLBACK_ONLY` paragraph's "That is the only savepoint Graphitron takes" goes.
* **`docs/manual/reference/directives/service.adoc`, the `transaction-demarcation` bullet:** the join sentences for Mutation and Query fields become the savepoint rule, and "a service cannot commit in steps or carry on past a failed nested scope inside one field" becomes what is true: it can carry on past a failed nested scope, and still cannot commit in steps inside a `GRAPHITRON` field.
* **`docs/manual/reference/directives/outbox.adoc`:**
  * "A transaction the service opens inside another joins it and adds no messages of its own" becomes: it is a savepoint inside it and adds no messages of its own, and the outermost commit writes them once.
  * "nested transactions included, commits with the messages or rolls back with them" is checked against the savepoint rule: a nested scope rolled back to its savepoint takes only its own writes with it.
* **`docs/manual/how-to/error-channel.adoc` Pitfalls:** the "joins it, so catching that transaction's failure inside the service does not save the field" bullet is rewritten.
* **`docs/manual/how-to/test-your-schema.adoc`:** the nested-failure note is reread against the new rule.
* **`graphitron-model`'s `directives.graphqls`:** the `TransactionControl.GRAPHITRON` description "a transaction the service opens joins it" becomes "is a savepoint inside it".
  * The `supported-directives.adoc` page that `docs/manual/_generated/` renders from it is regenerated by the build.
* **Roadmap bodies that rely on the join:** R1113 `transactional-outbox-directive.md` ("a joined scope", "a rolled-back joined scope") and R1129 `mutation-transaction-hook.md` (`NestedScopeFailedException` emitted in every owned build) are corrected in the implementation commit.
* **Superseded item:** R1183 `propagated-nested-failure-reported-once.md` exists only because of the named nested-failure error this item deletes. It is Discarded in the Done commit, and its changelog entry names this item as the absorber.

## Retired vocabulary

Grepped at the Done gate. Bare "joined" is not on the list because it collides with the joined-table vocabulary; the entries are specific tokens and phrases:

* `NestedScopeFailedException`, `NESTED_SCOPE_FAILED_CLASS_NAME`, `nestedScopeFailedType`
* `markRollbackOnly`, `rollbackOnly`, `consumerFailure`, `reportConsumerJoin`, `consumerJoin`, `warnConsumerJoin`, `reportedJoins`, `REPORTED_JOINS`
* `isOwn`, `OWN_SCOPE_KEY`, `.owned(dsl)`
* the `Joined` scope variant: `instanceof Joined`, `join(own)`
* "A nested transaction in this field failed", "took no savepoint", "joins the field's transaction", "nested ones join it", "joins the enclosing", "flattened into" used of transactions

## Tests

The existing tests that pin the join are rewritten to pin the savepoint, not deleted, so each behaviour the join covered keeps a test of what replaces it.

### Unit tier: `GraphitronTransactionProviderGeneratorTest`

Compiles the emitted provider and drives it over a recording connection.

**Rewritten:**

* `provider_hasExactlyOneConstructor_andNoSettleCallbackSeam`: one `Consumer` parameter.
* `nested_joinsTheOpenTransaction_withNoJdbcCall` → `nested_takesASavepoint_andItsCommitReleasesIt`.
* `nestedRollback_marksTheOutermostScopeRollbackOnly_soItRefusesToCommit` → `nestedRollback_rollsBackToItsSavepoint_andTheOuterScopeCommits`.
* `nestedFailure_caughtByTheOuterBody_stillFailsTheOuterTransaction` → `nestedFailure_caughtByTheOuterBody_theOuterTransactionCommits`.
* `nestedScope_overAnAbortedPostgresTransaction_joinsAndCannotFailToOpen` → `nestedBegin_whoseSavepointIsRefused_recordsNoScope_andTheEnclosingScopeStaysOpen`.
* `nestedFailure_underRollbackOnly_failsTheFieldSavepoint_andTakesNoSavepointOfItsOwn` → `nestedScope_underRollbackOnly_isASavepointInsideTheFieldsSavepoint`.
* `fieldScope_withANestedJooqTransaction_closesCleanly`: asserts one savepoint, then its release.
* `fieldScope_withAFailedNestedScope_refusesACommittedEnd_andRollsBackWhenEndedAsFailed` → `fieldScope_withAFailedNestedScope_rollsBackToTheNestedSavepoint_andEndsCommitted`.
* `closingAScopeThatIsNotInnermost_isRefused_andTheInnerScopeStillClosesNormally` and `fieldScope_endedWhileANestedScopeIsOpen_isRefused_andTheStackIsUnchanged`: event lists updated for a savepointed inner scope.
* `preCommitStep_runsOnTheOutermostCommitOnly_andNotOnAJoinedOne` → `…_andNotOnANestedSavepoint`.

**Deleted:**

* `aScopeAConsumerOpensThatJoins_isReportedWithItsCallingMethod_andAnOwnScopeIsNot`;
* `aConsumersNestedFailure_recordsItsCause_andAnOwnScopesDoesNot`;
* `owned_marksTheScopesItOpens_andLeavesTheCallersContextUnmarked`.

Their behaviour no longer exists.

**New:**

* `inTransaction_insideAnOpenScope_runsTheBodyInline_withNoJdbcCall`.
* `inTransaction_insideAnOpenScope_rethrowsARuntimeExceptionUnchanged_andWrapsACheckedOneAsJooqDoes`.
* `inTransaction_withNoOpenScope_opensATopLevelTransaction`.
* `inTransaction_onAForeignProvider_delegatesToTheContextsTransaction`.

### Unit and pipeline tiers, elsewhere

* `ServiceCommitWrapperTest`: the reflective provider construction is updated for the three-argument constructor.
* `TenantScatterSubstrateTest`:
  * `mutationField_aFailedConsumerScope_commitsNoConnection_andReportsTheNestedFailure` → `mutationField_aCaughtNestedFailure_commitsEveryConnection`;
  * `mutationField_aFailedOwnScope_rollsTheFieldBack_butAddsNoNestedFailureReport` keeps its assertion without `owned`.
* `OwnedBuildSettleSurfaceTest`: no longer expects a `NestedScopeFailedException` nested type.
* `OwnedScopeSeamGuardTest`: retargeted to `inTransaction`, both cases kept.
* `FetcherPipelineTest`, `OutboxPipelineTest` and `SingleRecordPayloadPipelineTest`: their assertions on the rendered head, `.owned(dsl).transactionResult` and the `transactionResult(` counts, follow the new head.

### Execution tier, real PostgreSQL

**`TransactionProviderExecutionTest`:**

* `aNestedFailure_onPostgres_failsTheEnclosingCommit_andTheProviderRecovers` → `aCaughtNestedSqlFailure_onPostgres_rollsBackToTheSavepoint_andTheEnclosingTransactionCommitsItsOtherWrites`. It checks the nested row is absent, the outer rows are present, and the next statement after the catch succeeds.
* `nestedScope_overAnAbortedTransaction_joinsAndTheStatementItRunsFailsAlone` → `nestedBegin_overAnAbortedTransaction_isRefusedAtTheSavepoint_andTheEnclosingScopeRollsBack`.

**`MutationScopeExecutionTest`**, a recording `DataSource` with the `MutationScopeService` fixtures in `graphitron-sakila-service`:

* `aNestedScopeThatSucceeds_joinsTheFieldsTransaction_takingNoSavepoint` → `aNestedScopeThatSucceeds_isOneSavepoint_andTheFieldCommitsOnce_withNoWarning`.
* `aNestedFailure_caughtByTheService_stillFailsTheField_withTheNamedError` → `aNestedFailure_caughtByTheService_rollsBackOnlyTheNestedWrites_andTheFieldSucceeds`.
* `aNestedSqlFailure_caughtByTheService_failsTheNextStatement_andTheFieldCarriesBothErrors` → `aNestedSqlFailure_caughtByTheService_leavesTheTransactionUsable_andTheFieldSucceeds`.
* `aNestedFailure_notCaught_failsTheFieldWithTheRoutersErrorAndTheNamedOne` → `aNestedFailure_notCaught_failsTheFieldWithTheRoutersErrorOnly_andRollsItBack`.
* `aQueryServiceThatOpensATransaction_nestsWithoutASavepoint_andACaughtNestedFailureFailsItsCommit` → `aQueryServiceThatOpensATransaction_nestsWithASavepoint_andCommitsPastACaughtNestedFailure`.
* `aServiceThatNestsATransaction_isWarnedOncePerMethod_namingTheFieldAndTheMethod`: deleted, the warning is gone. The two `aServiceControlledField_…` tests drop their no-join-warning assertions.
* `aGeneratedWrite_opensAnOwnScopeThatJoinsSilently_andTheFieldCommitsOnce` → `aGeneratedWrite_insideTheFieldTakesNoSavepoint_andTheFieldCommitsOnce`. It covers the same six sites and asserts no `setSavepoint`.
* `aGeneratedWriteWhoseFailureAnErrorChannelClaims_keepsItsPayload_andAddsNoNestedFailureReport`: kept, with the "no nested-failure report" clause now trivially true. It still asserts the claimed payload and the field's rollback.
* `aTransactionNestedInsideTheServicesOwn_joinsIt_andAddsNoMessage` → `aTransactionNestedInsideTheServicesOwn_isASavepoint_andTheOutermostCommitWritesTheMessageOnce`.
* `underRollbackOnly_eachFieldIsOneSavepoint_nestedScopesJoinWithNone_andNothingIsLeft` → `underRollbackOnly_eachFieldIsOneSavepoint_eachNestedScopeAnother_andNothingIsLeft`.
* **New, the consumer's case:** `aServiceControlledBatch_skipsTheItemWhoseNestedTransactionFails_andCommitsTheRest`. A new `MutationScopeService` fixture has the shape in the Goal, on a `transactionControl: SERVICE` field over sakila. It asserts the other items' rows committed, the failing item's row absent, and the payload naming the one failure.

**`SessionIdentityPoolIsolationExecutionTest`:** `mutationFieldWhoseCaughtNestedTransactionFailed_returnsTheConnectionCleared` → `mutationFieldThatFailed_returnsTheConnectionCleared`, over an uncaught service exception. A caught nested failure no longer fails the field, and the test's subject is the cleared connection after a failed field.

The `MutationScopeService` fixtures are renamed or re-documented to match: `nestedScopeFailsAndIsCaught`, `nestedSqlFailureIsCaught`, `queryNestedFailureIsCaught`, and `writeInANestedTransaction` ("which joins"). `nestedScopeForWarning` is deleted.

## Implementation notes

Shipped at `2821be44e` (rebased onto trunk before the verification build; the SHA on trunk may differ). The plan above shipped as written, with four departures, each one a consequence of the plan rather than a redesign:

* **`FailedField.nullField` removed.** The instrumentation's `FailedField` carried a flag that was `false` only on the `NestedScopeFailedException` arm. With that arm gone it was always `true`, so the flag and its constructor parameter go, and every failed field has its value dropped as before.
* **`OwnedScopeSeamGuardTest` exempts `GraphitronTransactionProviderGenerator` beside `OwnedScope`.** `inTransaction`'s `dsl.transactionResult(body)` arm, which runs when no scope is open, is the seam's own implementation, so the guard allows the call to be spelled in those two files.
* **`OwnedBuildSettleSurfaceTest`'s `NestedScopeFailedException` assertion is deleted, not inverted.** A `doesNotContain` would keep the retired name in the tree for the sweep to trip over.
* **`SessionIdentityPoolIsolationExecutionTest`'s case is `mutationFieldWhoseNestedTransactionFailedUncaught_returnsTheConnectionCleared`, over `scopeNestedFailsUncaught`.** The spec named it `mutationFieldThatFailed_returnsTheConnectionCleared` over an uncaught service exception, but `mutationFieldWhoseServiceThrowsAfterWriting_returnsTheConnectionCleared` already covers that. The uncaught nested failure keeps a savepoint on the failure path the test pins.

The retirement grep's remaining hits are expected:

* The `rollbackOnly_…` test names in `GraphitronTransactionProviderGeneratorTest` refer to `CommitPolicy.ROLLBACK_ONLY`, not the retired mark.
* R534's recorded measurement results quote the old message as observed history.
* R1183's body is discarded with it at Done.

## Other solutions we've considered

* **Flatten only inside the transaction graphitron opens for a field, and take savepoints inside one the consumer opens (`SERVICE`, Query `@service`).** This deletes nothing and adds a fork in the provider on who opened the outermost scope, so the same service method would mean different things depending on which field calls it. It would also be built only to be removed, since the join's premises fail inside the field too: the all-or-nothing promise survives without it, and catching an exception is the consumer's explicit decision.
* **Keep the join and fix its reporting (#585, R1183).** This treats symptoms of the rule, and leaves per-item tolerance broken on `SERVICE` fields.
* **Keep the configuration mark to tell graphitron's own scopes from a consumer's.** With nothing left to report, the only question the mark answered was whether to take a savepoint. The provider's own stack answers that question without leaking into a service's context.
* **A warning or a cap on the number of savepoints per transaction.** Not added. The subtransaction cost is the same as on the escape hatch and is the service's choice; the reference page carries the advice.

## Reviewer findings
