---
id: R1302
title: "A transaction's read-only and isolation properties are honoured or refused, never ignored"
status: In Review
bucket: bug
priority: 4
theme: runtime-connection
depends-on: []
created: 2026-12-26
last-updated: 2026-12-31
---

# A transaction's read-only and isolation properties are honoured or refused, never ignored

## Goal

A service that asks for a read-only transaction, or one at a given isolation level, through the connection Graphitron owns either gets it or is told it cannot have it. Today it gets an ordinary read-write transaction at the connection's own isolation level, and nothing says so: code written to rely on serializable isolation runs without it.

```java
var report = ctx.transactionResult(tx -> balances(tx.dsl()), Readonly.READONLY, Isolation.SERIALIZABLE);
```

On PostgreSQL that call runs as asked in a service that opens the outermost transaction. A service already inside a transaction gets `READONLY`, and an isolation level only where the open transaction has it. Where the request cannot be met, the call throws before the service's code runs, and says why.

jOOQ 3.21 added the properties. jOOQ leaves carrying them out to the *transaction provider*, the object that begins and ends a transaction for a `DSLContext`. Graphitron generates its own, `GraphitronTransactionProvider`, and its `begin` never reads `TransactionContext.properties()`.

## Delivered, 2026-12-30

`ea7b50954a`, as planned below. The verification build passed on jOOQ 3.21.10. On 3.20.11 every module built and passed from clean, with what names a 3.21 type set aside: the new cases of the three test classes, their fixture field and service method, and the paragraph in `runtime-extension-points.adoc`, whose type names `ArchitectureDocSymbolGuardTest` looks up on the classpath.

One limit is jOOQ's: of several isolation levels in one call it hands the provider the first alone, so the provider cannot refuse the rest. `runtime-api.adoc` says so.

`principles-architect` read the result. It asked about that limit, that the manual say the rules hold on the owned-connection path and not on the escape hatch, and that the generator's javadoc stop saying only mutation transactions reach the provider; all three are in.

## What was measured

**2026-12-26**, that call on jOOQ 3.21.10 over a connection recording what it is asked to do: jOOQ's `DefaultTransactionProvider` calls `setReadOnly(true)` and `setTransactionIsolation(8)`, then `setAutoCommit(false)`, and puts all three back after the commit. The sakila example's `GraphitronTransactionProvider` calls `setAutoCommit(false)`, `commit`, `setAutoCommit(true)`, and nothing else.

**2026-12-30**, on the sandbox's PostgreSQL, what `SET TRANSACTION` does as a statement:

| statement | outcome |
|---|---|
| `READ ONLY` after a write, inside a savepoint | allowed; a write is then refused, until the savepoint is released or rolled back to, after which the enclosing transaction writes again |
| `READ ONLY` last in the order isolation level, insert, read-only | the insert commits |
| an isolation level as the first statement of the transaction | allowed; the next transaction is back at the connection's own |
| an isolation level inside a savepoint | allowed where the transaction already has it, otherwise an error; rolling back to the savepoint leaves the transaction usable |

The driver's `setReadOnly` and `setTransactionIsolation` throw inside an open transaction. H2's `setReadOnly` does nothing, and JDBC defines it as a hint, so its silence is no proof that a transaction is read-only.

## Implementation

All of it is in `GraphitronTransactionProviderGenerator`, in the emitted `begin`.

**The properties are set on the transaction, by statement, not on the connection.** On PostgreSQL the provider sends `SET TRANSACTION ISOLATION LEVEL ...` and `SET TRANSACTION READ ONLY` in the scope it has just opened. They end with that scope, so there is nothing to read first, put back afterwards or clean up when a connection is released, and the provider's rule that it captures no mode still holds.

The order in `begin`:

1. Read the properties, and refuse what cannot be met at all, before any call on the connection.
2. Open the scope and record it on the context, as today. A statement that fails after this point is followed by jOOQ's rollback of the same scope, which leaves an enclosing transaction usable.
3. Send the isolation level, if one was asked for.
4. Run the step that writes an `@outbox` begin or continuation message, as today, in an outermost transaction.
5. Send `READ ONLY`, if asked for. After the message, so a service that commits its own transactions keeps the promise that each of them has a context message ahead of it, "whether it writes or only reads" (`outbox.adoc`).

A transaction with no properties sends nothing new.

**What is refused, and by whom.**

- *An isolation level the open transaction does not have* is refused by PostgreSQL, which also allows the one it does have, so the provider keeps no rule of its own. It wraps the error: the level asked for, that the transaction is a nested one, that the level is set where the outermost one opens, and that a mutation field's `@service` opens the outermost one itself under `transactionControl: SERVICE`.
- *A database other than PostgreSQL* is refused by the provider, naming the property and the database. The dialect is `ctx.dialect()`.
- *A `TransactionProperty` that is neither jOOQ's `Readonly` nor its `Isolation`* is refused by the provider. The interface is open.

Each is a `DataAccessException`, which is what `begin` declares.

**The dev mode that rolls everything back** (`CommitPolicy.ROLLBACK_ONLY`) runs a service's outermost transaction as a savepoint. Read-only works there. An isolation level is refused unless the operation's transaction has it, and the message says that dev mode is the reason. This is a place where dev and production differ, and the two pages that promise they do not say so.

**The same source compiles on jOOQ 3.20 and 3.21.** On 3.20 `TransactionContext` has no `properties()`, `Readonly` or `Isolation`, and a consumer may stay there. The emitted class looks the method up once by reflection and treats a missing method as "no properties", and only that: any other failure is thrown. It reads the answer once into an isolation level or none and a read-only flag, comparing by the enum's class and constant names. The code goes when 3.21 becomes the minimum. Its javadoc says what it is for and names the minimum, without a citation of this item.

**A call that runs today can throw after this**, for a consumer who is already on 3.21 and passes a property off PostgreSQL, or an isolation level inside a mutation field. That is the point of the change, and the landing commit carries `!` and a `BREAKING-CHANGE:` footer saying so.

## User documentation

`docs/manual/reference/runtime-api.adoc`, beside the paragraph on `TransactionListener`:

> **Read-only and isolation.** On PostgreSQL, with jOOQ 3.21 or later, `transaction(...)` and `transactionResult(...)` on a context Graphitron handed you take jOOQ's `Readonly` and `Isolation` properties. `READONLY` works in any transaction you open and ends with it. An isolation level is set where the outermost transaction opens: in a Query field's `@service`, or in a mutation field's under `transactionControl: SERVICE`. Inside a transaction that is already open you can only ask for the level it has. A request that cannot be met throws before your code runs, and on another database every request does.

The same facts, shortened, go where transactions are described: `service.adoc` (the transaction constraint) and `runtime-extension-points.adoc` ("Transactions on the owned-connection path"), each with the dev-mode difference beside its sentence that dev commits and rolls back as production does. `outbox.adoc` says that a read-only transaction gets its context message too.

## Tests

- `GraphitronTransactionProviderGeneratorTest`, over a recording connection: the statements and their order with and without a step; nothing extra without properties; each refusal by the provider with no call on the connection; a failed statement followed by a rollback closes the scope and leaves an enclosing one open.
- `TransactionProviderExecutionTest`, on PostgreSQL: a write in a read-only transaction is refused, outermost, nested and in dev mode, and the enclosing transaction writes afterwards; the level a transaction reports is the one asked for; the next transaction on the same connection is ordinary; a nested level is granted when equal and refused when not, and a service that catches the refusal carries on.
- One case through a field: a `transactionControl: SERVICE` service with begin messages opens a read-only transaction, and its message is committed.
- jOOQ 3.20: nothing in the build compiles on it. The implementer sets the version in the root `pom.xml`, runs the build once from clean and records the result here. The new cases need 3.21, so they are set aside in that run and in no other.

## Not in this item

- Oracle. It has the same statements, with rules of its own, and no test here runs against it. Until somebody can run one, a request there is refused, which is what this item promises.
- Which queries may write at all: R460.
- The escape hatch, a `DSLContext` of the consumer's own: its provider is the consumer's, and jOOQ's default one carries the properties out.

## Other solutions we've considered

- **Setting them on the connection**, as jOOQ's own provider does. It works on more databases, but the settings outlive the transaction on a connection later fields and later requests use, so they must be read, put back, and the connection discarded where that fails. And where the driver takes read-only as a hint, the silence is still there.
- **Refusing every request.** The smallest change and never silent, and it withholds something PostgreSQL gives for one statement.
- **Emitting the code only for a consumer on 3.21.** The generator knows the version (`RunContext.dependencyVersions`). It makes two shapes of the generated class, of which our build compiles one, and code generated on 3.20 and run on 3.21 would ignore the properties again.

## For Alf and Filip

Two choices the reviewer cannot settle from the written rules:

- **Reflection in generated code.** No page rules on it. It is one lookup of a public jOOQ method.
- **Dev mode refuses an isolation level production grants.** The alternative is to set it for the whole discarded operation, which would give the operation's other fields a level they did not ask for.

The architecture consultation (`principles-architect`) judged a first draft that set the properties on the connection. The statements, the place of read-only after the begin message, and leaving Oracle out until it can be verified come from it.
