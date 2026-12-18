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

No generation of the encoding says which order a cursor was cut under: Graphitron 9's JSON array, the release candidates' joined tokens and the current writer all carry the order columns' values and nothing else, since `@orderBy` choices came later. A cursor cut under one `@orderBy` choice and sent back with another decodes into the other choice's columns: a client error when the arity differs, a seek to the wrong place when it matches and the values parse. A new generation that names the order it was cut under (the choice, or a fingerprint of the order columns) would let the decoder refuse a mismatch instead, while still reading the untagged generations as today.

A field's order columns can also change with no change to its schema, when Graphitron's own rules for them change: which key completes a `@defaultOrder` as a tie-breaker, how an order is inferred where none is written, which columns a discriminated or multi-table page orders by. An author changing a default order is at least a schema change they can see; a rule changing between releases is not. The rules have been made clearer over the releases, and the intent was not to change what they answer, but nothing checks that. R1274's order-parity test compares the store's order columns with the walk's of the same release, so it catches what moving a connection to the store changes and not a rule that drifted between earlier releases.

## Open questions

* How a field is marked: a directive argument on `@asConnection`, a directive of its own, or configuration.
* What a mark checks, against what: the order as built before (a stored baseline the build compares to) or only within one schema (a feed's order must be fully stated, no inferred completion).
* What the manual promises for unmarked connections.
* Whether the order-column rules changed between Graphitron 9, the release candidates and today, found by computing each connection's order columns under each and comparing; and whether a pinned baseline per connection (the order columns a release computed, checked by the next) is what keeps them from drifting again.
* What a tagged cursor carries (the choice's name, a fingerprint of its order columns, or both), whether every connection gets it or only marked ones, and what an untagged cursor from an earlier generation means once tags exist.
