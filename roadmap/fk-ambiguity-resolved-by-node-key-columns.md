---
id: R1107
title: "Two foreign keys to a node type resolve to the one whose referenced columns are the node key"
status: Spec
bucket: feature
priority: 5
theme: nodeid
depends-on: []
created: 2026-10-27
last-updated: 2026-12-03
---

# Two foreign keys to a node type resolve to the one whose referenced columns are the node key

## Goal

Some tables have two foreign keys to a node type's table: one onto the columns that identify the node, and one onto some other unique constraint. A field or `@nodeId` crossing between two such tables no longer needs a written `@reference` or `@referenceFor`. Where several foreign keys join the two tables and exactly one of them references a node's key, graphitron rides that one. A node's key is its `@node(keyColumns:)`, else its primary key. This holds for an object field in either direction and for an input or argument `@nodeId(typeName:)` alike. Where none or several of the keys reference a node's key, today's "multiple foreign keys found" error stands.

The shape is the one in [GitHub issue 556](https://github.com/sikt-no/graphitron/issues/556). `organisasjon` is a node keyed on `organisasjonskode`, and the application table `app` has two foreign keys to it:

```sql
CONSTRAINT fk_app_organisasjon FOREIGN KEY (organisasjonskode)
    REFERENCES organisasjon (organisasjonskode);                 -- the primary key, the node's key
CONSTRAINT fk_app_eier_er_syntetisk FOREIGN KEY (organisasjonskode, er_syntetisk)
    REFERENCES organisasjon (organisasjonskode, er_syntetisk);   -- a unique constraint
```

The second key exists only to keep a denormalised column in step with its owner and was never meant as a navigation path. When this item lands, both of these build with no `@reference`, each over `fk_app_organisasjon`:

```graphql
type App @table(name: "app") { organisasjon: Organisasjon }
input AppFilter { organisasjoner: [ID!] @nodeId(typeName: "Organisasjon") }
```

The reverse field `Organisasjon.apps: [App]` builds over the same key. Today the reporter writes `@reference(path: [{key: "app__fk_app_organisasjon"}])` on the field and one `@referenceFor` per participant type on the filter.

## The rule

Terms used below:

- *Inferred path*: the join graphitron works out when the author writes no path.
- *Node key*: the columns a node type's id encodes. `graphitron_node_keycolumn` already holds them per node type.
- *The store*: the fact store, the database a build captures a schema into and derives the generated code from. A defect row it holds stops the build.
- *The walk*: the older classifier (`BuildContext`, `NodeIdLeafResolver`). It still classifies every field of a graph the store accepts, and its refusals reach the author as validation errors.

Today, between two different tables, inference rides exactly one foreign key in either direction, and none or several is an error. The rule after this item:

1. Exactly one foreign key joins the two tables: it is ridden, as today.
2. Several join them, and exactly one references a *node key constraint*: that one is ridden. A node key constraint is the primary key or unique constraint of a table whose columns are exactly the key columns of a node type bound to that table, compared as a set. Since a foreign key always references one such constraint (`sql_referential_constraint.referenced_constraint_name`), "references the node's key" is a join on that name, not a column comparison.
3. Otherwise none is ridden, and the existing defects and messages stand unchanged: `ROUTE_AMBIGUOUS` and `NO_ROUTE_TO_TARGET` for an output field, `NODE_ID_LANDS_ON_TABLE` for an argument or input field, and "multiple foreign keys found ..." from the walk.

Scope decisions:

- **Direction is symmetric.** The node key is looked up on whichever table the foreign key references, not on the field's target type. `App.organisasjon` and `Organisasjon.apps` therefore ride the same key, and inference stays "in either direction", as it is today.
- **Node targets only.** A plain `@table` type with no node over its table gets no tie-break, so preferring the primary key there is not part of this rule. The narrow rule can widen later, which only turns errors into builds. Widening first and narrowing later would break schemas that had come to rely on the wider rule. A node whose key comes from the catalog primary key (`column_origin = 'CATALOG_PRIMARY_KEY'`) already gets "prefer the primary key" under this rule.
- **Two nodes over one table.** If two node types are bound to one table with different keys, and the foreign keys reference one key each, both count as node-key references and the pair stays ambiguous. This is conservative: the rule never picks between two node identities.
- **Self-referencing keys are out.** A table joined to itself keeps today's rules: an output field takes its one self-referencing key, oriented by cardinality, and an argument or input field never infers one. The new relation excludes same-table pairs by a `CHECK`, so the exclusion is stated rather than implicit.
- **Written `{table:}` elements are out.** Where the author writes a path element naming only the target table, that hop still needs exactly one key. The author is already writing the path, and `{key:}` is the way to say which.
- **No author-visible signal for the pick.** The worry recorded at Backlog was that adding a second matching key later turns a building schema into an error. That fragility already applies to every inferred key, and this rule reduces it: adding a key that is not onto a node's key no longer breaks a build. Which rule answered is stored (see `basis` below), so a later LSP overlay showing the inferred key of an unwritten `@reference` reads it rather than re-deriving the pick. `InlayHints`' javadoc already names that overlay as waiting on stored path discovery. It is a separate item, not this one.

**Ruling needed.** R876 § Decided (Alf, 2026-11-06 and 2026-11-07) states that "exactly one key infers", and that `@nodeId(typeName:)` follows the same inference rules as a field. This item keeps output fields and `@nodeId` on one rule, but changes what "the one key" means. Before implementation starts, Alf or Filip confirms the change. The confirmation is committed as a `docs` commit to `docs/architecture/reference/code-generation-triggers.adoc` § Path, the page that owns the inference rule.

## Implementation

The store decides once, and every reader reads the decision. Today the decision is never stored. `Paths` gates on a count of `sql_table_reference.constraints`, and `Steps.inferred` then re-joins every foreign key between the two tables, trusting the count to have been one. The two defect rules count again, and `graphitron_field_first_key_rule.sql` counts a fourth time. With a tie-break, `Steps` would ride both keys unless every one of those sites restated it. The fact-model rule applies: a plain join several rules and readers build on is stored once (`docs/architecture/explanation/fact-model.adoc` § grain), and a derivation gets a relation as soon as a second reader asks for it.

### Store: two new relations

- **`graphitron_node_key_constraint`**, owned by the nodes stage (`derive/NodeKeyColumns` or a rule file under `graphitron/nodes/`), beside `graphitron_node_keycolumn`. Grain: *one row per node type and catalog constraint whose columns are exactly that node's key columns.* Columns: the graph and type name, plus the constraint's `(source_name, table_schema, table_name, constraint_name)`. The primary key is all of them, since duplicate unique constraints over one column set are legal. There is a foreign key to `graphitron_node` and one to `sql_constraint`, both `ON DELETE CASCADE`. The fact is at node grain because a key belongs to a type, not a table, and it is reusable beyond this item. Capture provides everything it needs (`sql_constraint`, `sql_constraint_column`, `graphitron_node_keycolumn`), so it is derived in anchoring and written as a statement, not as code.
- **`graphitron_inferred_key`**, owned by the path-claims stage as a rule file beside `graphitron_field_first_key_rule.sql`, with no CTE (fact-model § grain, Alf 2026-12-02). Grain: *one row per graph and ordered pair of two different tables that inference joins by one foreign key: the key it rides.* Columns:
  - the graph;
  - the from-table and to-table `(source, schema, table)` triples;
  - the constraint's four-part key;
  - `fk_on_from`, which says whether the key is declared on the from-table;
  - `basis IN ('ONLY_KEY', 'NODE_KEY')`, recording which arm of the rule answered (fact-model § Provenance).

  Both orders of a pair get a row, so a reader joins on its own `(start, landing)` without an `OR`. It has a `CHECK` that the two tables differ, and a foreign key to `sql_referential_constraint` with `ON DELETE CASCADE`. The `NODE_KEY` arm joins `sql_referential_constraint.referenced_constraint_name` to `graphitron_node_key_constraint` over nodes bound to the referenced table.

Each relation is declared in `meta_relation` with its owner, and its read edges in `meta_gatherer_dependency`. It is marked and swept the way its stage's other rules are, through `RuleText` stage, prune and merge. Check the stage roster (`StageRosterGateTest`) to confirm the nodes stage runs before path-claims. If it does not, the reader is wrong, not the order. Both tables get a `COMMENT ON TABLE` whose grain sentence uses the sakila fixture below as its example.

### Store: readers switch from counting to reading

- `graphitron/path-claims/graphitron_field_first_key_rule.sql`: the different-table branch of the `inferred` CTE stops joining `sql_referential_constraint` and grouping `HAVING COUNT(*) = 1`, and joins `graphitron_inferred_key` instead. The same-table branch, a table's one self-referencing key, keeps its count. The CTEs already in the file are R876's to dissolve; this edit removes one join from one and adds none.
- `derive/Paths`: in `candidates`, `foreignKeys(n).eq(1)` becomes an `exists` on `graphitron_inferred_key` for `(start, landing)`, and `nodeKeys(n, nt).eq(1)` becomes one for `(start, node table)`. `foreignKeys` and `nodeKeys` are deleted, and `selfKeys` stays. Update the class javadoc's account of when a path is `INFERRED`.
- `derive/Steps.inferred`: the different-table step reads its key, and its `fk_on_from`, from `graphitron_inferred_key` rather than re-joining every key between the two tables. The self-referencing case keeps its join, since `Paths` admits it only where there is exactly one.
- `occurrence-depth-defects/graphitron_occurrence_need_entry_defect_rule.sql`: a different-table need with a `graphitron_inferred_key` row raises no defect. The `routes` count stays, because the `ROUTE_AMBIGUOUS` message names how many keys there are.
- `occurrence-builds/graphitron_occurrence_node_id_landing_entry_defect_rule.sql`: the `sql_table_reference` sum `<> 1` becomes `NOT EXISTS` on `graphitron_inferred_key` for `(path target, node table)`.

### The walk reads the store's pick

The walk must not refuse what the store accepts, or the author still sees "multiple foreign keys found". It is not given a tie-break of its own. As with `rowTenants` and `foreignNodeIds` (`BuildContext` fields set in `GraphitronSchemaBuilder.buildBundle`), the walk is handed the store's stated answer: the `NODE_KEY` rows of `graphitron_inferred_key` for the graph, read by a small query beside the one that supplies `foreignNodeIds` and keyed by ordered table pair to the foreign key. The map is empty where the build was handed no store, which leaves the walk as it is today. Three walk sites consult it only on their several-keys branch, and keep their counts otherwise:

- `BuildContext.parsePath`, the element-less different-table arm (`fks.size() == 1` else `fkCountMessage`);
- `BuildContext.resolveRecordFkTargetColumns`, the deduced arm (`directional.size() != 1`);
- `NodeIdLeafResolver.resolveFkJoinPath`, the `Route.AutoDiscover` arm (`between.size() != 1`). This is where the issue's message comes from.

This is interim by construction. R876's node "The classifier reads its routes from the store, the @nodeId filter first" deletes `resolveFkJoinPath` and its siblings, and the lookup goes with them. R282 (Spec) edits the message on `resolveRecordFkTargetColumns`' failure arm. The two items touch neighbouring lines, so whichever lands second rebases.

### Dead code

`JooqCatalog.findOutgoingFkToTable` and its sealed result `JooqCatalog.OutgoingFkLookup` have no caller in main sources. Only `JooqCatalogIdRefTest` reaches them, and two javadoc links point at them (`BuildContext.resolveRecordFkTargetColumns`, `JooqCatalog`'s own). They are deleted with their test cases, and the links are repointed at `JooqCatalog.findForeignKeysBetweenTables`.

### Fixture

Add two tables to the `nodeidfixture` schema in `graphitron-sakila-db/src/main/resources/init.sql`, mirroring the issue:

```sql
CREATE TABLE nodeidfixture.org_owner (
    org_code  varchar(50) PRIMARY KEY,
    synthetic boolean     NOT NULL,
    CONSTRAINT org_owner_code_synthetic_key UNIQUE (org_code, synthetic)
);

CREATE TABLE nodeidfixture.org_app (
    app_id    varchar(50) PRIMARY KEY,
    org_code  varchar(50) NOT NULL,
    synthetic boolean     NOT NULL,
    CONSTRAINT org_app_org_fkey FOREIGN KEY (org_code)
        REFERENCES nodeidfixture.org_owner (org_code),
    CONSTRAINT org_app_org_synthetic_fkey FOREIGN KEY (org_code, synthetic)
        REFERENCES nodeidfixture.org_owner (org_code, synthetic)
);
```

Seed a few rows for the execution case. Because `org_code` is the primary key, both keys reach the same owner row, so query results cannot tell which key was ridden. The fact documents and the generated join can.

## User documentation (first-client check)

`docs/manual/reference/directives/reference.adoc` § Path rules, the "Inferred between two tables" item becomes:

> *Inferred between two tables.* Between two different tables the path is inferred over their one foreign key, in either direction. Where several join them and exactly one references the key of a node over its table (the node's `keyColumns`, else its primary key), the path is inferred over that one. A key kept for another purpose, such as one that keeps a denormalised column in step with its owner, then needs no `@reference`. With none or several such keys, write the path. From the table a `@routine` returns, it is inferred over the target's primary key, its columns matched by name.

The `@nodeId(typeName:)` item in the same section ("inferred as between two output types, over exactly one foreign key") is changed to point at the item above rather than restating it. The same section's prose at "When exactly one foreign key exists between two tables" and "Multiple-FK cases must declare the path explicitly: the generator does not guess" gets one sentence naming the node-key exception. `docs/manual/reference/diagnostics-glossary.adoc`'s `ROUTE_AMBIGUOUS` and `NODE_ID_LANDS_ON_TABLE` entries say "several foreign keys, none or more than one of them onto a node's key". `docs/architecture/reference/code-generation-triggers.adoc` § Path (the `INFERRED` row) and § "Paths on arguments and input fields" state the rule as above.

## Tests

- **Fact documents** under `graphitron-model/src/test/resources/facts/scenarios/`, checked by `FactExpectationTest`:
  - A document with `type OrgOwner @table(name: "org_owner") @node` and `type OrgApp @table(name: "org_app")`, carrying `OrgApp.owner: OrgOwner`, `OrgOwner.apps: [OrgApp]` and a query filter argument `owners: [ID!] @nodeId(typeName: "OrgOwner")` on a field returning `[OrgApp]`. It asserts:
    - `graphitron_node_key_constraint` holds `OrgOwner` on `org_owner_pkey`;
    - `graphitron_inferred_key` holds both orders of `(org_app, org_owner)` on `org_app_org_fkey` with `basis = NODE_KEY`;
    - `graphitron_field_first_key` holds both fields as `INFERRED` on that key;
    - `graphitron_join_path_step_inferred_key` holds the filter's step on that key;
    - the document has no entry defect.
  - The minimal pair: the same tables with `@node(keyColumns: ["org_code", "synthetic"])`. It rides `org_app_org_synthetic_fkey`, which shows that the rule follows the node's declared key and not the primary key.
  - The narrow rule's guard: `OrgOwner` as a plain `@table` with no `@node`. `OrgApp.owner` is `ROUTE_AMBIGUOUS`, with no `graphitron_inferred_key` row for the pair.
  - The several-match guard: sakila's `film` to `language`, whose two keys (`language_id`, `original_language_id`) both reference `language_pkey`. It stays `ROUTE_AMBIGUOUS` and `NODE_ID_LANDS_ON_TABLE`. Add the `graphitron_inferred_key` absence to an existing document that already declares `Language` as a node, rather than writing a new one.
- **Walk**: a pipeline-tier test in `graphitron` that builds the first document's schema and asserts no validation error, and that the filter's route and the field's join ride `org_app_org_fkey`. `NodeIdParticipantRoutePipelineTest` (film and language, refused) stays green unchanged. It is the walk-side guard that two node-key matches still refuse.
- **Execution**: a sakila-example case querying `OrgApp.owner` and filtering by owner id over the seeded rows, so the generated SQL compiles at release 17 and runs.
- **Dead code**: `JooqCatalogIdRefTest`'s `findOutgoingFkToTable_*` cases go with the method.

## Retired vocabulary

- `JooqCatalog.findOutgoingFkToTable`
- `JooqCatalog.OutgoingFkLookup` (`Unique`, `Ambiguous`, `NoneInDirection`)
- `Paths.foreignKeys`, `Paths.nodeKeys`

## Other solutions we've considered

- **A tie-break helper in each counting site, in both the store and the walk.** This is nine edits restating one rule, and the store's `Paths` and `Steps` would still have to agree on which key without either one storing it. Rejected for the drift it invites.
- **Keying the tie-break on the field's target type rather than the referenced table's nodes.** It is finer, and it would separate two node types over one table. But it makes the rule one-directional: `App.organisasjon` would resolve while `Organisasjon.apps` would not, because the target there is `App`. It also needs a type at every need's start, which nested needs do not have. The table-side lookup is symmetric, and it is conservative where two nodes share a table.
- **Widening to plain `@table` targets, preferring the primary key.** Deferred, for the reason under "Node targets only": a narrow rule is the reversible one.
