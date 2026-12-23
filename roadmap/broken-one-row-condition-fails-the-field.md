---
id: R1294
title: "A condition or routine promising one row that gives several fails the field instead of answering an arbitrary one"
status: Backlog
bucket: bug
priority: 4
theme: codegen-correctness
depends-on: [single-field-over-to-many-path-returns-arbitrary-row]
created: 2026-12-23
last-updated: 2026-12-23
---

# A condition or routine promising one row that gives several fails the field instead of answering an arbitrary one

## Goal

A field that holds one row fails when its path gives it several and only the author's word said it
would not. It never answers with one of them picked by the database. Two kinds of path rest on that
word: one where a `@condition` method is the only thing saying which row, and one that steps into a
table-valued `@routine`, whose result is a set of undeclared size. The catalog can check neither, so
the build accepts both (R1110's rulings 2 and 4); this item is what happens when the word does not
hold.

Today it depends on how the field is read. An inline object or scalar answers whichever row comes
first, silently. The same field with `@splitQuery` fails. A single record behind the store's per-parent
read (`LiftEmitter.scatter`) fails too, since R1274's L19 landing throws `TooManyRowsException` on a
second row in one slot, as a root single's `fetchOptional` already did.

The sakila example has one: `Film.soleActorFirstName` joins `film_actor` by a condition method that
only matches the film, so a film with two actors has two answers, and its test
(`GraphQLQueryTest`) accepts either, `isIn("PENELOPE", "NICK")`.

A child field holding one row over a `@routine` appears to read the same way, the walk's inline read
limiting any single-valued path to one row (`ProjectionUnitRenderer`, the `Arity.SINGLE` arm). That is
read in the code, not run: no fixture has the shape.

Ruled (Filip, 2026-12-23): the field fails, everywhere, a routine's included.

## Open for Spec

* **When.** The store's emitters refuse a conditioned path today (`ProjectionEmitter.pairsOnly`, and
  `singleChild` for an object field carrying its own `@condition`), so the generator being retired
  answers these reads and gets no fix. This belongs to the landings that teach the store's emitters
  those paths. R1274's landing 7i replaces the `@splitQuery` reader and should keep it failing.
* **How, for one field.** Failing the field and not its siblings is the aim. Dropping the limit from a
  scalar subselect makes PostgreSQL fail the whole statement, so an inline read needs another shape:
  fetching up to two rows as a multiset and failing the field on the second is one. A read that fails
  today fails its whole batch, so failing at all is not enough there either.
* **Which reads.** Only those the catalog cannot prove to-one, read off the path-level reach
  R1228's node L19 stores; a proven read keeps its statement.
* **The manual.** R1110 writes into `reference.adoc` that a condition or a routine giving two rows may
  answer either or fail, depending on how the field is read. That sentence changes here.
