---
id: R1159
title: "Discarding a connection leaks its pool slot, and on IronJacamar the caller's identity"
status: In Review
bucket: bug
priority: 2
theme: runtime-connection
depends-on: []
created: 2026-11-05
last-updated: 2026-12-22
---

# Discarding a connection leaks its pool slot, and on IronJacamar the caller's identity

## Goal

When Graphitron gives up on a pooled connection because it cannot prove the caller's identity was cleared from it, no later borrower finds that identity, and the pool gets its slot back, so the next request gets a live connection. Today neither holds on every pool:

* **Identity.** On IronJacamar, the pool in WildFly and JBoss EAP, another thread may still be running a statement on the connection. If that statement outlasts a lock limit, 60 seconds by default, the connection goes back to the pool alive, and the next borrower finds the previous caller's identity on it.
* **The slot.** HikariCP, commons-dbcp2 and IronJacamar are never told that a session was ended, and the slot stays in use until the application restarts. On HikariCP's default pool of ten, ten callers whose identity is rejected leave every later caller, entitled or not, timing out.

The application chooses the pool and hands Graphitron a `DataSource`; Graphitron borrows from it and cannot see which pool it is. Nothing changes for a consumer on Quarkus with PostgreSQL, whose pool recovers today. Consumers who write their own connection source, or use the escape hatch, get the same safe discard as a method they can call.

## Background

A *pool wrapper* is the `Connection` object a pool lends out, standing in for the *physical connection*, the socket to the database. A *slot* is one of the pool's limited number of places, in use from borrow until the pool learns that the borrower is done.

* `close()` on a wrapper tells the pool the borrower is done. The physical connection normally stays open and goes to the next borrower, with whatever session state is on it.
* `abort(executor)` ends the physical connection at once. pgjdbc closes the socket without a word to the server, and the database then ends the session, rolls back its transaction and drops its session state. JDBC says nothing about what a pool does with the wrapper, and pools differ.

A *lease* is a borrowed connection with the release that gives it back; a *mount* sets the caller's identity on it, and an *unmount* clears it.

## What happens today

Two emitted private helpers named `evict`, one in `PinnedConnection` and one in `ConnectionSources` (both written by `ConnectionRuntimeClassGenerator`), call `abort` and reach for `close` only if `abort` throws. Their comments call `abort` "the JDBC evict primitive: pool wrappers discard the physical connection". They are called from four places:

* `ConnectionSources.acquireMounted`: the mount, or what runs before it, failed.
* `ConnectionSources.unmountAndReturn`: the unmount or the PostgreSQL reset failed.
* `PinnedConnection.release`: the transaction an operation left open could not be rolled back.
* `PinnedConnection.abort`: another thread may still be running on the connection, a fan-out worker past its deadline or a connection that arrived after the operation ended.

Measured on 2026-12-22 with the generated `graphitron-sakila-example` classes over PostgreSQL: a pool of one, one failure, then three ordinary requests.

| Pool | Rejected mount | Throwing unmount | `PinnedConnection.abort()` | Server ended the session | Control: idle session ended by the server, Graphitron not involved |
|---|---|---|---|---|---|
| HikariCP 7.1.0 | slot lost for good | slot lost for good | recovers | recovers | first request fails, then recovers |
| commons-dbcp2 2.14.0 | slot lost for good | slot lost for good | recovers | recovers | recovers |
| IronJacamar 3.0.23, validating on borrow | slot lost for good | slot lost for good | slot lost for good | the operation itself fails | recovers |
| IronJacamar 3.0.23, with its PostgreSQL exception sorter, or with neither | slot lost for good | slot lost for good | slot lost for good | the operation itself fails | first request fails, then slot lost for good |
| IronJacamar 3.0.23, while another thread's statement outlasts the lock limit | does not arise | does not arise | **the live session goes to the next borrower, identity still set** | does not arise | does not arise |
| Agroal 3.2.1, with the `PostgreSQLExceptionSorter` Quarkus 3.39.4 installs | recovers | recovers | recovers | recovers | first request fails, then recovers |
| Agroal 3.2.1, validating on borrow | recovers | recovers | recovers | recovers | recovers |
| Agroal 3.2.1, neither | every later request fails | every later request fails | every later request fails | every later request fails | every later request fails |

IronJacamar was built in code with its non-transactional connection manager, not run inside WildFly, and never with a JTA transaction. Outside the one row in bold the database session was gone in every case, so the cost there is availability.

* **IronJacamar hands identity on when `abort` is refused.** Its `abort` takes a lock that a running statement holds, waits for it up to the `use-try-lock` limit (60 seconds unless set), and then throws. `evict` falls back to `close`, which returns the live session to the pool with the caller's `app.user_id` still set. It happened on every run, by two routes. One is `PinnedConnection.abort()` while a timed-out fan-out worker's statement runs, at limits of 2, 3 and 5 seconds. The other is `PinnedConnection.release()` while one of the consumer's own threads runs a statement on the connection, as an asynchronous fetcher can after a cancelled request, at a limit of 2; it needs no tenants. A Graphitron request mounts its own identity on what it borrows; a health check, the consumer's own code or the escape hatch does not.
* **HikariCP** passes `abort` to the driver and does nothing else. A default pool of ten was empty after exactly ten rejected callers.
* **HikariCP recovers in the third and fourth columns only by accident**: it notices a later statement failing with an `08` SQL state on the dead connection. Its wrapper answers `isClosed()` with false after an abort, so `unmountAndReturn` does not stop at its closed check and calls the consumer's unmount on the dead connection. The manual promises the opposite, that a release finds the connection closed.
* **DBCP2 recovers there** because its `isClosed()` hands a dead connection back to the pool as a side effect.
* **IronJacamar** passes `abort` to the driver, as HikariCP does, and has no accident to recover by. Its `isClosed()` stays false as well, so when the server has ended the session the consumer's unmount runs on the dead connection and throws, and the operation fails; the manual says its response stands. Its exception sorter for PostgreSQL knows only SQL state `08006`, and a connection closed from the client's side reports `08003`, so only validation on borrow finds it dead.
* **IronJacamar's `abort` can also wait or throw without harm.** Where the statement ended within the lock limit, it returned when the statement did. After taking the lock it brings the driver's autocommit in line, and on a connection already dead with such a change pending it threw an `08` SQL state.
* **Agroal** takes the wrapper back on `abort` and destroys the connection only if its *exception sorter*, the pool's classifier of fatal SQL errors, says so, or if validation finds it dead. With neither, the control shows it keeps any dead connection forever, whoever killed it. That is pool configuration and no JDBC call mends it. `SessionIdentityPoolIsolationExecutionTest` builds its pools this way, which is how this item was first seen.

With both `evict` bodies in the generated classes replaced by the `discard` below, all four failures recovered on HikariCP, commons-dbcp2, Agroal with the sorter, and IronJacamar validating on borrow. IronJacamar without validation gave the slot back but went on lending the dead connection, as Agroal does with neither. With a worker in the middle of a statement, abort-then-close returned within about 20 ms on HikariCP, commons-dbcp2 and Agroal, and the next request succeeded.

With the `discard`, `abort` and `unmountAndReturn` below and a statement outlasting IronJacamar's lock limit, no borrower found the identity. `abort()` returned after one limit, and the slot came back when the statement ended, also with a transaction left open and also when the statement ended within 0.1 seconds after the refusal. `release()` returned after up to five limits; it recovered the slot where the statement ended within them, and lost it otherwise.

## Implementation

* **One public emitted helper, `ConnectionSources.discard(Connection)`**, replaces both `evict` copies at all four call sites. It aborts on the calling thread, then closes the wrapper. What `close` throws is ignored, since HikariCP reports the dead connection there.
* **If `abort` throws, `discard` closes only when the connection is known to be dead**, which an SQL state of class `08` in the failure's cause chain says. Anything else may leave the session alive with the caller's identity on it, and `close` could lend it to the next borrower, which is what today's fallback does on IronJacamar. `discard` then logs a warning and leaves the connection open, with its slot in use. The `08` arm is not decoration: without it, a dead connection on IronJacamar cost a slot.
* **Once `discard` has closed the wrapper** it answers `isClosed()` with true on every pool, so `unmountAndReturn` returns at its closed check, and the `close` in `ConnectionSources.of`'s release does nothing the second time.
* **`PinnedConnection.abort` leaves a refused connection to the thread running on it.** A connection still open after `discard` is one another thread is using, so `abort` does not release the lease and does not count as done. The worker's own `abort` finishes the job: `finishWorker` already calls it when a timed-out worker returns, and today it does nothing, because the first attempt has set `released`. That is one lock wait per timed-out tenant, the slot comes back whenever the statement ends, and the consumer's unmount never runs on a connection a worker is using.
* **One monitor replaces the compare-and-set that `abort` and `release` share**, held across the attempt. A worker that returns during a refused attempt would otherwise find the flag set, and nobody would try again.
* **`PinnedConnection.release` keeps its order**: discard, then the lease's own release, since no later call would make up for a refusal there. `unmountAndReturn` asks for autocommit before it runs the unmount, inside the same `try`, and discards a connection that has it off: `release` could not settle that one, and a clear inside its open transaction could be rolled back on return. The check after the unmount stays as it is. `of` mounts nothing, so its `close` is safe.
* **`PlanCompileGraph` declares the edge** from `PinnedConnection` to `ConnectionSources` that the call adds.
* **`GraphitronRuntime.abortExecutor` goes**, with the parameter threaded through `PinnedConnection.acquire`. It is only ever `Runnable::run`, and an executor that deferred the abort would let `close` return a live connection.
* **Emitted comments and javadoc** that say a straggler's connection is "never closed or returned" (`releaseAll` and its `stragglers` loop) say instead that it is aborted before the pool is told.

Three limits stay, and the documentation below states the first two:

* On IronJacamar nothing cuts another thread's statement short. A fan-out waits one lock limit for each timed-out tenant in turn, since `releaseAll` aborts its `stragglers` one after another. A cancelled request with one of the consumer's own threads still running on its connection waits up to five, where today it waits three. Statements bounded below the limit avoid both: with `statement_timeout` at 2 seconds under a limit of 4, `abort()` returned when the statement was cancelled and the slot came back.
* A connection keeps its slot, and its lease is not released, where `abort` is refused and nobody returns to try again: a fan-out worker whose statement never ends, or a connection pinned as the operation closed that another caller of the same key is already running on.
* Agroal takes a connection back even when `abort` throws, by its source, so there `discard` cannot withhold one.

Aborting the driver's own connection, reached through `unwrap`, took 2 ms on IronJacamar, but needs the driver's type. Whether that is worth doing is a question for an item of its own, once a consumer runs into the wait.

Only PostgreSQL was measured. Of the sorters Quarkus installs for other databases, Oracle's lists the driver's closed-connection error (17008) and MySQL's takes every `08` state, but SQL Server's knows only `08S01`, the kind of gap IronJacamar's has.

No check is added on borrow. A connection that died while idle is the pool's to notice, and a re-borrow loop in `acquireMounted` would do the pool's job a second time.

## User documentation (first-client check)

`mojo-configuration.adoc` § What a lease must be, a new requirement beside the pgbouncer one:

> Your pool must notice a dead connection. Graphitron ends a connection's database session when it cannot prove your identity was cleared from it, and a database restart does the same to every connection you have. HikariCP and commons-dbcp2 notice by default, and so does Quarkus's datasource on PostgreSQL; on another database, set `quarkus.datasource.jdbc.validate-on-borrow` unless you know its exception sorter recognises a closed connection. A pool you build with Agroal directly needs an `exceptionSorter` for your database, or `validateOnBorrow` with a `connectionValidator`. A WildFly or JBoss EAP datasource needs `validate-on-match` with a `valid-connection-checker`; its PostgreSQL exception sorter is not enough. Without these the pool lends the dead connection out again.
>
> On WildFly and JBoss EAP, Graphitron cannot end a connection while another thread is running a statement on it. It waits up to the datasource's `use-try-lock` limit, 60 seconds unless you set it. A tenant fan-out past its deadline waits that long for each tenant still running, one after another, before the response; a connection whose statement runs on is ended, and its lease released, when the statement ends. A request you cancel while one of your own threads is running a statement on its connection waits up to five limits, and if the statement is still running then, the pool loses the slot. Keep statements shorter than the limit, with `statement_timeout` on PostgreSQL, and you meet neither.

The same section, for a source with a mount of its own:

> If your mount or your clear fails, call `ConnectionSources.discard(connection)` instead of `close()`. It ends the database session, so nobody inherits the identity, and gives the slot back to the pool. `abort()` alone is not enough: HikariCP, commons-dbcp2 and IronJacamar keep the slot in use for good.

`runtime-extension-points.adoc` § On the escape-hatch path teaches the leak today. Its `catch` becomes the following, its "Evict when the clear fails" bullet says why, and `EscapeHatchSessionIdentityExecutionTest.executeAs`, which is that example as code, changes with it:

```java
} catch (Exception clearFailed) {
    ConnectionSources.discard(conn); // identity not proven cleared: end the session, free the slot
    throw clearFailed;
}
```

`mojo-configuration.adoc` § Supplying it per request says every lease is released "exactly once, on success, error and cancellation alike", and gains the exception: a lease whose connection another thread is still running on is released when that thread is done. The owned-path description on `runtime-extension-points.adoc` says the same and gains the same. That description and `mojo-configuration.adoc` § What `ConnectionSources.mounting` does for you say "evict"; they are read against the new behaviour in the same commit.

## Tests

* **`discard` and `mounting` over a real HikariCP pool of one**, calling the generated methods against PostgreSQL, beside `ConnectionRuntimeClassGeneratorTest` and marked `@ExecutionTier`. HikariCP is a new test-scoped dependency of `graphitron`. After a rejected mount and after a throwing unmount, no slot is in use and the next borrow is live with no identity. After `PinnedConnection.abort()`, both idle and with a worker mid-statement, the same holds and the consumer's unmount was not called.
* **A refused `abort`, the identity leak**, in `ConnectionRuntimeClassGeneratorTest`: `PinnedConnection.abort()` on a `mounting` lease over a fake connection whose `abort` throws without an `08` state. The connection is not closed, the unmount does not run and the lease is not released. A second `abort()` that goes through gives `abort`, `close` and one release, still without the unmount. Against today's code the first half fails on the `close`.
* **The worker finishes the job**, in `TenantScatterSubstrateTest`: `abort` is refused while the worker is held, `releaseAll` returns, the worker is let go, and its connection is closed without an unmount.
* **A refused `abort` in `release`**, beside the first: with a transaction that will not roll back, the unmount does not run and the connection is not closed, on PostgreSQL and on a database whose release has no reset.
* **`abort` throwing**, on a fake connection: with an `08` SQL state, also one wrapped as a cause, `close` is called; with anything else it is not, and the warning is logged.
* **IronJacamar gets no test of its own.** Its two behaviours, `isClosed()` false after `abort` and `abort` throwing, are the fakes'; the table and the runs above are the evidence that they are the ones that matter.
* **The fakes model a pool that is not told.** `ConnectionRuntimeClassGeneratorTest.fakeConnection` and its siblings in `OwnedConnectionsGeneratorTest`, `TenantScatterSubstrateTest` and `OutboxFailureSettleTest` report closed after `abort`, which is Agroal's answer and hides this defect. They get HikariCP's: closed only after `close`. A fake that always answers `isClosed()` with false, `ConnectionContractTest`'s among them, has to track it, or `abort` reads as refused. In the event lists `close` then follows `abort`.
* **`SessionIdentityPoolIsolationExecutionTest`** gives its pools the `PostgreSQLExceptionSorter` Quarkus installs. Its rejected-mount case gains the two assertions it leaves out, the destroy count up by one and the next request succeeding with only its own rows, and moves onto the shared pool. The "Not yet covered" paragraph goes.
* **The escape hatch's failing clear**, which no test runs today, is run once through `executeAs`: the call fails and the connection is discarded.

## Decisions

Filip, 2026-12-22, each a lasting promise to consumers or a new demand on them:

1. **`discard` is a public method.** A package-private helper would leave every consumer with their own source to rediscover abort-then-close.
2. **When `abort` throws, the slot is given up rather than the guarantee.** The `08` arm was found afterwards, on IronJacamar, and keeps to this: it closes only what is known to be dead. A fan-out worker's own `abort` now gets the slot back when its statement ends, which narrows what is given up.
3. **The manual requires a pool that notices dead connections**, rather than a check on every borrow that every request pays for.

Filip, 2026-12-22, confirmed after spec review round 2:

4. **A lease whose connection another thread is still running on is released when that thread is done**, which can be after the response, and never if its statement never ends. Today's promise is once on every path. The alternatives are in the last section.

## Retired vocabulary

* `evict` as an emitted helper in `PinnedConnection` and `ConnectionSources`
* `abortExecutor`
* "`abort()` is the JDBC evict primitive"; "`abort` makes the pool discard it"

## Other solutions we've considered

* **Correct both private copies.** Fixes the owned path, but keeps two copies of a rule that was wrong in both, and the documentation still has to spell it out.
* **Call each pool's own eviction** (HikariCP's `evictConnection`, Agroal's `flush`). Needs a compile-time or reflective dependency on each pool from generated code, which sees only a `DataSource`.
* **Abort the driver's own connection through `unwrap`, then close the wrapper.** Recovers on the same pools, and also cuts a running statement short on IronJacamar, but `unwrap` needs the driver's type: asked for `Connection`, a wrapper may answer with itself.
* **Release the lease at once when `abort` is refused**, so that `mounting`'s unmount gets a second try. The promise stays whole, but the consumer's unmount runs on a connection a worker may be using, and the wait is up to three lock limits per tenant: measured at 6, 9 and 15 seconds for limits of 2, 3 and 5. A statement that outlasts all three costs the slot until restart.
* **Give the connection up on the first refusal, without releasing the lease.** One lock wait, but every such slot is lost until restart.
* **Make a harmless call between `abort` and `close`**, so that the pool sees an error from the dead connection. Measured, it changed nothing: IronJacamar's sorter does not recognise the error.

## Handover

Implemented at `da6c18f` and `30aa334` (session_01FY5UvruHf6KZNdzxEchn2F). `ConnectionSources.discard` returns `boolean`, `true` when the connection was ended and closed, which is what `PinnedConnection.abort` reads; `isClosed()` after `abort` is the pool-dependent answer this item exists because of.

`principles-architect` was consulted before handover. Taken: the facade's `newOwnedExecutionInput` javadoc and the overview bullet of `runtime-extension-points.adoc` still promised "exactly once" and now carry decision 4's exception; the "thread finishes the job" sentence is scoped to the fan-out worker, and § What a lease must be tells a source of its own to discard a connection still in a transaction at its release, since `release()` releases the lease after a refused discard; `discard`'s javadoc says not to close a connection it left open.

Open, for Alf or Filip: a driver or proxy that answers `abort` with `SQLFeatureNotSupportedException` (SQL state class `0A`) now keeps its slot, where `evict` closed it. That is within the letter of decision 2, but its reasoning is the refusing pool. No arm was added; if such a pool is unsupported, § What a lease must be is the place to say so.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvtMQpPKeUWN67ZnVjN, 2026-12-22)

Question 2 passes: one public helper in `ConnectionSources` replaces two private copies of a wrong rule, and it recovers the slot on HikariCP, commons-dbcp2 and IronJacamar. Question 1 fails on two points, both on IronJacamar when a fan-out worker's statement outlasts `use-try-lock`.

1. **Identity does cross to another borrower today, so the goal leaves out the largest change.** § "What happens today" says "In every case the database session was gone, so identity never reached another borrower. The cost is availability." With the generated classes unchanged, `PinnedConnection.abort()` waits out the lock limit, `abort` throws, and `evict` falls back to `close`. The pool then lends the same database session to the next borrower with the caller's `app.user_id` still set. This reproduced on every run, at limits of 2, 3 and 5 seconds. The plan ends it, by not closing after such a throw, but only as the risk "today's fallback" carries.

   To satisfy: the goal and § "What happens today" say that a consumer on IronJacamar can serve one caller's identity to another today, and that this item stops it. § "Tests" names a test that shows it through `PinnedConnection.abort()` on a `mounting` lease whose `abort` throws without an `08` state. The planned fake covers `discard` alone, so nothing tests the second try in `unmountAndReturn`, neither when the unmount succeeds nor when it fails.

   Author response (session_01FY5UvtMQpPKeUWN67ZnVjN, 2026-12-22): the goal leads with the leak, the title names it, and § "What happens today" has it as a table row and a bullet. Reproducing it again showed a second route, `PinnedConnection.release()` with one of the consumer's own threads still on the connection, which needs no tenants; § "Implementation" closes that one too. § "Tests" gains the refused `abort` through both methods. There is no second try left for a test to cover on the `abort` side, see finding 2.

2. **The wait is up to three lock limits, not one.** § "Implementation" and the drafted manual text both say a fan-out waits "up to" the limit. When `discard` gives the slot up, the second try waits a second limit in the consumer's unmount, and the `discard` in its `catch` waits a third. Measured: 6.0, 9.0 and 15.0 seconds at limits of 2, 3 and 5; today's code waits one. At the default of 60 seconds that is three minutes before the response, for each timed-out tenant in turn, since `releaseAll` aborts its `stragglers` one after another.

   To satisfy: decide whether the second try is worth that wait, and make the plan and the manual sentence state the bound that follows.

   Author response (session_01FY5UvtMQpPKeUWN67ZnVjN, 2026-12-22): it is not, and the plan drops it. `principles-architect` pointed out that the worker already calls `abort()` when it returns; the plan makes that call count, so the wait is one limit per timed-out tenant and the slot comes back when the statement ends. Measured on IronJacamar before it was written down. The manual states that bound, the five limits `release` can take, and how to avoid both. It costs a promise, decision 4, which Filip has not yet confirmed. The architect's other points are taken: the monitor, the test shapes, the table row and the statement-timeout advice.

### Round 2: Spec → Ready, revisions requested (session_01FY5UvsknTjkwW4YXghn4uJ, 2026-12-22)

Question 1 passes. The goal says what a consumer gets: an abandoned connection no longer carries one caller's identity to the next borrower on IronJacamar, and no longer holds a pool slot until restart on HikariCP, commons-dbcp2 or IronJacamar, with `ConnectionSources.discard` for sources of their own. Every symbol, call site and test the spec names is in the tree as named. Question 2 passes on the design: one public helper replaces two private copies of a wrong rule, and the worker's existing `finishWorker` → `abort()` call does the retry, so no new mechanism is added. Round 1's two findings are answered.

1. **Decision 4 is still unconfirmed, and the plan depends on it.** `PinnedConnection.abort` not releasing a refused lease, the worker finishing the job, the monitor, the `TenantScatterSubstrateTest` case and both manual edits under § Supplying it per request all assume a lease may be released after the response, or never. That changes a promise `mojo-configuration.adoc` makes today, "exactly once, on success, error and cancellation alike". Per `roadmap/workflow.adoc` ("Capturing a ruling is a decision"), only Alf or Filip can approve that. If the answer is no, the implementer builds one of the alternatives in § Other solutions instead, so the plan cannot go to an implementer as written. This fails question 2.

   To satisfy: record Filip's (or Alf's) answer on decision 4 under § Decisions. If they confirm it, nothing else needs to change and this is Ready. If they reject it, revise § Implementation, the manual text and § Tests to match the alternative they choose.

   Resolved (session_01FY5UvsknTjkwW4YXghn4uJ, 2026-12-22): Filip confirmed decision 4 as written. § Decisions now records it, and nothing else in the plan changed.
