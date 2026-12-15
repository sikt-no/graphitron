---
id: R1267
title: "The faceted connections graphitron generates facets for are a stored fact"
status: In Progress
bucket: architecture
priority: 5
theme: pagination
depends-on: [faceted-child-and-table-interface-connections]
created: 2026-12-14
last-updated: 2026-12-15
---

# The faceted connections graphitron generates facets for are a stored fact

## Goal

The store states once which faceted connections graphitron generates facets for, as a relation of its own, and the facet defect rules read it rather than each spelling the set out. A faceted connection is a connection whose type has a `facets` field: per filter field marked `@asFacet`, it lists how many rows the rest of the filter matches for each value of that field's column. Nothing changes for a schema author: the same connections get facets and the same codes are raised at the same fields. What changes is that the set has one statement, so widening it is one edit in one rule. Lifting `FACETED_ROUTINE_CONNECTION_UNSUPPORTED`, which R1228's faceted-root and batched-child nodes do, is that kind of widening, and it then deletes a defect arm rather than editing three.

Today, of the faceted connections in `facts/defects/faceted-connection-unsupported.graphqls`, four get facets and two are refused:

```graphql
type Store @table(name: "store") {
  customers(filter: CustomerFilter): [Customer!]! @asConnection @splitQuery @defaultOrder(primaryKey: true)  # facets, per store
}
type Query {
  customers(filter: CustomerFilter): [Customer!]! @asConnection @defaultOrder(primaryKey: true)  # facets
  contents(filter: ContentFilter): [Content!]! @asConnection @defaultOrder(primaryKey: true)     # facets, @discriminate interface
  people(filter: PersonFilter): [Person!]! @asConnection        # FACETED_CONNECTION_UNSUPPORTED, a union
  occupants(filter: PersonFilter): [Occupant!]! @asConnection   # FACETED_CONNECTION_UNSUPPORTED, participants on tables of their own
}
```

After this item the store holds a row for `Store.customers`, `Query.customers`, `Query.contents` and `Film.contents`, and none for `Query.people` or `Query.occupants`; the defects are the same.

## Current state

A producer is an occurrence (one place a field is reached in the schema's tree, `graphitron_occurrence`) that runs something and produces a result; a connection producer is one whose result is a connection (`graphitron_occurrence_producer_connection`), faceted where it fills a `facets` field (its `faceted` column).

R1246 placed two rules under `occurrence-depth-defects/`:

- `graphitron_occurrence_facet_carrier_entry_defect_rule.sql`: `FACETED_CONNECTION_UNSUPPORTED` for a faceted producer that is neither generated nor routine-read, and `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` for one read through a `@routine` (a `ROUTINE` producer, or a `graphitron_join_path_step_routine` row for its occurrence).
- `graphitron_occurrence_facet_reference_entry_defect_rule.sql`: `FACET_REFERENCE_WITHOUT_PRIMARY_KEY` and `FACET_REFERENCE_UNDER_CONDITION_OVERRIDE`, raised only at connections whose facets are generated.

The predicate for "facets are generated" is spelled three times across them, once per arm: a `SELECT` producer; at the root of `Query` (`graphql_root_operation`) or a child; no `graphitron_join_path_step_routine` row; no `graphitron_occurrence_participant` recognized by `TABLE`; and an element type with a `graphitron_tabletype` row. The rules stay two because every rule is at most one `UNION` deep, and they repeat the predicate because a rule uses no common table expression. `docs/architecture/explanation/fact-model.adoc` (the common-table-expression paragraph) names the remedy: "A set several arms of one rule read, or several rules re-spell, is a fact more than one reader builds on, stored by the stage that owns it." `graphitron_occurrence_row_element` is the shipped precedent: a set the list element defects of occurrence-depth-defects each judge, stored once by the upstream stage that owns its inputs.

The routine-read condition is spelled twice, inside the carrier rule only, as two single-relation tests (`producer.kind = 'ROUTINE'`, a `graphitron_join_path_step_routine` row). Neither is a fact about facets, and each is already stored, so it is not stored again here.

## Design

**The relation.** `graphitron_occurrence_table_facets`, at the `graph-occurrence` grain, key `(graph_name, coordinate)`. Grain sentence: "A faceted connection-producing occurrence whose facets group the rows of one table, read by a statement graphitron writes: one row per such occurrence." The name says what the row asserts rather than graphitron's verdict on it; this is the shape R876's "A connection's facets are a producer of their own" describes ("Its start is root or child, a child's facets per parent, and its element a table-bound object or `@table` interface"), so it is that node's first piece rather than something the node later renames. It is membership only: no column saying which of several sets a producer is in, and no element table, since the one reader that needs the table (the primary-key arm) reaches it at the grain it already has.

Columns: `graph_name`, `coordinate`, and `faceted BOOLEAN NOT NULL` with `CHECK (faceted)`. The foreign key `(graph_name, coordinate, faceted)` references `graphitron_occurrence_producer_connection`, which gains `UNIQUE (graph_name, coordinate, faceted)`, `ON DELETE CASCADE`. That pin makes a row under an unfaceted connection unwritable, the way `producer_connection.shape` is pinned to `producer_result`.

**The owner.** occurrence-depths, staged after the depth loop beside `graphitron_occurrence_lift` and `graphitron_occurrence_reader`, from `occurrence-depths/graphitron_occurrence_table_facets_rule.sql`. Its only input no earlier stage writes is `graphitron_join_path_step_routine`, which the loop writes, and it is a per-producer fact over every depth's paths, as the lift is. It is a model fact rather than a defect-shaped intermediate, so occurrence-depth-defects is not its home.

The rule body is today's predicate, once: from `graphitron_occurrence_producer_connection` where `faceted`, joined to its producer, occurrence, field and `graphitron_field_target`; `kind = 'SELECT'`; `start = 'CHILD'` or the field's type is the `QUERY` root operation; the target type has a `graphitron_tabletype` row; no `graphitron_occurrence_participant` row recognized by `TABLE`; no `graphitron_join_path_step_routine` row.

**The readers.**

- Carrier rule, arm 1 (`FACETED_CONNECTION_UNSUPPORTED`): faceted, `kind <> 'ROUTINE'`, no step-routine row, and no `graphitron_occurrence_table_facets` row. It no longer reads `graphitron_field_target`, `graphql_root_operation`, `graphitron_tabletype` or `graphitron_occurrence_participant`. Arm 2 (`FACETED_ROUTINE_CONNECTION_UNSUPPORTED`) is unchanged.
- Reference rule, both arms: join `graphitron_occurrence_table_facets` on the facet's coordinate in place of the producer, root-operation, step-routine, participant and tabletype tests. The primary-key arm keeps reaching the element's table through `graphitron_field_target` and `graphitron_tabletype`, now a join the relation guarantees has a row; the override arm drops its field and field-target joins.
- Header comments on both rules, and on the new rule, are rewritten to name the relation instead of describing the set, and the carrier rule's comment says routine-read is its two stored tests.

**Declarations.** In `graphitron-model.sql`: the table with its comments (the table comment equal to grain sentence plus example, as gated); the `UNIQUE` on `graphitron_occurrence_producer_connection`; `meta_stage_write` row `('occurrence-depths', 'graphitron_occurrence_table_facets')`; `meta_relation` row with grain `graph-occurrence`, owner `graphitron`, and a rationale naming the three readers it replaces; `meta_stage_dependency` row `('occurrence-depths', 'occurrence-participants')`, which the rule's participant test needs and the roster does not yet declare (the dependency gate says whether anything else is missing). `OccurrenceDepths.derive` stages the rule after the reader, with `RuleText.stage` (which is the mark and sweep), and its class javadoc's "After the last depth" paragraph names it. `RelationRegistrationGateTest` registers the relation as `DERIVED`.

**Out of scope, and why.**

- `FACET_REFERENCE_OVER_ROUTINE_UNSUPPORTED` (occurrence-producers, `graphitron_occurrence_facet_entry_defect_rule.sql`) reads `kind = 'ROUTINE'` alone. It runs two stages upstream of the relation and judges a routine result's missing primary key, not which connections get facets, so it stays.
- `FacetsQuery` keeps reading every faceted producer; a refused one stops the build before it runs. R1228's "A faceted root connection is rendered from its own query" reshapes that query rather than reading it as it stands, so the reshaped query starts from `graphitron_occurrence_table_facets`; this item adds that sentence to the R1228 node. `RootQuery`'s generator-bug guard on a faceted routine connection goes with the same node.
- The routine lift itself. Whether R1228 lifts it by widening this relation's rule or by a sibling relation for facets grouped over a call is that node's decision; either way the carrier rule's arm 2 is deleted and arm 1 reads stored sets only.

## Tests

The existing fact documents pin the defects and stay green unchanged: `facts/defects/faceted-connection-unsupported.graphqls`, `faceted-routine-child-connection.graphqls`, `root-routine-read.graphqls`, `facet-reference-without-primary-key.graphqls`, `facet-reference-under-condition-override.graphqls`, and `facts/scenarios/faceted-child-and-interface-connection.graphqls`. They are the evidence that nothing author-visible moved.

New claims pin the relation's membership:

- `faceted-connection-unsupported.graphqls`: `@expectEquals(relation: "graphitron_occurrence_table_facets", rows: ...)` naming exactly `Film.contents`, `Query.contents`, `Query.customers`, `Store.customers`; the two refused fields are absent by the equality.
- `faceted-child-and-interface-connection.graphqls`: `@expectEquals` naming its four producers, which adds the nested `Store.summary.customers`.
- `faceted-routine-child-connection.graphqls` and `root-routine-read.graphqls`: `@assertAbsent` on the relation for each routine-read faceted field, so a routine-read producer is pinned out of the set by the store and not only by its code.

## Roadmap entries

- R1228, node "A faceted root connection is rendered from its own query": one sentence saying its query starts from `graphitron_occurrence_table_facets`, and that lifting `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` is a change to that relation's rule (or a sibling relation) plus deleting the carrier rule's routine arm.
- R876, node "A connection's facets are a producer of their own": one sentence naming the relation as the per-connection statement of its start and element.

## Other solutions we've considered

- **One row per faceted producer with a column saying which set it is in** (generated, routine-read, refused). A refused row states `FACETED_CONNECTION_UNSUPPORTED` a second time outside the defect relation (`defects-as-facts.adoc`, "One relation and one verdict"); routine-read is already two stored facts with nothing to do with facets; and the lift would rewrite column values instead of deleting an arm.
- **Carrying the element's table on the row.** Only the primary-key arm reads it, and it is definition-keyed (field, target type, table binding), so storing it per occurrence restates a coarser fact for one reader's convenience. `graphitron_occurrence_binding_table` holds the table per occurrence and could serve the arm instead, but it is one row per occurrence and table, so the arm would first need a claim that an admitted producer has exactly one; not worth it for one arm.
- **Owner occurrence-depth-defects**, beside `graphitron_occurrence_list_element_defect`. That relation is a defect staged before it is raised; this one is a model fact a later emitter reads, so it belongs to the stage that writes its last input.
- **Waiting for R876's facets-producer node.** That node writes the `FACETS` producer rows, which no rule writes today (`graphitron_occurrence_producer_rule.sql` excludes `COUNT` and `FACETS`). This relation is the per-connection statement that node starts from, and nothing here constrains how it writes those rows.
