---
id: R1220
title: "@nodeId(typeId:, keyColumns:) encodes another subgraph's node id from the row's own columns"
status: Spec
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

1. **Directive.** `@nodeId` gains `typeId: String` and `keyColumns: [String!]`, used together and mutually exclusive with `typeName:`. `typeName:` names a node this subgraph knows; `typeId:` names one it does not. Captured beside the existing `@nodeId` entries (`graphitron_ast_node_id_entry`), with the key columns resolved against the field's parent table like any column reference (`COLUMN_UNRESOLVED` when one is not a column of it).
2. **Scope, first cut.** Output only, on a field of a `@table` type, the columns the row's own (no `@reference` path). Reading such an id as an argument or input field would mean decoding another subgraph's id, which is a separate question.
3. **Refusals.**
   - `typeId:` without `keyColumns:`, or the reverse, or either beside `typeName:`.
   - A `typeId:` that belongs to a node of this subgraph (`graphitron_node`): the same id could then be encoded two ways; the guidance is to write `typeName:`.
   - On an argument, an input field, or a field whose type is not `ID` or a list of `ID`.
   A foreign `typeId:` does not count towards the local `typeId` uniqueness rule (`node.adoc`, Constraints), since it is the owner's.
4. **Emission.** The field's value is the encoder's output over the named columns' values in the order written, from the parent's own select: no join and no query of its own. It goes through the same encoding the generated `NodeIdEncoder` applies (`NodeIdEncoderQuery`), so the bytes match what a node of that `typeId` and key encodes to here.
5. **Docs.** `docs/manual/reference/directives/nodeId.adoc` gains the two parameters and a section on ids of another subgraph's nodes, saying plainly that the id matches the owner's only when the columns hold the owner's key values in the same representation (a `bigint` here against an `integer` there encodes alike, a `numeric` with a scale does not), which Graphitron cannot check since it does not see the owner's catalog. `docs/manual/how-to/federation-keys.adoc` points to it from the stub section.

## Tests

- A fact document with a `@table` type holding such a field, pinning the captured entry and its resolved columns; the refusals of step 3 as defect rows.
- An execution test: the field returns exactly the id a node of that `typeId` and key encodes to (compared with the encoder's output for a local node over the same key values), `null` when a key column is `null`, and one value per row of a list without an extra query.
