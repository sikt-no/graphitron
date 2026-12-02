---
id: R1232
title: "@construct builds a type from the current context through argMapping"
status: Spec
bucket: feature
priority: 4
theme: nodeid
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# @construct builds a type from the current context through argMapping

## Goal

A field can return an object type built from the current context, with no join and no table of its own to reach it. `@construct(argMapping: "...")` names, on the left, the values the target type reads (the names its fields' directives read, such as a key column) and, on the right, what the current context holds, in the same path syntax `argMapping` has everywhere else. The case that asks for it is a federation stub. Opptak keeps a one-column view, `saksbehandling.tilordnet_personbruker (subjekt_id)`, with foreign keys into it from `sak` and `merknad`, only so a `@reference` path exists to `Personbruker`; with this the view and its keys go (Alf, 2026-12-02):

```graphql
type Sak @table(name: "saksbehandling.sak") {
  saksbehandler: Personbruker @construct(argMapping: "subjekt_id: tilordnet_subjekt_id")
}

type Personbruker @key(fields: "id", resolvable: false) {
  id: ID @nodeId(typeId: "20022", keyColumns: ["subjekt_id"])
}
```

`Sak.saksbehandler` is a `Personbruker` whose `subjekt_id` is the parent row's `tilordnet_subjekt_id`, so its `id` is the node id the owner issues for that key (R1220's `@nodeId(typeId:, keyColumns:)`), and the field is `null` where the value is `null`. The supergraph resolves the rest of `Personbruker` from its owner as for any stub. A shorthand may state the same stub on the type (Alf: "we might want to support"):

```graphql
type Personbruker @node(typeId: "20022", keyColumns: ["subjekt_id"], resolvable: false)
```

## Plan

To be worked out at Spec; the shape Alf set (2026-12-02):

- **Left-hand side: what the target reads.** Each name is a value one of the target type's fields reads by name, such as the key column a `@nodeId(typeId:, keyColumns:)` field encodes; the target needs no `@table`. A field of the target that reads a name the mapping does not give has no value to be constructed from, and is refused.
- **Right-hand side: the current context, as in any `argMapping`.** On a `@table` parent, the parent row's columns; under a service or record parent, what that context binds. The target's fields then read the constructed values as they would a row's columns: a `@nodeId(typeId:, keyColumns:)` field encodes its key columns' values with that `typeId`, a plain field takes its value as it is.
- **No query.** The object is built from the parent's own select; the target needs no `@table`, and a `@table` it carries is not joined.
- **Refusals** to state: a left name that is no field of the target; a right path that resolves to nothing in the context; a `@nodeId` field whose key columns are not all named; `@construct` beside `@reference` or `@splitQuery`.
- **Capture and store** follow the `argMapping` pairs already captured (`graphitron_argmapping_pair` / `_step`), with the construct site as their consumer, and the emitter reads the construct's bindings from the store.
- **The shorthand.** `@node(typeId:, keyColumns:, resolvable: false)` on a type with no `@table` states the stub's `id` field and its `@key(fields: "id", resolvable: false)` in one directive; whether to support it is open.
- **Relation to R1220**, which encodes another subgraph's node id as a scalar `ID` from the row's columns: this builds the object instead, so the supergraph can resolve the owner's fields.

## Reviewer findings

### Round 1 (session_01WkW2JG8TFpbDUgR8knUv7w, 2026-12-02): revisions requested

The goal is viable and worth having: a field can hand out a federation stub built from its parent row, so Opptak's one-column `tilordnet_personbruker` view and its foreign keys exist for nothing and go. The direction fits the architecture: it reuses `argMapping` capture and R1220's foreign node id instead of adding a parallel path. Two findings fail question 1, the claims against the tree, and the plan is not yet one an implementer can take (question 2).

1. **The example's right-hand side is not "as in any argMapping" (question 1).** On trunk a bare name on an `argMapping` right-hand side never binds a column. It names a GraphQL argument of the field, and a column of the row the directive is applied to is `$source.<column>`; `routine.adoc` § "Where a parameter takes its value" states the rule ("A bare name never binds a column, so adding a column to a table never changes what a call reads"). `Sak.saksbehandler` has no arguments, so `subjekt_id: tilordnet_subjekt_id` as written binds nothing. Satisfied when the example and the right-hand-side bullet use the existing form (`subjekt_id: $source.tilordnet_subjekt_id`), or the spec says why `@construct` departs from it, as Alf's call.

2. **R1220 refuses the example's `id` field today, and the plan does not say what changes (question 1).** `@nodeId(typeId:, keyColumns:)` on a field of a type bound to no table is `NODE_ID_FOREIGN_NOT_ROW_FIELD`; the key columns resolve against the type's `@table` (`COLUMN_UNRESOLVED` at the element otherwise); and the binding is `graphitron_occurrence_foreign_node_id` and its columns, keyed to that table. `Personbruker` has no `@table`. Satisfied when the plan states that a type reached through `@construct` narrows that refusal, what `keyColumns` names on such a type (the construct's left-hand names, not columns), and where those bind in the store: a subtype or sibling of the foreign node id binding, not a reuse of the column-keyed one.

3. **Bindings are per construct site, but the plan reads them per type (question 2).** "A field of the target that reads a name the mapping does not give ... is refused" holds for one site. A stub type is reachable from several fields (`Sak.saksbehandler` and `Merknad.forfatter`, say), each with its own mapping, possibly naming different parent columns or a different left-hand set. Satisfied when the plan says the check and the binding are per (construct site, target field), what happens when a target type is also reached some other way (a `@table` it carries, a `@reference`, a service), and that the encoder's value type is read off the `$source` column, since the left name has no column of its own to give one.

4. **The plan's sections do not yet name what is built (question 2).** "To be worked out at Spec" is still the plan's header, and the bullets restate Alf's shape without the parts an implementer needs. Satisfied when the plan names:
   - the capture: a new `target_kind` (or equivalent) on `graphitron_argmapping_pair` for a constructed value, and the construct site as the mapping's consumer, so `graphitron_argmapping_step` resolves `$source` against the parent's table as it does for `@routine`;
   - the emission: which store-read emitter projects the `$source` columns into the parent's select and builds the object, and the null rule with several key columns (null where any is null, as R1220 encodes);
   - the defect codes for the four refusals listed, with their fact documents;
   - the tests: a fact document per refusal and a scenario, and an execution test on PostgreSQL that resolves the stub's `id` equal to the owner's encoding, with `null` for a null key;
   - the manual: a reference page for `@construct`, and the changes to `nodeId.adoc` and `federation-keys.adoc`.

   The `@node(..., resolvable: false)` shorthand can stay open, provided the plan says it is not part of this item's delivery.
