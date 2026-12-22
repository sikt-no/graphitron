---
id: R1159
title: "Discarding a connection leaks its pool slot: abort() tells the pool only on Agroal"
status: Spec
bucket: bug
priority: 2
theme: runtime-connection
depends-on: []
created: 2026-11-05
last-updated: 2026-12-22
---

# Discarding a connection leaks its pool slot: abort() tells the pool only on Agroal

## Goal

When Graphitron gives up on a pooled connection because it cannot prove the caller's identity was cleared from it, the database session ends and the pool gets its slot back, so the next request gets a live connection. Today the session ends, but HikariCP, commons-dbcp2 and IronJacamar (the pool in WildFly and JBoss EAP) are never told, and the slot stays in use until the application restarts: on HikariCP's default pool of ten, ten callers whose identity is rejected leave every later caller, entitled or not, timing out.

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
| Agroal 3.2.1, with the `PostgreSQLExceptionSorter` Quarkus 3.39.4 installs | recovers | recovers | recovers | recovers | first request fails, then recovers |
| Agroal 3.2.1, validating on borrow | recovers | recovers | recovers | recovers | recovers |
| Agroal 3.2.1, neither | every later request fails | every later request fails | every later request fails | every later request fails | every later request fails |

IronJacamar was built in code with its non-transactional connection manager, not run inside WildFly, and never with a JTA transaction. In every case the database session was gone, so identity never reached another borrower. The cost is availability.

* **HikariCP** passes `abort` to the driver and does nothing else. A default pool of ten was empty after exactly ten rejected callers.
* **HikariCP recovers in the third and fourth columns only by accident**: it notices a later statement failing with an `08` SQL state on the dead connection. Its wrapper answers `isClosed()` with false after an abort, so `unmountAndReturn` does not stop at its closed check and calls the consumer's unmount on the dead connection. The manual promises the opposite, that a release finds the connection closed.
* **DBCP2 recovers there** because its `isClosed()` hands a dead connection back to the pool as a side effect.
* **IronJacamar** passes `abort` to the driver, as HikariCP does, and has no accident to recover by. Its `isClosed()` stays false as well, so when the server has ended the session the consumer's unmount runs on the dead connection and throws, and the operation fails; the manual says its response stands. Its exception sorter for PostgreSQL knows only SQL state `08006`, and a connection closed from the client's side reports `08003`, so only validation on borrow finds it dead.
* **IronJacamar's `abort` can wait, and can throw.** It first takes a lock that a running statement holds, for up to its `use-try-lock` limit (60 seconds unless set), then brings the driver's autocommit in line. With a worker mid-statement it returned only when the statement had finished; past the limit it threw; on a connection already dead with an autocommit change pending it threw an `08` SQL state.
* **Agroal** takes the wrapper back on `abort` and destroys the connection only if its *exception sorter*, the pool's classifier of fatal SQL errors, says so, or if validation finds it dead. With neither, the control shows it keeps any dead connection forever, whoever killed it. That is pool configuration and no JDBC call mends it. `SessionIdentityPoolIsolationExecutionTest` builds its pools this way, which is how this item was first seen.

With both `evict` bodies in the generated classes replaced by the `discard` below, all four failures recovered on HikariCP, commons-dbcp2, Agroal with the sorter, and IronJacamar validating on borrow. IronJacamar without validation gave the slot back but went on lending the dead connection, as Agroal does with neither. With a worker in the middle of a statement, abort-then-close returned within about 20 ms on HikariCP, commons-dbcp2 and Agroal, and the next request succeeded.

## Implementation

* **One public emitted helper, `ConnectionSources.discard(Connection)`**, replaces both `evict` copies at all four call sites. It aborts on the calling thread, then closes the wrapper. What `close` throws is ignored, since HikariCP reports the dead connection there.
* **If `abort` throws, `discard` closes only when the connection is known to be dead**, which an SQL state of class `08` in the failure's cause chain says. Anything else may leave the session alive with the caller's identity on it, and `close` could lend it to the next borrower, which is what today's fallback risks. `discard` then logs a warning and gives the slot up, until the application restarts on HikariCP. The `08` arm is not decoration: without it, a dead connection on IronJacamar cost a slot.
* **`PinnedConnection.release` and `abort` keep their order**: discard, then the lease's own release. Once `discard` has closed the wrapper it answers `isClosed()` with true on every pool, so `unmountAndReturn` returns at its closed check, and the `close` in `ConnectionSources.of`'s release does nothing the second time. Where `discard` gave the slot up, `unmountAndReturn` still runs and gets a second try, which succeeds if the worker has finished by then; `of` has no unmount and mounts nothing, so its `close` is safe.
* **`GraphitronRuntime.abortExecutor` goes**, with the parameter threaded through `PinnedConnection.acquire`. It is only ever `Runnable::run`, and an executor that deferred the abort would let `close` return a live connection.
* **Emitted comments and javadoc** that say a straggler's connection is "never closed or returned" (`releaseAll` and its `stragglers` loop) say instead that it is aborted before the pool is told.

Two limits stay, and both belong in the documentation below:

* Agroal takes a connection back even when `abort` throws, by its source, so there `discard` cannot withhold one.
* On IronJacamar `PinnedConnection.abort` cannot cut a worker's statement short, so a fan-out waits for its timed-out worker up to the lock limit. Aborting the driver's own connection, reached through `unwrap`, took 2 ms, but needs the driver's type. Whether that is worth doing is a question for an item of its own, once a consumer runs a fan-out there.

Only PostgreSQL was measured. Of the sorters Quarkus installs for other databases, Oracle's lists the driver's closed-connection error (17008) and MySQL's takes every `08` state, but SQL Server's knows only `08S01`, the kind of gap IronJacamar's has.

No check is added on borrow. A connection that died while idle is the pool's to notice, and a re-borrow loop in `acquireMounted` would do the pool's job a second time.

## User documentation (first-client check)

`mojo-configuration.adoc` § What a lease must be, a new requirement beside the pgbouncer one:

> Your pool must notice a dead connection. Graphitron ends a connection's database session when it cannot prove your identity was cleared from it, and a database restart does the same to every connection you have. HikariCP and commons-dbcp2 notice by default, and so does Quarkus's datasource on PostgreSQL; on another database, set `quarkus.datasource.jdbc.validate-on-borrow` unless you know its exception sorter recognises a closed connection. A pool you build with Agroal directly needs an `exceptionSorter` for your database, or `validateOnBorrow` with a `connectionValidator`. A WildFly or JBoss EAP datasource needs `validate-on-match` with a `valid-connection-checker`; its PostgreSQL exception sorter is not enough. Without these the pool lends the dead connection out again.
>
> On WildFly and JBoss EAP, a tenant fan-out past its deadline still waits for the running statement, up to the datasource's `use-try-lock` limit.

The same section, for a source with a mount of its own:

> If your mount or your clear fails, call `ConnectionSources.discard(connection)` instead of `close()`. It ends the database session, so nobody inherits the identity, and gives the slot back to the pool. `abort()` alone is not enough: HikariCP, commons-dbcp2 and IronJacamar keep the slot in use for good.

`runtime-extension-points.adoc` § On the escape-hatch path teaches the leak today. Its `catch` becomes the following, its "Evict when the clear fails" bullet says why, and `EscapeHatchSessionIdentityExecutionTest.executeAs`, which is that example as code, changes with it:

```java
} catch (Exception clearFailed) {
    ConnectionSources.discard(conn); // identity not proven cleared: end the session, free the slot
    throw clearFailed;
}
```

The owned-path description on that page and `mojo-configuration.adoc` § What `ConnectionSources.mounting` does for you say "evict"; they are read against the new behaviour in the same commit.

## Tests

* **`discard` and `mounting` over a real HikariCP pool of one**, calling the generated methods against PostgreSQL, beside `ConnectionRuntimeClassGeneratorTest` and marked `@ExecutionTier`. HikariCP is a new test-scoped dependency of `graphitron`. After a rejected mount and after a throwing unmount, no slot is in use and the next borrow is live with no identity. After `PinnedConnection.abort()`, both idle and with a worker mid-statement, the same holds and the consumer's unmount was not called.
* **`abort` throwing**, on a fake connection: with an `08` SQL state, also one wrapped as a cause, `close` is called; with anything else it is not, and the warning is logged.
* **IronJacamar gets no test of its own.** Its two behaviours, `isClosed()` false after `abort` and `abort` throwing, are the fakes'; the table above is the evidence that they are the ones that matter.
* **The fakes model a pool that is not told.** `ConnectionRuntimeClassGeneratorTest.fakeConnection` and its siblings in `OwnedConnectionsGeneratorTest`, `TenantScatterSubstrateTest` and `OutboxFailureSettleTest` report closed after `abort`, which is Agroal's answer and hides this defect. They get HikariCP's: closed only after `close`. Event lists that end in `abort` then end in `abort`, `close`, `ConnectionContractTest`'s among them.
* **`SessionIdentityPoolIsolationExecutionTest`** gives its pools the `PostgreSQLExceptionSorter` Quarkus installs. Its rejected-mount case gains the two assertions it leaves out, the destroy count up by one and the next request succeeding with only its own rows, and moves onto the shared pool. The "Not yet covered" paragraph goes.
* **The escape hatch's failing clear**, which no test runs today, is run once through `executeAs`: the call fails and the connection is discarded.

## Decisions

Filip, 2026-12-22, each a lasting promise to consumers or a new demand on them:

1. **`discard` is a public method.** A package-private helper would leave every consumer with their own source to rediscover abort-then-close.
2. **When `abort` throws, the slot is given up rather than the guarantee.** The `08` arm was found afterwards, on IronJacamar, and keeps to this: it closes only what is known to be dead.
3. **The manual requires a pool that notices dead connections**, rather than a check on every borrow that every request pays for.

## Retired vocabulary

* `evict` as an emitted helper in `PinnedConnection` and `ConnectionSources`
* `abortExecutor`
* "`abort()` is the JDBC evict primitive"; "`abort` makes the pool discard it"

## Other solutions we've considered

* **Correct both private copies.** Fixes the owned path, but keeps two copies of a rule that was wrong in both, and the documentation still has to spell it out.
* **Call each pool's own eviction** (HikariCP's `evictConnection`, Agroal's `flush`). Needs a compile-time or reflective dependency on each pool from generated code, which sees only a `DataSource`.
* **Abort the driver's own connection through `unwrap`, then close the wrapper.** Recovers on the same pools, and also cuts a running statement short on IronJacamar, but `unwrap` needs the driver's type: asked for `Connection`, a wrapper may answer with itself.
* **Make a harmless call between `abort` and `close`**, so that the pool sees an error from the dead connection. Measured, it changed nothing: IronJacamar's sorter does not recognise the error.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvtMQpPKeUWN67ZnVjN, 2026-12-22)

Question 2 passes: one public helper in `ConnectionSources` replaces two private copies of a wrong rule, and it recovers the slot on HikariCP, commons-dbcp2 and IronJacamar. Question 1 fails on two points, both on IronJacamar when a fan-out worker's statement outlasts `use-try-lock`.

1. **Identity does cross to another borrower today, so the goal leaves out the largest change.** § "What happens today" says "In every case the database session was gone, so identity never reached another borrower. The cost is availability." With the generated classes unchanged, `PinnedConnection.abort()` waits out the lock limit, `abort` throws, and `evict` falls back to `close`. The pool then lends the same database session to the next borrower with the caller's `app.user_id` still set. This reproduced on every run, at limits of 2, 3 and 5 seconds. The plan ends it, by not closing after such a throw, but only as the risk "today's fallback" carries.

   To satisfy: the goal and § "What happens today" say that a consumer on IronJacamar can serve one caller's identity to another today, and that this item stops it. § "Tests" names a test that shows it through `PinnedConnection.abort()` on a `mounting` lease whose `abort` throws without an `08` state. The planned fake covers `discard` alone, so nothing tests the second try in `unmountAndReturn`, neither when the unmount succeeds nor when it fails.

2. **The wait is up to three lock limits, not one.** § "Implementation" and the drafted manual text both say a fan-out waits "up to" the limit. When `discard` gives the slot up, the second try waits a second limit in the consumer's unmount, and the `discard` in its `catch` waits a third. Measured: 6.0, 9.0 and 15.0 seconds at limits of 2, 3 and 5; today's code waits one. At the default of 60 seconds that is three minutes before the response, for each timed-out tenant in turn, since `releaseAll` aborts its `stragglers` one after another.

   To satisfy: decide whether the second try is worth that wait, and make the plan and the manual sentence state the bound that follows.
