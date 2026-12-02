---
id: R1232
title: "@construct builds a type from the current context through argMapping"
status: In Progress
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

The shape Alf set (2026-12-02), and what is built for it.

### The mapping

- **Left-hand side: what the target reads.** Each name is a value one of the target type's fields reads by name, such as a key column of a `@nodeId(typeId:, keyColumns:)` field. The target carries no `@table`.
- **Right-hand side: the directive's default context, as in every `argMapping`.** An unqualified name is looked up in the directive's default context, and a qualified path names its context (Alf, 2026-12-02: "the bare name is an unqualified lookup from the default context which is the $source in this directive"). `@service` and `@routine` default to the field's arguments, which is why a bare name binds an argument there; `@construct` has no arguments to bind, so it defaults to `$source`: `tilordnet_subjekt_id` and `$source.tilordnet_subjekt_id` are the same path. On a `@table` parent, `$source` is the parent row's columns; under a record or service parent, what that context binds. The argmapping and directive reference pages state each directive's default context.
- **Per site, not per type.** A mapping belongs to its `@construct` field. Two fields may construct one stub type with different mappings, and each site is checked against the target's fields on its own. A constructed type reached another way (a `@reference` to it, a root field) is judged by that path's own rules; nothing about it is decided by its constructions.

### The target's fields under a construction

- **R1220's refusal narrows.** `@nodeId(typeId:, keyColumns:)` on a type bound to no table is refused today (`NODE_ID_FOREIGN_NOT_ROW_FIELD`), and its `keyColumns` resolve against the type's `@table` into `graphitron_occurrence_foreign_node_id_column`, keyed by catalog column. Under a construction its `keyColumns` name the construct's left-hand names instead: the binding resolves each key column through the site's mapping to the `$source` column it reads, and that is the column the encoder reads, with its value type taken from that column. The refusal stays for a table-less type that is not constructed at the occurrence.
- **Plain fields** read a constructed name as they would a row's column, with the same `@field(name:)` default.

### Capture and store

- `graphitron_ast_argmapping_pair_entry.target_kind` gains a value for a constructed name, beside `NAME` and `TENANT`, with the `@construct` application as the mapping's owner; `graphitron_argmapping_step` resolves the right-hand paths against `$source` as it does for `@routine`'s qualified paths.
- The binding is stated per site: a sibling of `graphitron_occurrence_foreign_node_id_column` for a constructed key column, keyed by the occurrence, the target field and the key column position, holding the `$source` column it reads. No reader joins a constructed type to a table.

### Emission

- `ProjectionEmitter` projects the mapped `$source` columns into the parent's select, as it projects a parent's own columns today, and builds the constructed object from them; no query is added.
- `NodeIdEncoderQuery` reads the constructed key column bindings beside R1220's, so a constructed `@nodeId` field encodes through the same per-(typeId, key shape) helper.
- **Null:** the field is `null` where any mapped key column a non-null field needs is `null`, as R1220's encoder is `null` where any key column is.

### Refusals, each a defect code with a fact document

- a left-hand name no field of the target reads;
- a right-hand path that resolves to nothing in the context;
- a target field reading a name the site's mapping does not give;
- `@construct` beside `@reference` or `@splitQuery`, or on a parent whose context has no `$source` columns.

### Tests

- a fact document per refusal, and a scenario (the Personbruker stub over `sak`) pinning the captured pairs, the per-site bindings and no defect;
- an execution test on PostgreSQL: the stub's `id` equals the owner's encoding for the same key, `null` for a null key, and one value per row of a list without an extra query.

### Documentation

- a reference page `docs/manual/reference/directives/construct.adoc`;
- `nodeId.adoc`: `keyColumns` under a construction name the construct's left-hand names;
- `federation-keys.adoc`: a stub built by `@construct` instead of a view and a `@reference`.

### Not delivered here

The `@node(typeId:, keyColumns:, resolvable: false)` shorthand on a type with no `@table`, standing for the stub's `id` field and its `@key(fields: "id", resolvable: false)`. It stays open; Alf: "we might want to support".

### Relation to R1220

R1220 encodes another subgraph's node id as a scalar `ID` from the row's columns; this builds the object, so the supergraph can resolve the owner's fields.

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

### Round 2 (session_01WkW2JG8TFpbDUgR8knUv7w, 2026-12-02): signed off

The four findings are answered. Finding 1: Alf's ruling makes the bare name a lookup in the directive's default context, which is `$source` for `@construct`, so the example stands. Finding 2: the narrowed refusal and the per-site constructed key column binding are stated. Finding 3: the plan states the per-site rule and that the value type comes from the `$source` column. Finding 4: the plan now names the capture, emission, refusals, tests and docs, and the shorthand is out of scope. Every symbol the plan names exists on trunk: the `NAME`/`TENANT` check on `graphitron_ast_argmapping_pair_entry.target_kind`, `graphitron_occurrence_foreign_node_id_column`, `ProjectionEmitter`, and `NodeIdEncoderQuery`'s foreign helpers.
