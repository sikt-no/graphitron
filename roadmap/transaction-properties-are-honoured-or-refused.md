---
id: R1302
title: "A transaction's read-only and isolation properties are honoured or refused, never ignored"
status: Backlog
bucket: bug
priority: 4
theme: runtime-connection
depends-on: []
created: 2026-12-26
last-updated: 2026-12-26
---

# A transaction's read-only and isolation properties are honoured or refused, never ignored

## Goal

A service that asks for a read-only transaction, or one at a given isolation level, through the connection Graphitron owns either gets it or is told it cannot have it. Today it gets an ordinary read-write transaction at the connection's own isolation level, and nothing says so: code written to rely on serializable isolation runs without it.

jOOQ 3.21 added the properties: `dsl.transactionResult(body, Readonly.READONLY, Isolation.SERIALIZABLE)`. jOOQ leaves carrying them out to the transaction provider, the object that begins and ends a transaction for a `DSLContext`. Graphitron generates its own, `GraphitronTransactionProvider`, and its `begin` never reads `TransactionContext.properties()`.

## What was measured, 2026-12-26

That call on jOOQ 3.21.10, over a connection recording what it is asked to do:

| provider | calls on the connection |
|---|---|
| jOOQ's `DefaultTransactionProvider` | `setReadOnly(true)`, `setTransactionIsolation(8)`, `setAutoCommit(false)`, `commit`, then all three put back |
| the sakila example's `GraphitronTransactionProvider` | `setAutoCommit(false)`, `commit`, `setAutoCommit(true)` |

## To settle in the spec

- Honour or refuse. Honouring is possible only where the transaction is the outermost one: neither property can be changed once a transaction is open, and a service called from a mutation field may already be inside one.
- What a request inside an open transaction gets: jOOQ's own provider ignores the properties there, which is the silence this item removes.
- The generated code has to keep compiling against jOOQ 3.20, which has no such properties.

Reading which queries may write is another question, held by R460.
