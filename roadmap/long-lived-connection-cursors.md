---
id: R1279
title: "A connection whose cursors clients keep is marked, and its cursor stays readable"
status: Backlog
bucket: feature
priority: 3
theme: codegen-correctness
depends-on: []
created: 2026-12-18
last-updated: 2026-12-29
---

# A connection whose cursors clients keep is marked, and its cursor stays readable

## Goal

An author can mark a connection whose cursors clients keep and come back with, such as an event feed read forever (FS's hendelseslogg), and Graphitron then holds that cursor readable: a change that would invalidate the cursors already handed out, such as a change to the field's order, is refused at build time instead of failing every stored cursor with a client error after a deploy. Today nothing tells such a field from session-bound pagination, though the two promise different things: a page a user walks within one session may change its order between releases, a feed may not.

## Background

A cursor is the field's order values, one per order column (`ConnectionHelperClassGenerator`'s `encodeCursor` and `decodeCursor`), and decoding is strict on arity. The encoding already survives Graphitron releases: `decodeCursor` reads Graphitron 9's format and the Graphitron 10 release candidates' (`emitter-conventions.adoc` § "Cursor encode/decode"). What breaks a kept cursor is a change to the field's order columns: an author's `@defaultOrder` edit, a key completion appended, or a generator change that computes the order differently, as moving a connection from the schema walk to the store can. R1274 pins the last of these with an order-parity test over the connections it moves; this item is the author-facing half.

No generation of the encoding says which order a cursor was cut under: Graphitron 9's JSON array, the release candidates' joined tokens and the current writer all carry the order columns' values and nothing else, since `@orderBy` choices came later. A cursor cut under one `@orderBy` choice and sent back with another decodes into the other choice's columns: a client error when the arity differs, a seek to the wrong place when it matches and the values parse. A new generation that names the order it was cut under (the choice, or a fingerprint of the order columns) would let the decoder refuse a mismatch instead, while still reading the untagged generations as today.

A field's order columns can also change with no change to its schema, when Graphitron's own rules for them change: which key completes a `@defaultOrder` as a tie-breaker, how an order is inferred where none is written, which columns a discriminated or multi-table page orders by. An author changing a default order is at least a schema change they can see; a rule changing between releases is not. The rules have been made clearer over the releases, and the intent was not to change what they answer, but nothing checks that. R1274's order-parity test compares the store's order columns with the walk's of the same release, so it catches what moving a connection to the store changes and not a rule that drifted between earlier releases.

## A baseline against 9.4.4

The connections whose cursors clients keep run on Graphitron 9.4.4 today (tag `v9.4.4`, `cd5d7c73`), so 9.4.4 is the reference a cursor must stay readable against, not the walk. A first step is a test stating, per order shape, the cursor columns 9.4.4 cuts, held against the store's. The shapes are already pinned in `graphitron-model/src/test/resources/facts/scenarios/discriminated-child-connection-ordered.graphqls`: `@defaultOrder` on a non-key column, a descending key, a path to another table, a composite key, and all of them together. The store completes an order with the key columns in the direction of the last written key. 9.4.4 does not (read at `cd5d7c73`, `FetchDBMethodGenerator` and `QueryHelper`, and run against PostgreSQL):

* Its cursor columns are exactly the order's columns: a `@defaultOrder(fields:)` or `index:` default, or an `@orderBy` choice, appends no key. Where the store cuts `title, event_id`, 9.4.4 cuts `title`; a primary-key order agrees. Its non-unique orders lose rows at a page edge.
* Its decode is lenient: `Record.fromArray` pads a short cursor with nulls, drops extra values and coerces types, so a cursor of the wrong arity seeks silently rather than failing. The store's decode is strict, so a 9.4.4 cursor over a non-unique default order is refused by the store today.
* A multi-table interface's cursor is another shape, `{"typeName": ..., "fields": [...]}`, ordering by type name and then key; renaming an implementing type breaks it.
  Read again on 2026-12-29 at `v9.4.5` (`51b835ca`, which leaves this generator as 9.4.4 has it), in `FetchMultiTableDBMethodGenerator` and `QueryHelper`: the type name is a text literal the database orders (`DSL.inline(implName).as("$type")`, then `orderBy("$type", row number)`), and the seek compares it in the database too (`inline(implName).greaterOrEqual(token.typeName())`, with the key compared only in the branch the cursor's type names). So the order among the types is the database's collation of their names, not their character codes: declared `Mid | apple | Zebra`, a language collation gives `apple`, `Mid`, `Zebra` where character codes give `Mid`, `Zebra`, `apple`. Not run.

Held to on 2026-12-29 (Alf, when R1228's page over participants was about to order its root by a stored rank and change the cursor: "Vi må være bakoverkompatibel med det som virker i Graphitron 9.4"): R1228's node "A child over participants on tables of their own is one narrow `UNION ALL` page per parent" keeps the multi-table cursor's shape and order, and its connection landing starts with this baseline's test for that shape.

Stated by Alf on 2026-12-29, as what this item is held to: "Det viktige med markører er at vi støtter gamle. Vi er fri til å utstede nye. Her er det naturlig å tenke en form for versjonering eller lignende. Dette mener jeg forøvrig er out of scope for arbeidet vi gjør nå. Videre mener jeg at walken trolig gjør markører feil." Old cursors stay readable; a new cursor may take a new form, a version telling the generations apart; neither is R1228's work. Until a version exists no cursor changes its appearance (Alf, the same day: "Jeg mener vi ikke bør endre utseende uten å innføre versjonering"), so R1228 moves connections to the store with the cursor and order 9.4 gives them, held by a test against 9.4 and not against the walk (Alf: "9.4 er autorativ. Walken er uviktig. Storen skal følge 9.4."). The walk's cursors are no reference either, and what they do wrong is to be found here: a first candidate is the order among a multi-table page's types, which 9.4 leaves to the database's collation.

Found on 2026-12-30 by the R1274 session, reading `v9.4.4` `FetchMultiTableDBMethodGenerator`: the walk's multi-table root list orders on the primary key and then `__typename` (`keyOrderReferences`), where 9.4 orders on the type name, in the database's collation, and then the key within the type (`.orderBy($type, $innerRowNum)`). The root is not touched by R1228; the order a root list over several tables answers in is so already not 9.4's, and is corrected here or with L5. The same reading found 9.4 failing a single record whose key reaches rows in two participants (`.limit(2)` in a scalar subquery), where the walk answers the first; R1228's child load follows 9.4 in both.

As of `61a5c3b5c3` (2026-12-30) a child's connection over participants on tables of their own cuts and reads 9.4.4's cursor, the unpadded base64url of `{"typeName":...,"fields":[...]}`, in 9.4's order, held by `GraphQLQueryTest.addressOccupantsConnection_pagesAsGraphitron94` with expectations read off the tag. The root's connection over several tables does not: it cuts the array cursor, orders on key and then type name, and refuses a 9.4 cursor, which the manual states (`connections`, cursor encoding). Asked by the architect whether Alf's "9.4 er autorativ" brings the root to 9.4's cursor and order too, and answered by Alf on 2026-12-30: "Jeg ser ikke noen grunn til at det skal være mulig at rot og barn oppfører seg forskjellig her? Burde ikke dette være den samme koden som håndterer markørene?" The root is brought to 9.4 by the child's code in R1228 (its 7k node, landing 3), and needs no version for it: it is the walk's array cursor that no 9.4 client holds.

Whether a 9.4.4 cursor of fewer values is read as its seek was (the missing completion values as nulls under an ascending completion) is untested and is the decision this item owes.


## Open questions

* How a field is marked: a directive argument on `@asConnection`, a directive of its own, or configuration.
* What a mark checks, against what: the order as built before (a stored baseline the build compares to) or only within one schema (a feed's order must be fully stated, no inferred completion).
* What the manual promises for unmarked connections.
* Whether the order-column rules changed between Graphitron 9, the release candidates and today, found by computing each connection's order columns under each and comparing; and whether a pinned baseline per connection (the order columns a release computed, checked by the next) is what keeps them from drifting again.
* What a tagged cursor carries (the choice's name, a fingerprint of its order columns, or both), whether every connection gets it or only marked ones, and what an untagged cursor from an earlier generation means once tags exist.
