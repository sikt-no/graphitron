---
id: R1159
title: "Discarding a connection leaks its pool slot: abort() never tells HikariCP or DBCP2"
status: Spec
bucket: bug
priority: 2
theme: runtime-connection
depends-on: []
created: 2026-11-05
last-updated: 2026-12-22
---

# Discarding a connection leaks its pool slot: abort() never tells HikariCP or DBCP2

## Goal

When Graphitron gives up on a pooled connection because it cannot prove the caller's identity was cleared from it, the database session ends and the pool gets its slot back, so the next request gets a live connection. Today the session ends, but HikariCP and commons-dbcp2 are never told, and the slot stays in use until the application restarts: on HikariCP's default pool of ten, ten callers whose identity is rejected leave every later caller, entitled or not, timing out.

Nothing changes for a consumer on Quarkus with PostgreSQL, whose pool recovers today. Consumers who write their own connection source, or use the escape hatch, get the same safe discard as a method they can call.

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
| Agroal 3.2.1, with the `PostgreSQLExceptionSorter` Quarkus 3.39.4 installs | recovers | recovers | recovers | recovers | first request fails, then recovers |
| Agroal 3.2.1, validating on borrow | recovers | recovers | recovers | recovers | recovers |
| Agroal 3.2.1, neither | every later request fails | every later request fails | every later request fails | every later request fails | every later request fails |

In every case the database session was gone, so identity never reached another borrower. The cost is availability.

* **HikariCP** passes `abort` to the driver and does nothing else. A default pool of ten was empty after exactly ten rejected callers.
* **HikariCP recovers in the third and fourth columns only by accident**: it notices a later statement failing with an `08` SQL state on the dead connection. Its wrapper answers `isClosed()` with false after an abort, so `unmountAndReturn` does not stop at its closed check and calls the consumer's unmount on the dead connection. The manual promises the opposite, that a release finds the connection closed.
* **DBCP2 recovers there** because its `isClosed()` hands a dead connection back to the pool as a side effect.
* **Agroal** takes the wrapper back on `abort` and destroys the connection only if its *exception sorter*, the pool's classifier of fatal SQL errors, says so, or if validation finds it dead. With neither, the control shows it keeps any dead connection forever, whoever killed it. That is pool configuration and no JDBC call mends it. `SessionIdentityPoolIsolationExecutionTest` builds its pools this way, which is how this item was first seen.

Calling `abort` and then `close` on the wrapper, ignoring what `close` throws, recovered on HikariCP and DBCP2 after a rejected mount and changed nothing on Agroal. With a worker in the middle of a statement it returned within about 20 ms on all three pools; the worker failed on the closed socket and the next request succeeded.

## Implementation

* **One public emitted helper, `ConnectionSources.discard(Connection)`**, replaces both `evict` copies at all four call sites. It aborts on the calling thread, then closes the wrapper. What `close` throws is ignored, since HikariCP reports the dead connection there.
* **If `abort` itself throws, `discard` does not close.** The session may be alive with the caller's identity on it, and `close` would lend it to the next borrower, which is what today's fallback does. It logs a warning and gives up the slot.
* **`PinnedConnection.release` and `abort` keep their order**: discard, then the lease's own release. The wrapper now answers `isClosed()` with true on every pool, so `unmountAndReturn` returns at its closed check, and the `close` in `ConnectionSources.of`'s release does nothing the second time.
* **`GraphitronRuntime.abortExecutor` goes**, with the parameter threaded through `PinnedConnection.acquire`. It is only ever `Runnable::run`, and an executor that deferred the abort would let `close` return a live connection.
* **Emitted comments and javadoc** that say a straggler's connection is "never closed or returned" (`releaseAll` and its `stragglers` loop) say instead that it is aborted before the pool is told.

No check is added on borrow. A connection that died while idle is the pool's to notice, and a re-borrow loop in `acquireMounted` would do the pool's job a second time.

## User documentation (first-client check)

`mojo-configuration.adoc` § What a lease must be, a new requirement beside the pgbouncer one:

> Your pool must notice a dead connection. Graphitron ends a connection's database session when it cannot prove your identity was cleared from it, and a database restart does the same to every connection you have. HikariCP and commons-dbcp2 notice by default, and so does Quarkus's datasource on the databases it knows. A pool you build with Agroal directly needs an `exceptionSorter` for your database, or `validateOnBorrow` with a `connectionValidator`; without either it lends the dead connection out again.

The same section, for a source with a mount of its own:

> If your mount or your clear fails, call `ConnectionSources.discard(connection)` instead of `close()`. It ends the database session, so nobody inherits the identity, and gives the slot back to the pool. `abort()` alone is not enough: HikariCP and commons-dbcp2 keep the slot in use for good.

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
* **`abort` throwing**: `close` is not called and the warning is logged. On a fake connection, since no driver here does it.
* **The fakes model a pool that is not told.** `ConnectionRuntimeClassGeneratorTest.fakeConnection` and its siblings in `OwnedConnectionsGeneratorTest`, `TenantScatterSubstrateTest` and `OutboxFailureSettleTest` report closed after `abort`, which is Agroal's answer and hides this defect. They get HikariCP's: closed only after `close`. Event lists that end in `abort` then end in `abort`, `close`, `ConnectionContractTest`'s among them.
* **`SessionIdentityPoolIsolationExecutionTest`** gives its pools the `PostgreSQLExceptionSorter` Quarkus installs. Its rejected-mount case gains the two assertions it leaves out, the destroy count up by one and the next request succeeding with only its own rows, and moves onto the shared pool. The "Not yet covered" paragraph goes.
* **The escape hatch's failing clear**, which no test runs today, is run once through `executeAs`: the call fails and the connection is discarded.

## Decisions for Alf or Filip

Each is written into the plan above as recommended; each is a lasting promise to consumers or a new demand on them.

1. **A public method, named `discard`.** The alternative is a package-private helper, which leaves every consumer with their own source to rediscover abort-then-close.
2. **When `abort` throws, the slot is given up rather than the guarantee.** This is the fail-closed reading, and it changes today's fallback.
3. **The manual requires a pool that notices dead connections.** The alternative is a check on every borrow, paid by every request for the sake of a misconfigured pool.

## Retired vocabulary

* `evict` as an emitted helper in `PinnedConnection` and `ConnectionSources`
* `abortExecutor`
* "`abort()` is the JDBC evict primitive"; "`abort` makes the pool discard it"

## Other solutions we've considered

* **Correct both private copies.** Fixes the owned path, but keeps two copies of a rule that was wrong in both, and the documentation still has to spell it out.
* **Call each pool's own eviction** (HikariCP's `evictConnection`, Agroal's `flush`). Needs a compile-time or reflective dependency on each pool from generated code, which sees only a `DataSource`.
* **Abort the physical connection through `unwrap`, then close the wrapper.** Measured the same as abort-then-close on all pools, and `unwrap` needs the driver's own type.
