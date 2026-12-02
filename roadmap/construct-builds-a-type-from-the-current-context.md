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

The shape Alf set (2026-12-02), revised at take-up the same day: a `@construct` field is a nesting field, its fields read off the parent's row, and the construct adds one thing the nesting machinery does not have, a mapping from the names the target reads to the parent's columns (Alf: "we need an extra relation for the construct parts, but we can leverage the existing nesting type machinery, so we shouldn't even need to change the emitters"). The first signed plan added a per-site binding beside R1220's and had `ProjectionEmitter` build the object; both go, see § Revision.

### The mapping

- **Left-hand side: what the target reads.** Each name is a value one of the target type's fields reads by name: a plain field's column (its `@field(name:)`, else its own name) or a key column of a `@nodeId(typeId:, keyColumns:)` field. The target carries no `@table`.
- **Right-hand side: the directive's default context, as in every `argMapping`.** An unqualified name is looked up in the directive's default context, and a qualified path names its context (Alf, 2026-12-02: "the bare name is an unqualified lookup from the default context which is the $source in this directive"). `@service` and `@routine` default to the field's arguments, which is why a bare name binds an argument there; `@construct` has no arguments to bind, so it defaults to `$source`: `tilordnet_subjekt_id` and `$source.tilordnet_subjekt_id` are the same path. This item delivers `@construct` on a `@table` parent, where `$source` is the parent row's columns.
- **The mapping closes the scope.** Under a construction a target field reads only names the mapping gives; it does not fall back to a parent column of the same name.

### A construction is a nesting occurrence

- `Sak.saksbehandler` with `@construct` is a row of `graphitron_occurrence_nesting`, as it would be with no directive: an empty path to a type bound to no table, whose fields land on the parent's table (`graphitron_path_need_table`). The walk classifies it as a `ChildField.NestingField`, its fields as the `ColumnBackedField`s a nesting type's fields are today.
- **R1220's refusal moves to the occurrence.** `NODE_ID_FOREIGN_NOT_ROW_FIELD`'s "not on a @table type" arm judges the declaration; it is replaced by a judgement at the occurrence, in `occurrence-bindings`: a foreign `@nodeId` occurrence whose need lands on no table is refused. A nesting occurrence lands on its parent's table, so a foreign `@nodeId` on a nesting type binds there, with or without `@construct`, which is what "a nesting field reads its parent's row" already says.
- **Presence** is the nesting field's, whatever rule holds for nesting fields; this item states none of its own. When a nullable nesting field is null is open (R1234): the recorded rule (`code-generation-triggers.adoc` § Producer, Alf, 2026-11-15) says never on its own account, the walk's `Presence` renders null where every field it reads is null, and Alf (2026-12-02) thinks the recorded rule probably wrong. Under the walk's rendering, which this item leaves unchanged, the Personbruker stub reads one column and is null exactly where `tilordnet_subjekt_id` is; under the recorded rule it is an object with a null `id`. The Goal's "null where the value is null" holds once R1234 settles on the walk's side.

### Capture and store

- `directive @construct(argMapping: String!) on FIELD_DEFINITION` in `directives.graphqls`, registered as a claim so `@construct` beside `@reference`, `@splitQuery`, `@service`, `@routine` or `@externalField` is the claims' `CLAIMS_CONFLICT`.
- The mapping is captured as every `argMapping` is: `graphitron_ast_argmapping_pair_entry` rows with `target_kind` `NAME` (no new value: a constructed name is "a name the mapping's site gives its meaning"), and a `graphitron_argmapping_site` row with `directive_name` `construct`, owner `argMapping`, kind `ROOT`, as `@routine`'s.
- **The default context is stated once, as a fact.** `graphitron_argmapping_site` gains a generated `default_context` (a `CASE` over `directive_name`: `SOURCE` for `construct`, `ARGUMENTS` for the others); `graphitron_argmapping_pair` gains the resolved `context` (`ARGUMENTS`, `SOURCE`, or the sigil's), whether it was `WRITTEN` or `DEFAULT`, and the path with the sigil stripped. `@construct` reads `SOURCE` pairs from it. Converting `@routine`'s `$source.` readers (`Steps.java`, the `LIKE '$source.%'` in `graphitron_occurrence_routine_parameter_defect_rule.sql`) onto the fact is in scope if it stays mechanical, and filed as a follow-up otherwise.
- **One new relation, `graphitron_occurrence_construct_name`.** Grain: "at this construct occurrence, the name N reads column C of the parent's row". Key (graph, construct occurrence, name); foreign keys to `graphitron_occurrence_nesting` (cascade), to the `graphitron_argmapping_pair` it was written as (cascade, provenance), and the resolved catalog column. Owner `occurrence-bindings`, declared in `meta_relation`, written after the nesting rows and before the column rules, marked and swept. A right-hand side that resolves to no column of the parent's table writes no row.
- **The existing bindings resolve through it.** `graphitron_occurrence_column_rule` (and its binding rule) and `graphitron_occurrence_foreign_node_id_binding_rule` / `_column_rule` take the spelling from the enclosing construct occurrence's row where the occurrence's parent is one, and the field's own name otherwise; `matched_by` records `CONSTRUCT`. They write their ordinary per-occurrence rows: `Sak.saksbehandler.id`'s key column is `sak.tilordnet_subjekt_id` in `graphitron_occurrence_foreign_node_id_column`, with its value type from the catalog column. No sibling binding relation.

### Emission: per occurrence, from the store

- Everything below the construct is keyed by occurrence, and the occurrence coordinate carries the parent field: `Sak.saksbehandler.id` and `Merknad.forfatter.id` are two occurrences of `Personbruker.id`, each with its own `graphitron_occurrence_foreign_node_id_column` rows, so two parents mapping `subjekt_id` to differently named columns are two answers and nothing to reconcile. That is the point of `@construct`: one stub type serving every parent that holds the key, whatever the parent calls the column.
- A nesting type's fetchers are generated once for each occurrence, as the projection's nesting levels are (`ProjectionEmitter`, one level per chain), each reading its own occurrence's bindings. No emitter learns anything about `@construct`: it sees a nesting occurrence whose fields' bindings name parent columns, which is what it renders today.
- **The nesting fetchers move to a store-based emitter.** Today a nesting type's fetchers are generated by the walk, once per type (`TypeFetcherGenerator`, `FetcherEmitter`, held together across parents by `GraphitronSchemaValidator.validateNestingParentCompat`), and R1220's foreign ids reach the walk by declaration (`NodeIdEncoderQuery.readForeign`). Neither can hold two answers for one declaration, and patching the walk to do so is the extension the strangler rule forbids. So this item migrates the nesting occurrence's fetchers to an emitter over the store, one per occurrence, reading the occurrence's bindings with its own query (Alf, 2026-12-02: "it's easier to migrate it to a store based emitter rather than patch the walk emitter"). The walk stands down at a nesting occurrence the store emits, as it does at a `@service` field. Whether the migration covers every nesting occurrence or only those under a construct is settled at Spec, with the architect: every one is the clean flip and deletes `validateNestingParentCompat`'s nesting arm; construct-only is a strangler and is said so.

### Refusals, reusing codes where the rule exists

- `CLAIMS_CONFLICT`: `@construct` beside another field-delivery directive (above).
- `ARGMAPPING_PATH_UNRESOLVED`: a right-hand side naming no column of the parent's table, its guidance fragment extended for `$source` at a construct; a sigil other than `$source` on the right, or `$tenant` on the left, is the `argmapping-pairs` sigil rules' existing defect with a construct arm.
- `COLUMN_UNRESOLVED` at the target field: a field reading a name the mapping does not give, the construct occurrence in its detail.
- `CONSTRUCT_NAME_UNREAD` (new): a left-hand name no field of the target reads.
- `CONSTRUCT_PARENT_NOT_TABLE` (new): `@construct` under a parent with no `@table`, until record and service parents are taken up.

Each new code gets a guidance fragment under `model/defects/` and a fact document under `defects/`.

### Tests

- fact documents: one per refusal above (the reused codes as cases in their existing documents), and a scenario `scenarios/construct-stub` pinning the captured pairs, the `graphitron_occurrence_construct_name` rows, the resolved foreign key columns, a plain field read through the mapping, and no defect; it carries one stub constructed under two parents whose key columns differ in name, and ideally in type.
- execution, in `graphitron` from the scenario, as `ChildOutcomeExecutionTest` does: under each parent the stub's `id` equals the encoder's own `encode` for that parent's key, the stub is `null` for a null key, and a list of parents costs one query (`QUERY_COUNT`).
- no new unit: the encoder helper is R1220's, covered by `NodeIdForeignEncodeTest`.

### Documentation

- a reference page `docs/manual/reference/directives/construct.adoc`, carrying the default-context rule for `@construct` and one stub type constructed under several parents;
- `routine.adoc` § "Where a parameter takes its value": a bare name is an argument as `@routine`'s default context, the rule stated beside `@construct`'s;
- `nodeId.adoc`: a foreign `@nodeId` on a nesting type reads the parent's row, and under a construction its `keyColumns` name the construct's left-hand names;
- `federation-keys.adoc`: a stub built by `@construct` instead of a view and a `@reference`;
- the regenerated directive-support report.

### Not delivered here

- The `@node(typeId:, keyColumns:, resolvable: false)` shorthand on a type with no `@table`. Alf: "we might want to support".
- `@construct` under a record or service parent.
- When a nullable nesting field is null, constructed or not: R1234.

### Relation to R1220

R1220 encodes another subgraph's node id as a scalar `ID` from the row's columns; this builds the object around it, so the supergraph can resolve the owner's fields.

### Revision (2026-12-02, at take-up)

Reopened from Ready by the implementing session before any code, after the take-up consultation with the principles architect found the signed plan leaning on code production does not run: `ProjectionEmitter` is censused but not called outside tests, `graphitron_argmapping_step` resolves argument paths and not `$source` (that is `Steps.java`), and R1220's handoff to the walk is keyed by declaration. Changed against the signed plan, each by Alf's direction or the architect's reading of the recorded principles:

- the construct is a nesting occurrence, emitted per occurrence (Alf: "a nesting type's fetcher should generate once for each occurrence"), by a store-based emitter the nesting fetchers migrate to rather than a patched walk emitter (Alf);
- no new `target_kind`, and no sibling binding relation: one `graphitron_occurrence_construct_name` relation that the existing column and foreign node id rules resolve through (Alf: "an extra relation for the construct parts");
- the plan's own null rule goes: a constructed field's presence is a nesting field's, which R1234 settles;
- `NODE_ID_FOREIGN_NOT_ROW_FIELD`'s table check moves from the declaration to the occurrence, so a plain nesting type's foreign `@nodeId` binds too;
- the default context is a stored fact on the argMapping site and pair, rather than read off the raw string;
- refusals reuse `CLAIMS_CONFLICT`, `ARGMAPPING_PATH_UNRESOLVED` and `COLUMN_UNRESOLVED`.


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
