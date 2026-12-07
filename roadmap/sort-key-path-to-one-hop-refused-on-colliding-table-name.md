---
id: R1238
title: "A sort key path: over a to-one key is refused as to-many when the target table name exists in another schema"
status: Backlog
bucket: bug
priority: 3
theme: codegen-correctness
depends-on: []
created: 2026-12-07
last-updated: 2026-12-07
---

# A sort key path: over a to-one key is refused as to-many when the target table name exists in another schema

## Goal

A `@defaultOrder` or `@order` sort key that sorts by a column on another table, reached through `path:` over a foreign key that points at that table's primary key, is accepted, and the list sorts by that column. Today graphitron refuses such a path as to-many when another schema in the catalog has a table with the same unqualified name, and the refusal's only advice, `method:`, is itself refused (`SORT_KEY_METHOD`). Reported in [GitHub issue 594](https://github.com/sikt-no/graphitron/issues/594), where FS-plattform's opptak subgraph has both `opptak_v2.utdanningsbakgrunn_type` and `soknad_v2.utdanningsbakgrunn_type`, and works around it by moving the type onto a view.

The reporter's minimal shape (derived from the real schema, not yet run on its own):

```sql
CREATE TABLE a.parent_type (kode text PRIMARY KEY, rekkefolge int NOT NULL);
CREATE TABLE b.parent_type (kode text PRIMARY KEY);   -- same table name, other schema
CREATE TABLE a.child (
  kode text NOT NULL, id int NOT NULL,
  PRIMARY KEY (kode, id),
  CONSTRAINT child_type_fk FOREIGN KEY (kode) REFERENCES a.parent_type (kode)
);
```

```graphql
type Child @table(name: "a.child") { id: Int }

type Query {
  children: [Child!]
    @defaultOrder(fields: [{name: "REKKEFOLGE", path: [{key: "a.child__child_type_fk"}]}, {name: "KODE"}])
}
```

Expected: accepted, ordered by `a.parent_type.rekkefolge`. Today: `hop 1 of the path: ... via FK 'child_type_fk' is to-many`.

## Cause

A hop (one foreign-key join of the path) carries its target table as a `TableRef` (graphitron's resolved handle on a jOOQ table) whose `tableName` is the bare SQL name, while its `tableClassName` pins the one generated jOOQ class and so the one schema. `OrderByResolver.fansOut` asks whether the hop's target-side columns cover a candidate key of the target through `MatchedKeys.firstCovered`, which calls `JooqCatalog.candidateKeys(String)` with that bare name. `JooqCatalog.findTable` resolves a bare name present in two schemas to `TableResolution.Ambiguous`, `asEntry()` turns that into empty, the key list is empty, and the hop is reported as to-many. A failed lookup is reported as a cardinality fact.

The landing-column lookup in `OrderByResolver` right after the hop loop (`ctx.catalog.findColumn(landing.tableName(), colName)`) takes the same bare-name route and would fail next, as "not a column of", once the hop passes.

The store already answers the question correctly. `graphitron_order_sort_key_hop` (occurrence-orderings stage) carries schema-qualified `to_schema`/`to_table` and takes `to_one` from `sql_referential_constraint_reach`, which the reporter confirms states `to_one = TRUE` for this key; the store's own `SORT_KEY_PATH_TO_MANY` arm in `graphitron_occurrence_sort_key_path_entry_defect_rule.sql` reads it. The refusal the user sees is the Java resolver's duplicate of that check.

## Direction for Spec

Two shapes, to be settled with the `principles-architect` consulted at pickup:

- **Retire the duplicate.** The store's `SORT_KEY_PATH_TO_MANY` is the refusal; `OrderByResolver`'s to-many and landing-column checks go, or read the store's hop and landing rows instead of re-deriving them from the catalog. This is the direction the rest of the ordering work is moving (the emitter already reads `graphitron_order_sort_key_hop` in `OrderMethodQuery`), and it removes the bug class rather than one instance. Check what R1228 has in flight around `OrderByResolver` first.
- **Identity-resolve in place.** `MatchedKeys.candidates` resolves the table through `TableRef.tableClassName` (the class-keyed `JooqCatalog.findTableByClass`) and calls `JooqCatalog.candidateKeys(Table<?>)`, whose javadoc exists to avoid the ambiguous SQL-name lookup; the landing column resolves through `TableRef.column`, whose javadoc names exactly this case. This also covers `UpdateRowsWalker` and `DeleteRowsWalker`, which share `MatchedKeys`, though their tables come from `@table(name:)` and only hit the ambiguity when an author writes a bare colliding name.

Either way:

- The to-many message stops recommending `method:`; it points at a view, as the `SORT_KEY_METHOD` guidance does.
- Where an ambiguous lookup is still reachable, it is reported as ambiguous, not as a cardinality.

## Tests

A fact document carrying two schemas with a colliding table name and a sort key path over a to-one key into one of them, claiming no `SORT_KEY_PATH_TO_MANY` and a sort-key hop with `to_one`; a pipeline or execution case showing the list ordered by the landed column. `testing.adoc` names where the document goes; the multischema fixtures (`multischema_a` / `multischema_b`) may already supply the collision.

## Out of scope

The other `catalog.<lookup>(ref.tableName(), ...)` call sites in `graphitron` and `graphitron-model` main sources (about nineteen at filing: `findColumn`, `candidateKeys`, `columnJavaNamesOf`, `findForeignKeysBetweenTables` and others) share the shape. A sweep of them, or a decision that a `TableRef` never re-resolves by bare name, is a follow-up; this item fixes the ordering path the issue reports. The issue's separate note, that a jOOQ computed sort column fails at run time with `42703` because the list fetchers do not project it, is also not this item.
