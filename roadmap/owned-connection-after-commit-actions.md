---
id: R1252
title: "On owned connections a consumer can run an action after a real commit, never after a rollback"
status: In Progress
bucket: feature
priority: 4
theme: runtime-connection
depends-on: []
created: 2026-12-10
last-updated: 2026-12-21
---

# On owned connections a consumer can run an action after a real commit, never after a rollback

## Goal

On owned connections, code running inside a transaction Graphitron owns registers an action with `Graphitron.afterCommit(ctx, action)`, and Graphitron runs it once that transaction has really committed: after a mutation field commits, after the outermost commit of a transaction a `transactionControl: SERVICE` service opens, and never after a rollback or under the rollback-only dev mode. A consumer that wakes an in-process job runner, invalidates a cache or publishes an in-process event once its writes are visible gets a supported place to do it, which a jOOQ `TransactionListener` cannot be on this path. Origin: [issue 586](https://github.com/sikt-no/graphitron/issues/586), whose other need, the consumer's jOOQ configuration on Graphitron's contexts, is R1250.

Terms used throughout. *Owned connections* is the runtime path where Graphitron leases connections from the consumer's `ConnectionSource`, creates the `DSLContext` over each and owns each mutation field's transaction; the *escape hatch* is the path where the consumer passes its own `DSLContext` and owns its transactions. `transactionControl: SERVICE` on a `@service` means Graphitron opens no transaction for the field and the service opens its own. `CommitPolicy.ROLLBACK_ONLY` is the dev-execution mode, where each field is a savepoint in one operation transaction that is discarded at the end. A *scope* is one entry on the transaction provider's stack: `TopLevel` for a real transaction, `Savepointed` for a savepoint.

The consumer in the issue (FS admissions, "opptak") wakes its job runner from a jOOQ `TransactionListener` once the transaction that queued a job commits (`Jobbvekking`). On owned connections it never fires, and jobs wait for the fallback poll.

## Why a listener cannot do it

* jOOQ fires `TransactionListener` events from `DSLContext.transactionResult`, around the provider's `begin` and `commit`. Graphitron opens a mutation field's transaction through `GraphitronTransactionProvider.open()` and closes it through `end(scope, failed)`, with no `TransactionContext`, so no listener event fires for the field's commit.
* A `transaction(...)` code opens inside a scope is a savepoint (`nest`), and jOOQ fires `commitEnd` when the savepoint is released, before anything has committed. A listener cannot tell that release from a commit.
* Firing listeners for the field's scopes from the provider would need a hand-written `TransactionContext` (jOOQ's `DefaultTransactionContext` is package-private) and would still leave the savepoint ambiguity.

## Whether to build it: the database-native alternative

The reporter's case, waking a runner after commit, already has a database-native answer on PostgreSQL and on Oracle. On PostgreSQL, `pg_notify` issued in the transaction is delivered only at commit and dropped on rollback; on Oracle, `DBMS_ALERT.SIGNAL` likewise takes effect at commit. A runner that listens is woken at exactly the right moment, on owned connections today, under `ROLLBACK_ONLY` included, with no Graphitron change. So "PostgreSQL only" does not settle the question.

What the database route costs: a listening connection per application instance, held outside the pool, and an action that is a signal rather than code. What `afterCommit` costs: a permanent runtime contract on the provider, and service code that calls the generated `Graphitron` facade, which before R1250's `sessionHandle` no service did; the user documentation therefore recommends wrapping it behind one interface of the consumer's own.

Decision (Filip, 2026-12-10): build it, for an in-process action, one that runs code in the application after commit rather than signalling a listener, without waiting for the reporter's answer on whether the database route serves `Jobbvekking`. The database route stays the documented alternative for a consumer whose need is to wake a process that listens. The spec below is the design.

## User documentation (draft)

The first client of the design. It goes into `docs/architecture/reference/runtime-extension-points.adoc`, the owned-path transactions section, where the escape-hatch sentence on `TransactionListener` already sits, and `docs/manual/reference/runtime-api.adoc`.

> **Running code after a commit.** `Graphitron.afterCommit(ctx, action)` runs `action` once the transaction `ctx` is in has committed:
>
> ```java
> jobQueue.enqueue(ctx, job);
> Graphitron.afterCommit(ctx, jobRunner::wake);
> ```
>
> Inside a mutation field's transaction it runs after the field commits; inside a transaction a `transactionControl: SERVICE` service opens, after that transaction commits. Registered inside a nested `transaction(...)`, it waits for the outermost commit, and is dropped if the nested scope rolls back. It is dropped when the transaction rolls back. Under `CommitPolicy.ROLLBACK_ONLY` every action is dropped, wherever it is registered. Otherwise, with no transaction open, the write it follows has already committed, so it runs at once: register it after the write it depends on. Actions run in the order registered, on the thread that committed, before the next field starts, so hand slow work to an executor. An action that throws changes nothing that has committed: it is logged as an ERROR naming the action's class and the class of what it threw, and the remaining actions run. An action runs at most once: if closing the transaction fails after its commit went through, its actions are dropped. In a multi-tenant build each connection's actions run once that connection commits, so when a later connection's commit fails and the field is reported as failed, the actions of the connections that already committed have run. An action that opens a transaction of its own on `ctx` gets what any other transaction on it gets; under a `transactionControl: SERVICE` field with `@outbox` begin messages, that is a continuation message. On a `DSLContext` Graphitron did not create (the escape hatch) `afterCommit` throws `IllegalStateException`; use a `TransactionListener` there.
>
> Call it from one place of your own, an interface your services depend on, so they do not import the generated facade. If what you need after a commit is to wake a process that listens, `pg_notify` on PostgreSQL or `DBMS_ALERT.SIGNAL` on Oracle, issued in the transaction, does it with no callback.

## Plan

* **One scope state.** This item puts the after-commit actions on the `Scope` entry itself (`TopLevel`, `Savepointed`), as fields of the sealed `Scope` class, so the provider keeps one record of what a scope owes. A separate state object was to be shared with R1129, which no longer touches the provider, so it would only add a layer (see the fifth consultation). The state also records the `OutermostStep` that was installed when `begin` opened the scope as outermost, if any. Today `begin` calls the provider's `outermost` slot's `outermostBegun`, and `commit(ctx)` and `rollback(ctx)` call `outermostClosed` on whatever the slot holds once the stack is empty. With the step held by the scope it opened, `outermostClosed` is called on the scope that recorded one. Begun and closed then pair by construction, and no longer through the carrier's invariant that a step is installed only around a field that opens no scope of Graphitron's. Behaviour is unchanged: every scope a service call opens closes before the fetcher's `finally` restores the previous step, so the slot and the scope name the same step at every close today.
* **A separate scope-registered list, not a closing step.** The tree already has a Graphitron-installed callback that runs after the outermost scope closes, `OutermostStep.outermostClosed(committed)`: the `@outbox` begin step `ServiceEmission.serviceCommits` installs around a `transactionControl: SERVICE` call. The actions cannot be that step, nor that step an action, because the two answer different events. Under `ROLLBACK_ONLY` a service-controlled field's outermost scope is a `Savepointed` one inside the operation transaction. The step must see `outermostClosed(true)` when that savepoint is released, or the continuation message is never written and dev stops behaving as production does. An action must never run there, because nothing committed. So "the outermost scope closed successfully" and "the transaction really committed" coincide only under `COMMIT`. Who registers differs too. The step is one slot, installed by Graphitron around a service call, called for every outermost scope that call opens, and never on a savepoint release or a carrier field scope. An action is registered by consumer code on one particular scope at any depth, is handed up through savepoint releases, and must also run on the carrier's field scopes. The actions are therefore a list on the scope state, settled by the same close path as the step.
* **One close path.** `commit(ctx)` (jOOQ's, for a transaction code opens), `rollback(ctx)` and `end(scope, failed)` (the carrier's, for a field's scope) all reach the provider's private `close(scope, failed)`, R1055's factoring. This item makes `close` the single place a scope's state is settled, the pop and the recorded step's `outermostClosed` included. `commit(ctx)` and `rollback(ctx)` keep only jOOQ's `TransactionContext` bookkeeping, which removes the pop ordering and the `scopes.isEmpty() && outermost != null` check that each now repeats. The order:
  * on success of a `TopLevel` scope: the JDBC commit and the autocommit re-assertion, then the pop, then the recorded step's `outermostClosed(true)`, then the after-commit actions in registration order. A throw from the commit leaves the scope open for the rollback that follows, as today;
  * on success of a `Savepointed` scope: the release and the pop, then the recorded step's `outermostClosed(true)` where the scope recorded one (an outermost savepoint under `ROLLBACK_ONLY`), then its actions are appended to the scope below. Under `COMMIT` there always is one, since the bottom of the stack is a `TopLevel`; under `ROLLBACK_ONLY` no scope holds any action (see Registration);
  * on failure of any scope: the pop, then the rollback, then the recorded step's `outermostClosed(false)`, which runs also when the rollback throws, as today; its actions are dropped.

  The pop ordering `commit` and `end` keep today (pop only once the close succeeded on success, pop first on failure) is unchanged. The step closes before the actions run, so Graphitron's own record of the transaction is settled before consumer code runs, and an action that opens a transaction of its own on the context starts from an empty stack.
* **An action's own transaction.** An action that opens a transaction on the context it closed over gets what any outermost transaction on that context gets; actions are not exempt. Inside a `transactionControl: SERVICE` call, the step is still installed and has already seen `outermostClosed(true)`, so the action's transaction carries a continuation message, not a second begin. That is the documented rule: the step covers "every outermost transaction the service opens on the `DSLContext` Graphitron hands it". An action registered in an ordinary mutation field's scope runs after the carrier's `end`, when no step is installed. A transaction it opens there is neither a field's transaction nor one a service-controlled call opens, so it gets no step, and no begin message: graphitron writes a field's begin message in that field's own transaction body, and this transaction is not one (see Open forks).
* **Registration.** `GraphitronTransactionProvider.afterCommit(Runnable)` appends to the innermost scope's actions, or runs the action at once when no scope is open. Under `CommitPolicy.ROLLBACK_ONLY` it drops the action, whatever the stack holds. The decision is made on the policy, which is fixed at construction, not by asking the connection: under `ROLLBACK_ONLY` an empty stack does not mean the write committed, because after the first field's savepoint closes the operation transaction stays open with autocommit off until `PinnedConnection.release` discards it. The consumer entry point is `Graphitron.afterCommit(DSLContext ctx, Runnable action)` on the facade (`GraphitronFacadeGenerator`, beside `requestRejection`), which resolves `GraphitronTransactionProvider.of(ctx)` and delegates, throwing `IllegalStateException` naming the escape hatch where that is `null`. Emitted in every owned build, Java 17.
* **A throwing action.** Contained by the one containment every call into consumer code goes through, so the line cannot drift from the hooks': `ErrorRouter.contained`'s subject form, `contained(hookClass, hook, call, subject)`, which the implementing change makes package-private as its field form already is. The connection carrier hands it to the provider as a fourth constructor argument, a `Consumer<Runnable>` that runs one action contained (`OwnedConnections.runAfterCommit`), the way it already hands in `autocommitWrite`; the provider does not name `ErrorRouter`, so its bodies keep depending only on the JDK and jOOQ and it stays a unit its tests compile alone (see the fifth consultation). The call runs the action and answers a non-null value, so only a throw is logged, as one ERROR line naming the action's class, the thrown class and the subject "after commit"; only a `VirtualMachineError` propagates. The remaining actions run, and the field's result, already committed, stands.
* **A failure after the commit.** `settle` commits and then re-asserts autocommit; where the re-assertion throws, the scope stays open as today and the rollback that follows drops its actions although the transaction committed. Actions are therefore at most once, and the user documentation says so; running them from the failure arm would need the close to tell a committed scope from an uncommitted one, which no other caller needs.
* **Multi-connection fields.** Each connection has its own provider, so each connection's actions run after that connection commits, in the order the carrier commits them. A field the carrier reports as failed because a later connection's commit failed has already run the earlier connections' actions, over writes that stay committed. The user documentation says so.
* **No request needed.** An action is a closure, so this item does not need the request's `GraphQLContext` in the carrier.
* **The runtime-hook rule is not this item's to restate.** `runtime-api.adoc` § Consumer hooks on `GraphitronRuntime` says "a hook that throws never fails the request: the default stands", which holds for all four hooks in that table, `VouchedValueLimit` included: it fails closed on its answer, but on a throw `vouchedValueCap` falls back to `DEFAULT_VOUCHED_VALUE_LIMIT`. An after-commit action is not a hook on `GraphitronRuntime` (no wither, a per-call registration through the facade), and a throwing one already fails nothing, so this item leaves the passage as it is and states the action's throw behaviour where `afterCommit` is documented.
* **Passages this changes.** The provider's javadoc ("knows nothing about hooks, handles, or payloads") says it runs the actions registered on its scopes. Its section "A step as each outermost transaction opens and closes" says the step is recorded on the outermost scope `begin` opens, and that `outermostClosed` runs from the one close, before the scope's actions. The `ErrorRouter` class javadoc, which names the calls that go through the one containment, names the after-commit action among them. `runtime-extension-points.adoc`'s owned-path transactions section changes in three places. It gains the owned counterpart of its escape-hatch `TransactionListener` sentence. Its `ROLLBACK_ONLY` paragraph states that every after-commit action is dropped. Its multi-tenant paragraph states that each connection's actions run once that connection commits, so a field reported as failed after an earlier connection committed has run that connection's actions.

## Tests

Unit tier, `GraphitronTransactionProviderGeneratorTest` over the emitted provider, each case both through jOOQ's `transactionResult` and through `open`/`end`:

* An action registered in a top-level scope runs after the commit, not before, and after the pop; it is dropped on rollback.
* One registered in a savepoint runs after the outermost commit; it is dropped when the savepoint rolls back and the outer scope commits.
* Under `COMMIT`, with no scope open, it runs at once.
* Under `ROLLBACK_ONLY` it never runs: not when registered inside a field's scope or a nested `transaction(...)`, and not when registered with the stack empty after an earlier field's `end`, while the operation transaction is still open.
* A throwing action is logged once through the containment, naming its class, and the next one runs.
* A commit whose autocommit re-assertion throws drops the scope's actions.
* With an `OutermostStep` installed, a top-level scope opened through `transactionResult` runs, in order: `outermostBegun`, the commit, `outermostClosed(true)`, then the action. Under `ROLLBACK_ONLY` the same scope, an outermost savepoint there, sees `outermostClosed(true)` on its release and runs no action.
* An action that opens a transaction on the context while a step is installed gets the step's continuation, not a second begin: the step saw `outermostClosed(true)` before the action ran.
* The step is closed on the scope that recorded it. A step installed after an outermost scope opened, or replaced while it is open, is not the one that scope's close calls.

Execution tier, in `graphitron-sakila-example` beside `MutationScopeExecutionTest` and `TransactionProviderExecutionTest`:

* An action registered by a mutation `@service` reads, on a separate connection, the row the field wrote: it ran after the commit. A field that rolls back runs none.
* A `transactionControl: SERVICE` service that commits twice runs each transaction's actions after that commit.
* In the `@outbox` begin fixture (`OutboxBeginExecutionTest`'s schema), an action registered by a service that owns its transactions opens a transaction of its own, and that transaction carries a continuation message joined to the field's execution id.
* Under `ROLLBACK_ONLY` no action runs, including one a `transactionControl: SERVICE` service registers after its `transaction(...)` returns.
* Under `COMMIT`, in the multi-tenant fixture, an action on a tenant's context runs after that tenant's connection commits.
* `Graphitron.afterCommit` on an escape-hatch `DSLContext` throws.

Compilation tier: the sakila example compiles the facade method at `<release>17</release>`.

## Open forks

* **Build it at all.** Decided: build it, for an in-process action (see "Whether to build it").
* **Under `ROLLBACK_ONLY`.** Settled by the registration rule: every action is dropped, decided on the policy.
* **No scope open, under `COMMIT`.** Recommended: run at once, since under `COMMIT` an empty stack means autocommit, so the write has committed. The alternative, refusing, would make the same service code fail on a Query field and work on a Mutation field.
* **An action's transaction after an ordinary mutation field's `end`.** Settled: no step and no begin message. It is neither the transaction a field opens nor one a service-controlled call opens, the two kinds of transaction a begin or continuation message is written in. Keeping the ended field's scope alive for its actions, so their transactions are attributed to the field, would need a field identity that outlives the field's own transaction, and nothing asks for it.

## Architect consultation

`principles-architect` was consulted on R1250's earlier draft, which carried this design; the points bearing on this item and what was done with each:

3. **After-commit and R1129 both add per-scope state, rewrite `commit`/`end`/`close` and the savepoint versus top-level dispatch; with no edge the second reworks the first.** Adopted. This item depends on R1129, shares one per-scope state object with it, settles everything in one close path, and states why the actions are a scope-registered list rather than a third step timing. Its request-context remark does not apply: actions are closures and need no request.
4. **The case against database-native after-commit is thin; `afterCommit` is a permanent contract and makes services call the generated facade.** Adapted. The weighing is stated, with Oracle's `DBMS_ALERT` beside `pg_notify` so dialect no longer decides it; the recommendation to hold the item until the reporter says whether the database route serves was overtaken by the decision recorded under "Whether to build it", and the documentation recommends wrapping `afterCommit` behind the consumer's own interface.
5. **Restate the throwing-hook rule once by what the hook decides, coordinated with R1129.** Moved to R1129 on the round 2 revision: see the third consultation below.

Kept as the architect found them clean: dropping actions under `ROLLBACK_ONLY`, and the test tiers.

Consulted again on the round 1 revision, on the registration rule under `ROLLBACK_ONLY` (drop on the policy, or ask `getAutoCommit()` when the stack is empty):

1. **Decide on the policy.** `CommitPolicy` is fixed provider configuration, and the provider's `getAutoCommit()` reads interrogate only state Graphitron asserted; reading the connection to rediscover the policy would make the consumer-facing rule carry an exception. Adopted: registration drops on the policy, and every successful `Savepointed` close has a scope below it, stated as an invariant rather than kept as a defensive arm.
2. **"Where nothing commits" claims too much.** Under `ROLLBACK_ONLY` a service-controlled field's first acquisition already starts the discarded transaction, so the only committed write whose action is dropped is one in a Query operation. Adopted: the user documentation states the drop without that reason.
3. **The passages the change touches.** Adopted: the user documentation, the close-path bullet, the open forks, both test tiers, and the `ROLLBACK_ONLY` paragraph in `runtime-extension-points.adoc`.

Consulted a third time on the round 2 revision, on whether this item keeps a corrected restatement of the runtime-hook rule or drops it:

1. **Drop it here; the item that introduces the exception restates the rule, and that restatement has to arrive.** R1129's `withMutationHook` puts `MutationHook` in the § Consumer hooks table and makes "the default stands" false, and a rule's page changes in the same commit as its code (`docs/manual/reference/index.adoc`). Adopted: this item drops the restatement, and R1129's "Passages this changes" now names the `runtime-api.adoc` passage, its table row and the `ErrorRouter` class javadoc.
2. **What the restatement must not claim.** That any hook fails closed on a throw except `MutationHook`; that a throwing `MutationHook` fails the request (it fails its field); that it is logged as the contained one-line ERROR (it goes through `surfaceClientErrorOrRedact`). Carried to R1129's bullet as written.
3. **Route the after-commit catch through the one containment, or say why the provider cannot reach it.** Adopted: the provider reaches `ErrorRouter`'s subject form of `contained` in the same package (see "A throwing action").

Consulted a fourth time on the round 3 revision, on placing R1256's `OutermostStep` in the close path:

1. **Record the step on the scope at `begin` rather than calling the provider's slot at close.** Moving `outermostClosed` into `close` as "when the stack is left empty" would make `end` able to call a step it never began, kept safe only by the carrier invariant. Held by the scope that recorded it, begun and closed pair by construction. Adopted (see "One scope state"). The architect noted that R1129 also rewrites `close` and lands first, so whichever item is revised first makes the move. This item states the move, so R1129's revision finds it here.
2. **Argue the separate list from the `ROLLBACK_ONLY` divergence.** A successful outermost close and a real commit coincide only under `COMMIT`, so neither mechanism can be expressed as the other. Adopted as the lead argument of the separate-list bullet. The follow-on, that `outermostClosed(true)` also runs on the `Savepointed` arm, is stated there and tested.
3. **"No exemption" holds for service-controlled fields; the ordinary-field case was unstated.** Adopted, with a new bullet "An action's own transaction" and a new open fork. The recommendation (no step, no hook) follows R1129's goal, which names the two kinds of transaction the hook covers. The architect asked for this to be decided by Alf or Filip. It is left as a recommended fork that R1129's revision may overturn.
4. **R1252 cannot be stated cleanly against R1129 as it stands.** R1129's plan, written before R1256, still names a `preCommit` slot and a `BEFORE_COMMIT` timing for the outbox step. Adapted: this item orders only against the tree (`OutermostStep`) and R1129's `FIRST_WRITE_OR_COMMIT` fallback, which runs before the commit whatever R1129's revision does with the outbox step. R1129's own text is left to R1129's author.
5. **The multi-tenant sentence belongs in the multi-tenant paragraph as well as the `afterCommit` text.** Adopted in "Passages this changes".

Consulted a fifth time when the item was taken up (2026-12-21), on three implementation choices:

1. **The scope's state as fields on `Scope`.** Clean: the holder object existed only to be shared with R1129. Adopted, and "One scope state" amended. The step is recorded on the scope before `outermostBegun` runs, so a throw there still reaches `outermostClosed(false)` through jOOQ's rollback.
2. **Calling `ErrorRouter.contained` from the provider.** Steered away from: it would falsify the generator's "bodies depend only on the JDK and jOOQ", add an edge out of a frozen scaffold unit that `IncrementalCompileHarnessTest` pins, and force an `ErrorRouter` stub into the seven tests that compile the provider alone. The carrier already hands the provider `autocommitWrite`; handing it the containment the same way keeps one containment and the plan's reason. Adopted, and "A throwing action" amended.
3. **Clearing jOOQ's context entry in `commit(ctx)` once the scope is popped.** The `finally` testing that the scope is no longer innermost is the right factoring: it also covers `outermostClosed(true)` throwing after the pop, which a "commit threw" flag would get wrong. Adopted.

R1129 was revised on 2026-12-15 from a consumer hook in the transaction provider to a declarative begin message written by a field's transaction body, and no longer touches the provider. The records above that order this item against R1129's hook, its first-write steps or its per-scope state describe the item as it then stood. The plan no longer depends on R1129: it gathers the scope's state and records the `OutermostStep` on the scope itself, and the open fork on an action's transaction after an ordinary field's `end` is settled as recommended.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvtwBozQsKt7pZgSdZ7, 2026-12-10)

The goal is clear: on owned connections, service code gets one call that runs an in-process action once the transaction it is in has really committed, and never after a rollback or under the dev mode. The code the spec names exists as named, and the design extends the provider's scope stack and its `close(scope, failed)` path rather than standing a parallel mechanism beside them. Two findings hold it at Spec.

1. **Question 1: whether to build it is still open, and the spec's own answer rules out Ready.** "Whether to build it" recommends keeping the item at Backlog until the reporter says whether `pg_notify` / `DBMS_ALERT.SIGNAL` serves `Jobbvekking`, and the first open fork, "Build it at all", has the same recommendation. Accepting that recommendation is incompatible with Ready, and setting it aside would be a reviewer deciding the fork. What would satisfy: record the decision, either the reporter's answer or Alf's or Filip's ruling to build for an in-process action anyway, and close the fork so the Goal states an outcome someone has decided to deliver. If the answer is still pending, move the item back to Backlog, where the spec itself says it belongs.

2. **Question 2: under `ROLLBACK_ONLY`, the registration rule runs actions over writes that will be discarded.** Registration runs an action at once "when no scope is open", on the premise that with no scope open the write has already committed. That premise holds under `COMMIT`, where `settle` turns autocommit back on. It does not hold under `ROLLBACK_ONLY`. There `open()` turns autocommit off once and every field scope is a `Savepointed` one, so after the first field's `end` the stack is empty while the operation transaction stays open until `PinnedConnection.release` discards it. A `transactionControl: SERVICE` service that registers after its `transaction(...)` returns, or service code in any later field, would therefore run its action at once over uncommitted work. That contradicts the user documentation ("dropped ... under `CommitPolicy.ROLLBACK_ONLY`") and the third unit-test bullet. The Savepointed-with-nothing-below arm of the close path covers only actions registered inside a scope. What would satisfy: state the registration rule under `ROLLBACK_ONLY` (for example, drop whenever the policy is `ROLLBACK_ONLY`, whatever the stack holds), and add a test for it: under `ROLLBACK_ONLY`, an action registered with no scope open after an earlier field has written does not run.

Non-blocking:

* The close-path bullet lists the failure arm as "the rollback and the pop", and the next sentence keeps today's pop-first order on failure. The second sentence is the one meant; the list reads the other way.
* R1129's plan marks a scope `wrote` but does not mention a shared per-scope state object, so "R1129 introduces it" is this item's expectation rather than R1129's text. The `depends-on:` edge orders the work, so whichever plan is revised next can make the two agree.

### Author response to round 1 (2026-12-10)

1. Settled by decision: Filip rules to build it for an in-process action without waiting for the reporter. "Whether to build it" records the decision and the "Build it at all" fork is closed.
2. Registration drops every action under `ROLLBACK_ONLY`, decided on the policy rather than the stack. The user documentation, the close path (whose `Savepointed` arm now always has a scope below), the open forks and both test tiers follow, and the unit tier gains the empty-stack case after an earlier field's `end`. The architect's second consultation is recorded above.

Non-blocking: the failure arm now reads pop then rollback, and the state-object bullet states what R1129's plan does and does not say.

### Round 2: Spec → Ready, revisions requested (session_01FY5Uvtege1rB9VFUjJ6kpR, 2026-12-10)

Both round 1 findings are settled: the build decision is recorded and the "Build it at all" fork is closed, and registration under `ROLLBACK_ONLY` drops on the policy, with the empty-stack-after-`end` case in the unit tier. The goal reads cleanly on its own: on owned connections, service code gets `Graphitron.afterCommit(ctx, action)`, which runs an in-process action once the transaction it is in has really committed, defers it through nested savepoints to the outermost commit, and drops it on rollback and under the dev mode. The provider claims hold against the tree (`open()`, `end(scope, failed)`, `nest`, the private `close(scope, failed)` all three closes reach, `TopLevel` / `Savepointed`, `settle` re-asserting autocommit, the `ROLLBACK_ONLY` branch of `open()` that leaves the operation transaction open across fields, `of(dsl)` answering `null` off the owned path), and the design extends that close path and scope stack rather than standing a parallel mechanism beside them. One finding holds it at Spec.

1. **Question 1: the restated hook rule misstates what a throwing `VouchedValueLimit` does.** The "hook rule" bullet rests on "`VouchedValueLimit` already fails closed" and prescribes manual text in which a hook the request relies on "fails closed (`VouchedValueLimit` admits nothing ...)". `VouchedValueLimit` fails closed on its *answer* (below 1 admits no value), not on a throw. A throwing limit fails open like the other three: the emitted `vouchedValueCap` (`ConnectionRuntimeClassGenerator`) runs it through `ErrorRouter.contained` and returns `GraphitronRuntime.DEFAULT_VOUCHED_VALUE_LIMIT` when that answers `null`, and the interface's javadoc and `runtime-api.adoc` both say "if the limit throws, the default stands". As written, the implementer either puts a false sentence into the user manual or changes how a throwing vouched-value limit behaves, which this item does not set out to do. What would satisfy: restate the passage against the code as it is (all four emitted hooks fail open on a throw; R1129's `MutationHook` failing its field is the one fail-closed case, and an after-commit action fails nothing), or, if `VouchedValueLimit` should fail closed on a throw, say so as a decision with its own scope. Either way, check whether the argument that a third named exception is the wrong shape still stands with one fail-closed example instead of two.

Non-blocking:

* Architect consultation point 4 still reads "the recommendation is to hold the item until the reporter says"; the decision recorded under "Whether to build it" superseded that, and the record should say what was done with it now.
* A failure after the JDBC commit (the autocommit re-assertion in `settle`) leaves the scope open, so the follow-up rollback drops actions over a transaction that did commit. That keeps "never after a rollback" but not "runs once committed"; one sentence in the user documentation saying an action can be lost when the close fails after the commit would make the contract exact.
* The third execution-tier bullet joins a `ROLLBACK_ONLY` case and a multi-tenant case that can only run under `COMMIT`; stating the policy of the second case keeps an implementer from writing it under the wrong one.

### Author response to round 2 (2026-12-11)

1. The restatement is dropped. All four hooks on `GraphitronRuntime` fail open on a throw, `VouchedValueLimit` included, and an after-commit action is not one of them and fails nothing, so the passage stays true through this item. It stops being true when R1129's `MutationHook` joins the table, so R1129 owns it: its "Passages this changes" now names the passage, with what it must not claim. With the restatement gone, the "third named exception" argument goes with it. The architect's third consultation is recorded above, and its containment point is adopted: a throwing action is logged through `ErrorRouter.contained`.

Non-blocking: architect point 4 records that the decision overtook the hold; the user documentation and plan state that an action is at most once, dropped when the close fails after the commit, with a unit test; the multi-tenant execution case is its own bullet, under `COMMIT`.

### Round 3: Spec → Ready, revisions requested (session_01FY5Uvv6AM2uMexoreWGkfu, 2026-12-11)

The round 2 finding is settled. The restatement is gone, and R1129's "Passages this changes" now carries the passage with what it must not claim. The goal still reads cleanly on its own: on owned connections, service code calls `Graphitron.afterCommit(ctx, action)` to run an in-process action once its transaction has really committed. The action waits through nested savepoints for the outermost commit, is dropped on rollback and under `ROLLBACK_ONLY`, runs at once only when no scope is open under `COMMIT`, and runs at most once. The claims the spec makes about the tree hold:

* the provider members: `open()`, `nest`, `end(scope, failed)`, the private `close(scope, failed)` that all three closes reach, `settle`, `of(dsl)`, `TopLevel` and `Savepointed`;
* `PinnedConnection`;
* `GraphitronFacadeGenerator`'s `requestRejection`;
* `ErrorRouter`'s two `contained` forms, the subject form private and the field form package-private;
* both execution tests;
* the runtime-extension-points and runtime-api passages, and `DEFAULT_VOUCHED_VALUE_LIMIT`.

One finding holds it at Spec.

1. **Question 2: the close path is specified against the provider as it was before R1256, which reshaped it after round 2.** `7979ad78` (R1256, now In Review) removed the provider's pre-commit step (`PreCommit`, `beforeOutermostCommit`, `transactionWrote`). In its place it put `OutermostStep`, installed around a service call by `ServiceEmission.serviceCommits`.
   * `outermostBegun` runs in `begin`.
   * `outermostClosed(committed)` runs from `commit(ctx)` and `rollback(ctx)` after the pop, outside `close`, so after the transaction is over.

   The plan does not engage with this in three places:

   * "A separate scope-registered list, not a third step timing" argues that Graphitron's steps "run inside the transaction" and that the action is what runs after. The tree now has a Graphitron-installed step that runs after the outermost scope closes. The distinction the item rests on (per-scope registration by consumer code, handed up through savepoint releases) may still justify a separate list, but the argument has to be made against the step that exists.
   * "One close path" makes `close` the single place a scope's state is settled, with the actions after the pop. It does not say whether `outermostClosed` moves into that path, or whether actions run before or after it. The order matters: the spec lets an action open a transaction of its own on the context. That transaction, run during the service call, gets the installed step's begin message. If it runs before the outer `outermostClosed(true)`, its own close resets the step's `written` flag first. The outer close then fails to record the commit, and the service's next transaction writes a second begin message instead of a continuation. The spec has to state the order, and whether an action's own transaction should get the field's `@outbox` begin message at all.
   * The `TopLevel` success arm and the last unit-test bullet ("hook, `BEFORE_COMMIT` step, commit, action") use R1129's `BEFORE_COMMIT` timing. Its only use was the `@outbox` pre-commit step R1256 removed. R1129's plan still describes "its single `preCommit` slot" and that timing "as today", so the vocabulary this plan orders against is stale on both items.

   An implementer would have to redesign the close path's ordering while building it. What would satisfy:
   * restate the separate-list argument against `OutermostStep`;
   * place `outermostClosed` and the actions in one stated order inside the one close path, or say why the step stays outside it;
   * say whether a transaction an action opens runs the installed step;
   * restate the `TopLevel` arm and the ordering test without `BEFORE_COMMIT`, or name the timing R1129's revision will settle on. R1129 is still Spec, and the `depends-on:` edge allows the two to be revised together.

Non-blocking:

* In a multi-tenant field, an earlier connection's actions run once that connection commits, before a later connection's commit. If the later commit fails, the field is reported as failed with the earlier writes kept, and the earlier actions have already run. That is correct under "after a real commit" but contradicts the user documentation's "runs after the field commits". One sentence there, beside the multi-tenant execution case, would make the contract exact.

### Author response to round 3 (2026-12-11)

1. The plan now orders against `OutermostStep` as it is in the tree.
   * "A separate scope-registered list, not a closing step" argues against that step. The lead argument is that under `ROLLBACK_ONLY` the step must close successfully on a savepoint release where no action may run.
   * "One close path" moves the pop and `outermostClosed` into `close`. The step is recorded on the scope `begin` opens. The success order is the hook's fallback, the commit, the pop, `outermostClosed(true)`, then the actions, with `outermostClosed(true)` also on an outermost savepoint's release.
   * "An action's own transaction" says that a transaction an action opens inside a service-controlled call carries a continuation message. One opened after an ordinary field's `end` gets neither step nor hook, and that is a recommended open fork.
   * `BEFORE_COMMIT` is gone from the plan and the tests. The unit tier gains the ordering case, the `ROLLBACK_ONLY` savepoint case, the continuation case and the step-on-the-scope case. The execution tier gains the continuation case in the `@outbox` begin fixture.
   * The fourth architect consultation is recorded above.

Non-blocking: the multi-tenant consequence is stated in the plan, the user documentation and the runtime-extension-points multi-tenant paragraph.
