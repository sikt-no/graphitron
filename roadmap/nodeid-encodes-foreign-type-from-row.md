---
id: R1220
title: "@nodeId(typeId:, keyColumns:) encodes another subgraph's node id from the row's own columns"
status: Ready
bucket: feature
priority: 4
theme: nodeid
depends-on: []
created: 2026-11-30
last-updated: 2026-11-30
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
   - `typeId` is a nullable column of `graphitron_ast_node_id_entry`, beside `node_type_ref`, with a CHECK that at most one of the two is set.
   - `keyColumns` gets a positional entry relation of its own, `graphitron_ast_node_id_key_column_entry` (the entry's key, position, the name as written), as other list arguments are captured.
2. **The binding, a sibling of `graphitron_occurrence_node_id`, not a widening of it.** That relation holds `node_type_name NOT NULL` with a foreign key into `graphitron_node_keycolumn`, and every reader of the key shape joins through it; a foreign id has no node to point at, and widening it would make each of those readers handle a missing node. So the foreign case is stated in its own two relations, written by the same stage that writes `graphitron_occurrence_node_id`:
   - `graphitron_occurrence_foreign_node_id` (graph, coordinate, type_id): the field occurrence and the owner's typeId;
   - `graphitron_occurrence_foreign_node_id_column` (graph, coordinate, position, the resolved column of the parent table, with a foreign key to the catalog column): the key columns in the order written. A name that is no column of the parent table is `COLUMN_UNRESOLVED`, as any column reference.
3. **Scope, first cut.** Output only, on a field of a `@table` type, the columns the row's own (no `@reference` path). Reading such an id as an argument or input field would mean decoding another subgraph's id, which is a separate question.
4. **Refusals.**
   - `typeId:` without `keyColumns:`, or the reverse, or either beside `typeName:`.
   - A `typeId:` that belongs to a node of this subgraph (`graphitron_node`): the same id could then be encoded two ways; the guidance is to write `typeName:`.
   - On an argument, an input field, or a field whose type is not `ID` or a list of `ID`.
   A foreign `typeId:` does not count towards the local `typeId` uniqueness rule (`node.adoc`, Constraints), since it is the owner's.
5. **Emission: an encode helper per foreign typeId and key shape.** The encode helpers are per node type today (`NodeIdEncoderQuery` reads one row per `graphitron_node`; `NodeIdHelperNames.encode(nodeTypeName)`). `NodeIdEncoderQuery` also reads the distinct (type_id, key column types) of `graphitron_occurrence_foreign_node_id` and its columns, and the encoder class gains one helper for each, named by typeId and shape through `NodeIdHelperNames`, using the same codec as the per-type helpers, so a foreign id and a local node with that typeId and key encode to the same bytes. The field's fetcher calls that helper with the row's column values, from the parent's own select: no join and no query of its own. A call straight to the codec at each site was the alternative; the helper keeps the encoding in one place the census and the encoder's own tests already cover.
6. **Docs.** `docs/manual/reference/directives/nodeId.adoc` gains the two parameters and a section on ids of another subgraph's nodes, saying plainly that the id matches the owner's only when the columns hold the owner's key values in the same representation (a `bigint` here against an `integer` there encodes alike, a `numeric` with a scale does not), which Graphitron cannot check since it does not see the owner's catalog. `docs/manual/how-to/federation-keys.adoc` points to it from the stub section.

## Tests

- A fact document with a `@table` type holding such a field, pinning the captured entry (`typeId`, the key-column entries) and the two binding relations with their resolved columns; the refusals of step 4 as defect rows.
- An execution test: the field returns exactly the id a node of that `typeId` and key encodes to (compared with the encoder's output for a local node over the same key values), `null` when a key column is `null`, and one value per row of a list without an extra query.

## Reviewer findings

Spec → Ready review (session_01WkW2JEx1vP9zaxfdD1U8o5), 2026-11-30: request revisions, question 2.

Question 1 holds: a `@table` type's field can hand out the node id another subgraph issues for an entity, from key columns on its own row, so an event log names a deleted entity by the id its consumers know. Every relation, class and page the plan names exists as named (`graphitron_ast_node_id_entry`, `COLUMN_UNRESOLVED`, `graphitron_node`, `NodeIdEncoderQuery`, `nodeId.adoc`, `node.adoc` § Constraints, `federation-keys.adoc`).

1. **Where the binding is stated is unsaid, and the relation an output `@nodeId` lands in today cannot hold it.** `graphitron_occurrence_node_id` carries `node_type_name NOT NULL` with a foreign key into `graphitron_node_keycolumn`: every row is a local node's key column. A foreign `typeId:` has no node, so its field is no row there. The plan should name the stored shape: a sibling relation (the occurrence, the `typeId`, and its key columns by position on the parent's table), or a widening of that one with what it costs every reader that relies on the key column foreign key. The emitter reads whichever it is, and nothing else.
2. **The encoding the emission reuses is per node type.** `NodeIdEncoderQuery` draws one row per `graphitron_node`, and the helpers it feeds are named by type (`NodeIdHelperNames.encode(nodeTypeName)`). A foreign `typeId` has no type, so there is no `encode<TypeName>` to call. Step 4 should say what is emitted instead: a helper per foreign `typeId` and key shape, which the encoder query would then read from the relation in finding 1, or a call to the codec the helpers are built on. Either keeps "the same bytes", which the execution test pins, but the plan must pick one, since it decides what `NodeIdEncoder` generates.
3. **`keyColumns:` is a list, and the capture step says only "beside the existing entries".** `graphitron_ast_node_id_entry` holds one row per application with `node_type_ref`. Say whether `typeId:` is a column there and the key columns an entry relation of their own, keyed by position, as the other list arguments' entries are; the resolution step ("like any column reference") then names the relation it resolves into.

Ready once the plan names the relation a foreign binding is stated in, what is emitted to encode it, and how the key-column list is captured.

Round 2 (session_01WkW2JEx1vP9zaxfdD1U8o5), 2026-11-30: sign off. The binding is stated in two sibling relations, graphitron_occurrence_foreign_node_id and its key columns by position, written by the stage that writes graphitron_occurrence_node_id, so no reader of the local key shape meets a missing node; the encoding is a helper per foreign typeId and key shape, which NodeIdEncoderQuery reads and NodeIdHelperNames names, on the codec the per-type helpers use; typeId is a column of the entry beside node_type_ref under a CHECK, and the key columns a positional entry relation of their own.
