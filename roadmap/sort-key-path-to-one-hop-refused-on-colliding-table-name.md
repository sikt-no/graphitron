---
id: R1238
title: "A sort key path: over a to-one key is refused as to-many when the target table name exists in another schema"
status: In Review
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

A hop (one foreign-key join of the path) carries its target table as a `TableRef`, graphitron's resolved handle on one generated jOOQ table. A hop synthesised from a foreign key holds the target's bare SQL name in `tableName`, while its `tableClassName` names the one generated class and so the one schema. `OrderByResolver.fansOut` asks whether the hop's target-side columns cover a candidate key (the primary key or a unique key) of the target, through `MatchedKeys.firstCovered`, and `MatchedKeys.candidates` looks the keys up with `JooqCatalog.candidateKeys(String)` on the bare name. `JooqCatalog.findTable` resolves a bare name present in two schemas to `TableResolution.Ambiguous`, `asEntry()` turns that into empty, the key list is empty, and the hop is reported as to-many. A failed lookup is reported as a cardinality fact.

The landing-column lookup right after the hop loop in `OrderByResolver.resolveSortKeyPath` (`ctx.catalog.findColumn(landing.tableName(), colName)`) takes the same bare-name route, and fails next, as "is not a column of", once the hop passes.

This is one more site of the bug class the changelog calls the schema-qualified `@table` class (R396, R440, R441, R442, R422, R444, R445): a consumer holding an identity-resolved `TableRef` collapses it to a bare name and re-resolves the name through the catalog. Each earlier site was fixed by consuming the carried identity instead, and the tools exist: `TableRef.column(String)` (R444), whose javadoc names this case, and the table-scoped `JooqCatalog.candidateKeys(Table<?>)`.

The store states the `{key:}` hop correctly. `graphitron_order_sort_key_hop` (the occurrence-orderings stage) holds schema-qualified `to_schema`/`to_table` and takes `to_one` from `sql_referential_constraint_reach`, which the reporter found states `TRUE` for this key, and the build reads the store's refusals before it classifies. So for a `{key:}` element the walk's refusal is a duplicate the author never needs. It is not a duplicate for a `{table:}` element: the hop rule writes no hop for an element naming a table and no key ("until its key is inferred at the element", R876's open node "A sort key's table element infers its key at the element"), so for `{table: "film_actor"}` the walk's `fansOut` is the only thing that refuses a to-many path. The check stays; it reads the right table.

## Implementation

- **`JooqCatalog`**: add a lookup from a `TableRef` to its catalog entry by class identity, matching `TableEntry.tableClassName()` against `TableRef.tableClassName()` across every schema (the string form of `findTableByClass`, which needs the loaded `Class`). Empty only when no generated table has that class name.
- **`MatchedKeys.candidates`**: resolve the table through that lookup and enumerate with `candidateKeys(Table<?>)`, keeping the signature, so `firstCovered` and every caller (`OrderByResolver.fansOut`, `UpdateRowsWalker`, `DeleteRowsWalker`) consume the ref's identity. An identity miss is not a keyless table and must not read as one: it throws `IllegalStateException` naming the class, since every `TableRef` classification holds was built from the catalog and a miss is a generator bug. The class javadoc stops pointing at `JooqCatalog#candidateKeys(String)`, as does `UpdateRowsWalker`'s.
- **`OrderByResolver.resolveSortKeyPath`**: the landing column resolves through `landing.column(colName)`, which yields the `ColumnRef` the code now assembles by hand from a `ColumnEntry`. An empty answer keeps today's "sort column '...' is not a column of '...'" refusal, now pinned to the right schema.
- **Messages**: the walk's to-many refusal, `conditionRefusal` and the routine-result refusal stop advising `method:`, which the store refuses (`SORT_KEY_METHOD`). Each gives the remedy `docs/manual/reference/directives/order.adoc` already states, a view or a jOOQ computed column on the field's table named with `name:`; the to-many message keeps its second remedy, a view with a unique key on the parent's id and a jOOQ synthetic foreign key.
- **Walker unit tests**: `UpdateRowsWalkerTest` and `DeleteRowsWalkerTest` build `TableRef`s by hand with the placeholder class `fixture.T`, which the identity lookup cannot find. Their `table(...)` builders and inline refs move to catalog-built refs (`findTable(name).asEntry().orElseThrow().toTableRef(name)`), as R440 moved its fabricated source onto the catalog; no bare-name fallback is added to make a placeholder resolve.

No user-documentation change: `order.adoc` states the rule this restores. It names `SORT_KEY_PATH_TO_MANY` for every to-many hop, while for a `{table:}` element the refusal is still the walk's, without that code; this is left as is deliberately, and closes when R876's table-element node stores that hop.

## Tests

- **Execution, the regression.** The defect is a false positive of the walk, so its test has to reach the walk; a fact document cannot, because the store already answers correctly. In `graphitron-sakila-example`'s `multischema.graphqls`, a `Note @table(name: "multischema_a.note")` type and a root list ordered by its event's name, `@defaultOrder(fields: [{name: "name", path: [{key: "multischema_a.note_event_fk"}]}])`. The target, `event`, exists in both `multischema_a` and `multischema_b`, so the generator refuses the schema today and the build fails (red before green). Seed `init.sql` (data only, no DDL) with a second `multischema_a.event` and `multischema_a.note` pair whose event name sorts before `launch-a`, and assert in `MultiSchemaQueryTest` that the notes come back in event-name order, not id order. Adjust any multischema test whose expected rows the new seed changes. This also covers the compilation tier for the emitted path order.
- **Fact document.** Beside `defects/sort-key-path-refusals.graphqls`, a near-miss document over the same collision, claiming the `graphitron_order_sort_key_hop` row (`note_event_fk`, `FORWARD`, `to_schema` `multischema_a`, `to_table` `event`, `to_one` `TRUE`) and no `SORT_KEY_PATH_TO_MANY` or `SORT_KEY_COLUMN_OFF_PATH`. It pins that the store keeps getting this right when the walk is gone. `docs/architecture/how-to/testing.adoc` § "What a test is built out of" governs the folder; if `defects/` reads wrong for a document asserting an absence, `scenarios/` beside `name-matched-key-across-schemas.graphqls`.
- **Unit.** In `JooqCatalogMultiSchemaTest`: the new class-identity lookup finds `multischema_a.event` and `multischema_b.event` as two entries from refs carrying the same bare name; `MatchedKeys.candidates` on each returns that table's own primary key; a ref whose class names no generated table throws.
- **Messages.** `SortKeyOrderPipelineTest`'s `.contains("method:")` assertions change to the new remedy. That family retires with the walk and takes no new cases, so the regression lives in the execution test above, not there.

## Implementation notes

Shipped at `9a4dbf837`, as planned, with these specifics and deviations for the reviewer:

- The class-identity lookup is `JooqCatalog.findTable(TableRef)`, an overload beside `findTable(String)` and `findTable(schema, table)`: the parameter type is what keeps a caller holding a ref off the bare-name route. `MatchedKeys.candidates` throws on a miss, pinned in `JooqCatalogMultiSchemaTest`.
- The walker tests build the walked table from the catalog. The decode helper's node table (`HelperRef.Decode`'s table, which the walkers carry and never resolve) stays a hand-built placeholder, `DECODED_NODE_TABLE`; no fallback was added for it.
- The fact document went to `scenarios/sort-key-path-to-one-across-schemas.graphqls`, not `defects/`: it stores no defect and generates, which is the `scenarios` claim. It pins the hop row and asserts with `@assertEmpty` that no `SORT_KEY_PATH_TO_MANY` or `SORT_KEY_COLUMN_OFF_PATH` is stored.
- The new seed (`multischema_a.event` 11 `kickoff-a`, `multischema_a.note` 201) changed three existing expectations: `MultiSchemaQueryTest.eventsResolveAgainstQualifiedSchemaASegment`, `BuiltInScalarRegistrationExecutionTest` (`eventsA` totals 2), and `OrderMethodEmitterTest.twoTablesOfOneNameInTwoSchemasAreEachReadThroughTheirOwnSchemasUnit`.
- Red before green for the execution test was not re-run on the pre-fix tree; the unit case on `MatchedKeys.candidates` is the one that read empty for both `event` refs before the fix.

The architect, consulted before handover, raised no change. It agreed with the overload and with the decode placeholder, and placed the deferred ruling ("a `TableRef` is never re-resolved by bare name") in `development-principles.adoc` § "The capture boundary is a containment invariant", for Alf and Filip. One note for the walk's retirement under R1228 and R876: `findTable(TableRef)`'s only caller is `MatchedKeys`, whose only callers are walk-side (`OrderByResolver.fansOut` and the two row walkers), so the method belongs in that sweep's deletion set.

## Out of scope

- The other `catalog.<lookup>(ref.tableName(), ...)` sites in `graphitron` and `graphitron-model` main (about nineteen at filing). The two other bare-name `candidateKeys(String)` callers, `OrderByResolver.rowIdentity` and `TypeBuilder`'s detail-table key, read an author-written `@table(name:)` that classified and so cannot be ambiguous. A sweep, or a ruling that a `TableRef` is never re-resolved by bare name, is a follow-up; the architect places such a ruling, if Alf and Filip want one, in `development-principles.adoc` § "The capture boundary is a containment invariant".
- Deleting the walk's sort-key refusals, `resolveSortKeyMethod` and `OrderBySpec.SortKey.Method`, which no real build reaches. They go with the walk under R1228 and R876, not here: R1228's "Flips in flight" holds that no node adds in an area with an open subtract, and this item adds nothing.
- The issue's note that a jOOQ computed sort column fails at run time with `42703`, the list fetchers not selecting the sort field. It is a separate defect; the reporter was asked to file it.

## Other solutions we've considered

- **The walk stops judging cardinality**, deleting `fansOut` and leaving the store's `to_one` as the one judgment. Rejected because the store writes no hop for a `{table:}` element yet, so the deletion would let a to-many `{table:}` path reach `ORDER BY` silently, which `SortKeyOrderPipelineTest`'s two `{table: "film_actor"}` cases pin. The walk's check goes when R876 stores that hop, or with the walk.
- **An identity miss returns an empty key list**, as today. Rejected: that is the shape of this bug, a lookup failure read as a cardinality. A sealed outcome threaded to the three callers was weighed against the throw and judged unearned, since no catalog-built ref can miss.
