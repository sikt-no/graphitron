---
id: R1220
title: "@nodeId(typeId:, keyColumns:) encodes another subgraph's node id from the row's own columns"
status: In Review
bucket: feature
priority: 4
theme: nodeid
depends-on: []
created: 2026-11-30
last-updated: 2026-12-01
---

# @nodeId(typeId:, keyColumns:) encodes another subgraph's node id from the row's own columns

## Goal

A field of a `@table` type can hand out the node id another subgraph issues for an entity, built from key columns on its own row, with no type, table or lookup behind it:

```graphql
type BrukerSlettet @table(name: "sakshendelse") {
  slettetId: ID @nodeId(typeId: "20017", keyColumns: ["AKTOR_SUBJEKT_ID"])
}
```

`slettetId` is the id the owning subgraph would issue for the key held in `aktor_subjekt_id`, encoded by the same node-id encoder, and `null` when any key column is `null`.

The need comes from FS's `hendelseslogg` (sikt-no/graphitron#587): it records events, often from the WAL and so detached from any GraphQL API, about entities other subgraphs own, and must tell downstream consumers which entity, known to them by its node id, an event concerns. After the owner has deleted the entity, federation cannot produce its id (the owner has no row to resolve), so the log has to state the id itself. A federation stub (`@node(resolvable: false)`) does not serve: it needs a table behind it, and its id is resolved through the owner. Alf chose a field-level directive over a stub type (2026-11-30).

## Plan

1. **Directive and capture.** `@nodeId` gains `typeId: String` and `keyColumns: [String!]`, used together and mutually exclusive with `typeName:`. `typeName:` names a node this subgraph knows; `typeId:` names one it does not.
   - `typeId` is captured in an entry relation of its own, `graphitron_ast_foreign_node_id_entry` (the application's key, `type_id NOT NULL`), not as a column of `graphitron_ast_node_id_entry`: naming a node this subgraph knows and naming one another subgraph owns are two different assertions (Alf, 2026-12-01). An application writing both forms writes a row in each, and the two claims conflict (`CLAIMS_CONFLICT`).
   - `keyColumns` gets a positional entry relation of its own, `graphitron_ast_foreign_node_id_keycolumn_entry`, shaped as `graphitron_ast_node_keycolumn_entry`: keyed by the element's own written position (a foreign key to `graphql_ast_value_entry`), the application it hangs off, its index and the name as written, with `UNIQUE (application, position)`. It hangs off `graphitron_ast_foreign_node_id_entry` and joins the capture's sweep list ahead of it; `keyColumns:` without `typeId:` has no parent row and is refused off the applied argument. Keying by the written element is what lets `COLUMN_UNRESOLVED` land on the element that is wrong.
2. **The claim decides the form.** `graphitron_binding_claim_rule` turns every `@nodeId` into a `NODE_ID` claim with `named = node_type_ref`, and every inferring arm of the node-id rules keys on `named IS NULL`; left there, the new form would read as a bare `@nodeId` and bind silently as a node parent's own id. So the claim rule draws the new kind, `FOREIGN_NODE_ID`, from the foreign entry in an arm of its own, added to the kind CHECK of `graphitron_occurrence_binding`; the `NODE_ID` arm reads only `graphitron_ast_node_id_entry`, and the skip lists that step around a node id claim name the new kind too.
3. **The binding, a subtype of `graphitron_occurrence_binding` beside `graphitron_occurrence_node_id`, not a widening of the latter.** That relation holds `node_type_name NOT NULL` with a foreign key into `graphitron_node_keycolumn`, and every reader of the key shape joins through it; a foreign id has no node to point at, and widening it would make each of those readers handle a missing node. So the foreign case is stated in its own two relations, written by the stage that writes `graphitron_occurrence_node_id` (`occurrence-bindings`), with the same sweep style:
   - `graphitron_occurrence_foreign_node_id` (graph, coordinate, bound, kind, type_id): a binding row of kind `FOREIGN_NODE_ID` whose `bound` is the parent table, schema-qualified, referencing `graphitron_occurrence_binding (graph, coordinate, bound, kind)` as the other subtypes do, so a place bound twice fails on the supertype's key and the row is swept by cascade;
   - `graphitron_occurrence_foreign_node_id_column` (graph, coordinate, bound, position, the resolved column of the parent table, with a foreign key to the catalog column, cascading): the key columns in the order written. A name that is no column of the parent table is `COLUMN_UNRESOLVED` at the written element, as any column reference.
   Each relation owes a `meta_relation` row with its grain: "one field occurrence that encodes another subgraph's node id", "one key column of that id, by position", "one keyColumns element of a @nodeId application, as written".
4. **Scope, first cut.** Output only, on a field of a `@table` type, the columns the row's own (no `@reference` path). Reading such an id as an argument or input field would mean decoding another subgraph's id, which is a separate question.
5. **Refusals.** Each a defect code with a guidance fragment under `graphitron-model/src/main/resources/no/sikt/graphitron/model/defects/`, from which the defects reference renders; `diagnostics-glossary.adoc` defers to that reference for store codes.
   - `typeId:` without `keyColumns:`, or the reverse. The pair beside `typeName:` is the two claims' `CLAIMS_CONFLICT`.
   - A `typeId:` that belongs to a node of this subgraph (`graphitron_node`): the same id could then be encoded two ways; the guidance is to write `typeName:`.
   - On an argument, an input field, or a field whose type is not `ID` or a list of `ID`.
   - Outside the first cut of step 4: on a field whose parent is not a `@table` type, or beside `@reference`.
   A foreign `typeId:` does not count towards the local `typeId` uniqueness rule (`node.adoc`, Constraints), since it is the owner's; whoever specs supergraph-scope typeId uniqueness leaves foreign typeIds out of it too.
6. **Emission: an encode helper per foreign typeId and key shape.** The encode helpers are per node type today (`NodeIdEncoderQuery` reads one row per `graphitron_node`; `NodeIdHelperNames.encode(nodeTypeName)`). `NodeIdEncoderQuery` also reads the distinct (type_id, key column types) of `graphitron_occurrence_foreign_node_id` and its columns, and the encoder class gains one helper for each, a typed wrapper over the public `encode(typeId, Object...)` as the per-type helpers are, so a foreign id and a local node with that typeId and key encode to the same bytes. `NodeIdHelperNames.encodeForeign` names it from the typeId alone, escaped into a Java identifier (`encodeForeign$<typeId>`, every character but an ASCII letter or digit as `$<hex>$`, a `$` no GraphQL name holds) and kept apart from the per-type names; shapes under one typeId are overloads, told apart by their parameter types. The encoder reads its helpers from a query of their own, one row per typeId and shape, and the walk its fields from another, one row per declared field. The helper earns its place by letting the fetcher reuse what exists unchanged: the field classifies as a `ColumnBackedField` with `CallSiteCompaction.NodeIdEncodeKeys(HelperRef.Encode(...))`, built from the store's foreign-binding rows (not by re-reading the directive or resolving the columns again), before the bare-`@nodeId` branch; no new leaf, `HelperRef` variant or compaction arm. On the store side the foreign column rows join the `nodeKeys` multiset `ProjectionQuery` reads, so the parent's own select carries them: no join and no query of its own.
7. **Docs.** `docs/manual/reference/directives/nodeId.adoc` gains the two parameters and a section on ids of another subgraph's nodes, saying plainly that the id matches the owner's only when the columns hold the owner's key values in the same representation (a `bigint` here against an `integer` there encodes alike, a `numeric` with a scale does not), which Graphitron cannot check since it does not see the owner's catalog; its Constraints line that `@nodeId` does not stand alone on a non-node type is revised for the foreign form. `docs/manual/how-to/federation-keys.adoc` points to it from the stub section. The new defect codes enter the diagnostics glossary.

## Tests

- A fact document with a `@table` type holding such a field, pinning the captured entry (`typeId`, the key-column entries), the `FOREIGN_NODE_ID` claim, and the two binding relations with their resolved columns; the refusals of step 5 as defect rows, `COLUMN_UNRESOLVED` at the written element.
- A unit test that compiles the generated encoder and calls the foreign helper, checking it returns the bytes the local helper returns over the same typeId and values; `NodeIdEncoderQueryTest` extended for the foreign rows.
- An execution test: the field returns exactly the id a node of that `typeId` and key encodes to (compared with the encoder's output for a local node over the same key values), `null` when a key column is `null`, and one value per row of a list without an extra query.

## Implementation handover

Implemented in `feat(R1220)` (ec3a5e6) with Alf's two rulings recorded in `docs` (182fe42); verification build green on the tree pushed, the last trunk move carried forward (disjoint files, R1212's emitter).

What the principles-architect raised before handover, and what was done:

- One store read served the encoder and the walk, folded in Java. Split: `NodeIdEncoderQuery.readForeignShapes` drives one row per typeId and key shape in SQL; `readForeign` one row per declared field.
- The keyColumns `COLUMN_UNRESOLVED` re-derived the resolution. It now reports where the stage wrote no binding, and the walk refuses a `typeId:` it was handed no binding for rather than reading it as a bare `@nodeId`.
- The foreign form was a nullable `type_id` beside `node_type_ref`, read by `IS NULL`. Alf ruled the two forms are two assertions: `graphitron_ast_foreign_node_id_entry` of its own, both forms written being two claims and their `CLAIMS_CONFLICT`.
- A skip list in six filter arms kept a refused foreign argument from drawing `COLUMN_UNRESOLVED` too. Alf ruled a second defect is acceptable where suppressing it costs substantial complexity; the skip list is gone, the second finding stands.
- Not changed: the column rule joins the need's landing by the spelled `bound`, as every occurrence relation does.

Bridges the flip deletes, the fetcher still being classified: the branch in `FieldBuilder.classifyChildFieldOnTableType`, `BuildContext.foreignNodeIds`, and the `GraphitronSchemaBuilder.buildBundle` overload carrying it. No new leaf, `HelperRef` variant or compaction arm.

The claim arms are stated twice, in `graphitron_binding_claim_rule.sql` and `graphitron_claim_binding_rule.sql`, as R876 left every claim arm; a reviewer should check they agree.

## Plan amendments at take-up

Amended again 2026-12-01 in progress, on Alf's rulings: the foreign form is an entry relation of its own rather than a nullable column (step 1); and one mistake may draw more than one defect where suppressing it costs substantial complexity, so a refused foreign argument also draws the filter's `COLUMN_UNRESOLVED` rather than six filter arms stepping around the claim, and the pair beside `typeName:` is the claims' `CLAIMS_CONFLICT` rather than a refusal of its own.

Amended 2026-12-01 at Ready → In Progress, after the principles-architect take-up consultation; Alf approved amending in place rather than reopening to Spec. What changed against the reviewed plan: the claim rule splits the form into its own kind `FOREIGN_NODE_ID` (step 2, new: the reviewed plan would have bound the new form as a bare `@nodeId`); the foreign binding is a subtype of `graphitron_occurrence_binding` keyed with `bound` and `kind` rather than free-standing on `(graph, coordinate, type_id)` (step 3); the key-column entry is spelled `keycolumn` after its `@node` twin and keyed by the written element (step 1); refusals for the step 4 scope limits and glossary entries (step 5); the emission names its hook points (step 6); a unit test for the emitted helper (Tests).

## Reviewer findings

Spec → Ready review (session_01WkW2JEx1vP9zaxfdD1U8o5), 2026-11-30: request revisions, question 2.

Question 1 holds: a `@table` type's field can hand out the node id another subgraph issues for an entity, from key columns on its own row, so an event log names a deleted entity by the id its consumers know. Every relation, class and page the plan names exists as named (`graphitron_ast_node_id_entry`, `COLUMN_UNRESOLVED`, `graphitron_node`, `NodeIdEncoderQuery`, `nodeId.adoc`, `node.adoc` § Constraints, `federation-keys.adoc`).

1. **Where the binding is stated is unsaid, and the relation an output `@nodeId` lands in today cannot hold it.** `graphitron_occurrence_node_id` carries `node_type_name NOT NULL` with a foreign key into `graphitron_node_keycolumn`: every row is a local node's key column. A foreign `typeId:` has no node, so its field is no row there. The plan should name the stored shape: a sibling relation (the occurrence, the `typeId`, and its key columns by position on the parent's table), or a widening of that one with what it costs every reader that relies on the key column foreign key. The emitter reads whichever it is, and nothing else.
2. **The encoding the emission reuses is per node type.** `NodeIdEncoderQuery` draws one row per `graphitron_node`, and the helpers it feeds are named by type (`NodeIdHelperNames.encode(nodeTypeName)`). A foreign `typeId` has no type, so there is no `encode<TypeName>` to call. Step 4 should say what is emitted instead: a helper per foreign `typeId` and key shape, which the encoder query would then read from the relation in finding 1, or a call to the codec the helpers are built on. Either keeps "the same bytes", which the execution test pins, but the plan must pick one, since it decides what `NodeIdEncoder` generates.
3. **`keyColumns:` is a list, and the capture step says only "beside the existing entries".** `graphitron_ast_node_id_entry` holds one row per application with `node_type_ref`. Say whether `typeId:` is a column there and the key columns an entry relation of their own, keyed by position, as the other list arguments' entries are; the resolution step ("like any column reference") then names the relation it resolves into.

Ready once the plan names the relation a foreign binding is stated in, what is emitted to encode it, and how the key-column list is captured.

Round 2 (session_01WkW2JEx1vP9zaxfdD1U8o5), 2026-11-30: sign off. The binding is stated in two sibling relations, graphitron_occurrence_foreign_node_id and its key columns by position, written by the stage that writes graphitron_occurrence_node_id, so no reader of the local key shape meets a missing node; the encoding is a helper per foreign typeId and key shape, which NodeIdEncoderQuery reads and NodeIdHelperNames names, on the codec the per-type helpers use; typeId is a column of the entry beside node_type_ref under a CHECK, and the key columns a positional entry relation of their own.
