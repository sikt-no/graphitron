---
id: R1232
title: "@construct builds a type from the current context through argMapping"
status: Spec
bucket: feature
priority: 4
theme: nodeid
depends-on: [emitters-read-the-store]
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

The shape Alf set (2026-12-02), revised twice at take-up the same day. A `@construct` field is a nesting field. A nesting type's definition gives the slots its fields read, and the query that reaches a nesting field fills them; `@construct` is the way a field says how its parent's row fills them when the names differ. What blocks it is that projection is still the walk's, which cannot fill slots by name, so this item depends on R1228 (Alf: "What's blocking us is the fact that projection is on the walk and it can't handle this. We depend on R1228.").

### Slots: what a nesting type reads

- **The definition gives the slots** (Alf, 2026-12-02: "The available slots are given by the nesting type definition, including any @nodeId or @node directive"). A nesting type is an object type with no `@table`, reached by a field whose path is empty (`graphitron_occurrence_nesting`). Its slots are:
  - each field's name, or its `@field(name:)` where it has one (Alf: "If a nesting type contains a @field directive on a field then that's what the slot is called");
  - each key column of a `@nodeId(typeId:, keyColumns:)` field, named as written;
  - each key column of the type's `@node(keyColumns:)`, where it carries one.
- **The fetchers read slots, not columns.** The column leaves of a nesting type follow its own field names (Alf: "The column leaves in the nesting type should follow the field names in the nesting type"). Every field's fetcher reads its slot by that name, the same at every occurrence, so one fetcher per field serves every parent the type is reached from. `Personbruker.id` reads slot `subjekt_id` and encodes it with R1220's foreign helper, whether it sits under `Sak` or `Merknad`.

### Filling slots: the query reaching the nesting field

- **The query is responsible** (Alf: "The query we generate for the occurrences taking us to the nesting field is responsible for matching the target expectations. A mismatch is a refusal."). The parent's projection selects each slot of a nesting occurrence under the slot's name, in the nesting level's own name space (`ProjectionEmitter`: every selection set nested into one row gets a name space of its own), so two nesting fields of one type in one row do not collide.
- **A plain nesting field** fills slot `s` from the parent row's column `s`, resolved through `sql_column_spelling`, which is how it reads today.
- **`@construct`** fills slots through its mapping: the left-hand side names a slot, the right-hand side the value filling it. The mapping closes the scope: a slot the mapping does not fill is not filled from a parent column of the same name.
- **A mismatch is a refusal**, at the occurrence: a slot the query does not fill, or a mapped name that is no slot of the target.
- Open for Spec: what a slot's value class is where nothing in the definition declares one, a key column slot filled from columns of different classes at different occurrences. A plain field's slot takes its scalar's class.

### The mapping's right-hand side

- **The directive's default context, as in every `argMapping`.** An unqualified name is looked up in the directive's default context, and a qualified path names its context (Alf, 2026-12-02: "the bare name is an unqualified lookup from the default context which is the $source in this directive"). `@service` and `@routine` default to the field's arguments, which is why a bare name binds an argument there; `@construct` has no arguments to bind, so it defaults to `$source`: `tilordnet_subjekt_id` and `$source.tilordnet_subjekt_id` are the same path. This item delivers `@construct` on a `@table` parent, where `$source` is the parent row's columns.

### Presence: decided here

When a nullable nesting field is null is part of this item, not a separate one (Alf, 2026-12-02). The recorded rule (`code-generation-triggers.adoc` § Producer, Alf, 2026-11-15) says a nesting field is never null on its own account. The walk's `Presence` returns `null` where every presence leaf of the subtree is absent. `ProjectionEmitter` states no presence. Alf's view on 2026-12-02, a proposal for this Spec and not yet a ruling: the recorded rule is probably wrong. A nullable nesting field should probably be null where every slot is null, and it must be null where the slot of a non-null field is null. A non-null nesting field is always an object. The ruling, once given, is recorded in `code-generation-triggers.adoc` § Producer in this item, and the store-side nesting fetcher renders it. Under the proposal the Personbruker stub, with one slot, is null exactly where `tilordnet_subjekt_id` is, which is the Goal's "null where the value is null".

### Capture and store

- `directive @construct(argMapping: String!) on FIELD_DEFINITION` in `directives.graphqls`, registered as a claim so `@construct` beside `@reference`, `@splitQuery`, `@service`, `@routine` or `@externalField` is the claims' `CLAIMS_CONFLICT`.
- The mapping is captured as every `argMapping` is (`GraphitronArgMappingEntries` reads any argument of that name): `graphitron_ast_argmapping_pair_entry` rows with `target_kind` `NAME`, and a `graphitron_argmapping_site` row with `directive_name` `construct`, owner `argMapping`, kind `ROOT`, as `@routine`'s.
- **The default context is stated once, as a fact.** `graphitron_argmapping_site` gains a generated `default_context` (a `CASE` over `directive_name`: `SOURCE` for `construct`, `ARGUMENTS` for the others); `graphitron_argmapping_pair` gains the resolved `context`, whether it was `WRITTEN` or `DEFAULT`, and the path with the sigil stripped. Converting `@routine`'s `$source.` readers (`Steps.java`, the `LIKE '$source.%'` in `graphitron_occurrence_routine_parameter_defect_rule.sql`) onto the fact is in scope if it stays mechanical, and filed as a follow-up otherwise.
- **The slots, at the type's grain.** A relation of each nesting type's slots: "this type reads a slot named `s`, for this field or this key column position". Anchored per type, since the definition is the same wherever the type is reached.
- **The fill, at the occurrence's grain.** A relation of each nesting occurrence's fills: "at this occurrence, slot `s` is filled from column `c` of the parent's row", recording whether the slot's own name or a `@construct` pair filled it (provenance, `fact-model.adoc`), with a foreign key to the pair where one did. Owner `occurrence-bindings`, written after the nesting rows, marked and swept. A slot that resolves to no column writes no fill row, and the refusal is that absence.
- **R1220's refusal moves to the occurrence.** `NODE_ID_FOREIGN_NOT_ROW_FIELD`'s "not on a @table type" arm judges the declaration; a foreign `@nodeId` on a nesting type reads its key slots, which the occurrence's fill states. What stays refused is a foreign `@nodeId` on a type that is neither table-bound nor a nesting type.
- Names, keys and grains are settled at Spec with the principles architect, including whether the existing per-occurrence column bindings of a nesting type's fields remain or dissolve into the fill.

### Emission, through R1228

- The parent's projection unit, emitted from the store by R1228, selects each fill aliased by slot name under the nesting level. The nesting type's fetchers, emitted from the store at `<TypeName>Fetchers.<field>` by R1228, read slot names and render the presence ruling. Nothing in the walk changes; the walk's per-type nesting fetchers and `GraphitronSchemaValidator.validateNestingParentCompat` go with R1228's flip, not with this item.
- If R1228's nesting fetchers or projection do not yet read slots when this is taken up, that change is a node of R1228's graph this item waits on, named there.

### Refusals, reusing codes where the rule exists

- `CLAIMS_CONFLICT`: `@construct` beside another field-delivery directive (above).
- `ARGMAPPING_PATH_UNRESOLVED`: a right-hand side naming no column of the parent's table, its guidance fragment extended for `$source` at a construct; a sigil other than `$source` on the right, or `$tenant` on the left, is the `argmapping-pairs` sigil rules' existing defect with a construct arm.
- `COLUMN_UNRESOLVED`: a slot the occurrence's query does not fill, at the slot's field, the occurrence in its detail; for a plain nesting field this is today's refusal.
- `CONSTRUCT_NAME_NOT_SLOT` (new): a left-hand name that is no slot of the target.
- `CONSTRUCT_PARENT_NOT_TABLE` (new): `@construct` under a parent with no `@table`, until record and service parents are taken up.

Each new code gets a guidance fragment under `model/defects/` and a fact document under `defects/`.

### Tests

- fact documents: one per refusal above (the reused codes as cases in their existing documents), and a scenario `scenarios/construct-stub` pinning the slots of the stub type, the fills under two parents whose key columns differ in name, a plain field and an `@field(name:)` slot, and no defect.
- execution, in `graphitron` from the scenario, as `ChildOutcomeExecutionTest` does: under each parent the stub's `id` equals the encoder's own `encode` for that parent's key, the presence ruling holds for a null key, and a list of parents costs one query (`QUERY_COUNT`).
- no new unit: the encoder helper is R1220's, covered by `NodeIdForeignEncodeTest`.

### Documentation

- a reference page `docs/manual/reference/directives/construct.adoc`: slots, the default context, one stub type under several parents;
- the manual's nesting type documentation: slots come from the type's definition and the parent fills them;
- `routine.adoc` § "Where a parameter takes its value": a bare name is an argument as `@routine`'s default context, the rule stated beside `@construct`'s;
- `nodeId.adoc`: a foreign `@nodeId` on a nesting type reads its key slots;
- `federation-keys.adoc`: a stub built by `@construct` instead of a view and a `@reference`;
- `code-generation-triggers.adoc` § Producer: the presence ruling;
- the regenerated directive-support report.

### Not delivered here

- The `@node(typeId:, keyColumns:, resolvable: false)` shorthand standing for the stub's `id` field and its `@key`. Alf: "we might want to support". A type-level `@node`'s key columns are slots all the same.
- `@construct` under a record or service parent.

### Relation to R1220 and R1228

R1220 encodes another subgraph's node id as a scalar `ID` from the row's columns; this builds the object around it, so the supergraph can resolve the owner's fields. R1228 moves projection and fetchers onto the store, which is what lets a nesting type's slots be filled per occurrence.

### Revision (2026-12-02, at take-up)

Reopened from Ready by the implementing session before any code, after the take-up consultation with the principles architect found the signed plan leaning on code production does not run: `ProjectionEmitter` is censused but not called outside tests, `graphitron_argmapping_step` resolves argument paths and not `$source` (that is `Steps.java`), and R1220's handoff to the walk is keyed by declaration. Changed against the signed plan, by Alf's direction unless said:

- a construct is a nesting occurrence; the nesting type's definition gives its slots, and the query reaching it fills them, a mismatch refused (Alf);
- blocked on projection being the walk's: `depends-on: [emitters-read-the-store]`, R1228 (Alf);
- the null rule is decided in this item (Alf); the separately filed R1234 is discarded;
- no new `target_kind`, and no sibling binding relation: a slot relation per type and a fill relation per occurrence;
- the default context is a stored fact on the argMapping site and pair, rather than read off the raw string (the architect's reading);
- `NODE_ID_FOREIGN_NOT_ROW_FIELD`'s table check moves from the declaration to the occurrence;
- refusals reuse `CLAIMS_CONFLICT`, `ARGMAPPING_PATH_UNRESOLVED` and `COLUMN_UNRESOLVED` (the architect's reading).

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
