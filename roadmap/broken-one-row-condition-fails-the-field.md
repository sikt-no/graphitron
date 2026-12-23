---
id: R1294
title: "A condition promising one row that matches several fails the field instead of answering an arbitrary one"
status: Backlog
bucket: bug
priority: 4
theme: codegen-correctness
depends-on: [single-field-over-to-many-path-returns-arbitrary-row]
created: 2026-12-23
last-updated: 2026-12-23
---

# A condition promising one row that matches several fails the field instead of answering an arbitrary one

## Goal

A field that holds one row, reached along a path where a `@condition` method is the only thing saying
which row, fails when that method lets several rows through. It never answers with one of them picked
by the database. The catalog cannot check such a condition, so the build takes it at the author's word
(R1110's ruling 2); this item is what happens when the word does not hold.

Today it depends on how the field is read. An inline object or scalar answers whichever row comes
first, silently. The same field with `@splitQuery` fails. A single record behind the store's per-parent
read (`LiftEmitter.scatter`) keeps the last row fetched, silently.

The sakila example has one: `Film.soleActorFirstName` joins `film_actor` by a condition method that
only matches the film, so a film with two actors has two answers, and its test
(`GraphQLQueryTest`) accepts either, `isIn("PENELOPE", "NICK")`.

Ruled (Filip, 2026-12-23): the field fails, everywhere.

## Open for Spec

* **When.** The store's emitters refuse a conditioned path today (`ProjectionEmitter.pairsOnly`, and
  `singleChild` for an object field carrying its own `@condition`), so the generator being retired
  answers these reads and gets no fix. This belongs to the landings that teach the store's emitters
  those paths. R1274's landing 7i replaces the `@splitQuery` reader and should keep it failing.
* **How, for one field.** Failing the field and not its siblings is the aim. Dropping the limit from a
  scalar subselect makes PostgreSQL fail the whole statement, so an inline read needs another shape:
  fetching up to two rows as a multiset and failing the field on the second is one.
* **Which reads.** Only those the catalog cannot prove to-one, read off the path-level reach R1110's
  first landing stores; a proven read keeps its statement.
* **The manual.** R1110 writes into `reference.adoc` that a condition matching two rows may answer
  either. That sentence changes here.
