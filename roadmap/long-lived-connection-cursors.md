---
id: R1279
title: "A connection whose cursors clients keep is marked, and its cursor stays readable"
status: Backlog
bucket: feature
priority: 3
theme: codegen-correctness
depends-on: []
created: 2026-12-18
last-updated: 2026-12-18
---

# A connection whose cursors clients keep is marked, and its cursor stays readable

## Goal

An author can mark a connection whose cursors clients keep and come back with, such as an event feed read forever (FS's hendelseslogg), and Graphitron then holds that cursor readable: a change that would invalidate the cursors already handed out, such as a change to the field's order, is refused at build time instead of failing every stored cursor with a client error after a deploy. Today nothing tells such a field from session-bound pagination, though the two promise different things: a page a user walks within one session may change its order between releases, a feed may not.

## Background

A cursor is the field's order values, one per order column (`ConnectionHelperClassGenerator`'s `encodeCursor` and `decodeCursor`), and decoding is strict on arity. The encoding already survives Graphitron releases: `decodeCursor` reads Graphitron 9's format and the Graphitron 10 release candidates' (`emitter-conventions.adoc` § "Cursor encode/decode"). What breaks a kept cursor is a change to the field's order columns: an author's `@defaultOrder` edit, a key completion appended, or a generator change that computes the order differently, as moving a connection from the schema walk to the store can. R1274 pins the last of these with an order-parity test over the connections it moves; this item is the author-facing half.

## Open questions

* How a field is marked: a directive argument on `@asConnection`, a directive of its own, or configuration.
* What a mark checks, against what: the order as built before (a stored baseline the build compares to) or only within one schema (a feed's order must be fully stated, no inferred completion).
* What the manual promises for unmarked connections.
