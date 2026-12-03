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

The shape Alf set (2026-12-02), revised at take-up the same day and after a round with the principles architect. A `@construct` field is a nesting field. A nesting type's fields read slots, and the query that reaches a nesting field fills them; `@construct` is how a field says which of its parent's columns fill them when the names differ. The store half of the item is workable now; generating code waits on R1228, because projection is still the walk's, which cannot fill a slot from a column of another name (Alf: "What's blocking us is the fact that projection is on the walk and it can't handle this. We depend on R1228.").

### Slots: what a nesting type's fields read

- **The definition gives the slots** (Alf, 2026-12-02: "The available slots are given by the nesting type definition, including any @nodeId or @node directive"). A field's slot is its column name: its `@field(name:)` where it has one, else its own name (Alf: "If a nesting type contains a @field directive on a field then that's what the slot is called"). A `@nodeId(typeId:, keyColumns:)` field reads one slot per key column, named as written. A type-level `@node(keyColumns:)` gives slots too, but nothing reads them until the shorthand lands (§ Not delivered), so they arrive with it: an unread slot would refuse valid schemas.
- **Stored per field, for every output field.** The slot is what the binding rules already spell inline: `COALESCE(cl.named, o.name)` in `graphitron_occurrence_column_rule.sql` and `keycolumn_entry.column_ref` in `graphitron_occurrence_foreign_node_id_column_rule.sql`. It becomes a relation keyed by (graph, field coordinate, position), "this field reads a value spelled `s` at position `p`", written by the `graphitron` gatherer at `binding-claims` or a stage right after it, ahead of `occurrence-bindings`. Both binding rules join it instead of spelling it, which deletes the two inline spellings. A nesting type's slot set is a query over it.
- **The fetchers read slots through a column instance.** A wired fetcher reads a value off the jOOQ record with a column's `Field` today; there is no Java class per slot (Alf: "It's the columns that matter, not the class"). Under a construction the fetcher reads with a filling column aliased to the slot's name, so one fetcher per field serves every parent: `Personbruker.id` reads `subjekt_id` and encodes it with R1220's foreign helper for that column's type, whether it sits under `Sak` or `Merknad`.

### Filling slots: the query reaching the nesting field

- **The query is responsible** (Alf: "The query we generate for the occurrences taking us to the nesting field is responsible for matching the target expectations. A mismatch is a refusal."). The parent's projection selects, for each slot of a nesting occurrence, the column filling it under the slot's name.
- **The fill is the existing binding.** `graphitron_occurrence_column` and `graphitron_occurrence_foreign_node_id_column` already state, per occurrence, the parent column each field reads; they are the fill, and no fill relation is added. A plain nesting field's slot `s` binds the parent's column `s`, as today.
- **`@construct` fills slots through its mapping.** The left-hand side names a slot, the right-hand side the column filling it. Under a construct occurrence the binding rules resolve the pair's right-hand side instead of the slot's own name. The one new fact is the translation: one row per (construct occurrence, slot) naming the `graphitron_argmapping_pair` that fills it, a subtype keyed by the leaf binding with a foreign key to the pair (Alf: "we need an extra relation for the construct parts"). The mapping closes the scope: a slot the mapping does not fill is not filled from a parent column of the same name.
- **Every column filling one slot has a matching type** (Alf, 2026-12-02: "All columns that are projected into the same slot must have matching types and the slot name is the column name"). Matching is the jOOQ data type, the converter or binding the column carries included, since that is what the fetcher's column instance reads with and what picks R1220's encoder overload. A column of another type is refused at the occurrence that introduces it. This is the walk's shared-nesting rule (`GraphitronSchemaValidator.compareNestedFieldsShape`: same SQL name and column class) without the same-name half, which the alias replaces; it moves into the store.
- **Which fields a constructed type may hold.** Its fields read slots: plain column fields and foreign `@nodeId` fields. A field that is no column read, a nested object, `@reference`, `@splitQuery`, `@service` or `@externalField`, has no slot the mapping can fill, and is a deferral at the construct (basis `UNSUPPORTED`) until a case for one arrives. Settled at Spec: whether a nested nesting level under a constructed type is filled through the outer mapping or deferred.

### The mapping's right-hand side

- **The directive's default context, as in every `argMapping`.** An unqualified name is looked up in the directive's default context, and a qualified path names its context (Alf, 2026-12-02: "the bare name is an unqualified lookup from the default context which is the $source in this directive"). `@service` and `@routine` default to the field's arguments, which is why a bare name binds an argument there; `@construct` has no arguments to bind, so it defaults to `$source`: `tilordnet_subjekt_id` and `$source.tilordnet_subjekt_id` are the same path. This item delivers `@construct` where the occurrence's source is a table row, where `$source` is the parent row's columns.

### Presence: the settled rule, delivered by R1228

Alf settled when a nesting field is absent on 2026-12-02; the rule is `code-generation-triggers.adoc` § Producer, in the paragraph on single children, and R1228's node "A nesting occurrence's absence is stated and projected" delivers it. In short: absence is decided in the query, never in the fetcher. A nesting field is absent by its column-mapped fields: a plain column field by its column being null, a keyed reference by any parent-side column of its first step's key being null, an inner nesting field by the same rule. If the type has non-null column-mapped fields, the object is absent when any of them is, otherwise when all are; no other field takes part, and a type with none is never absent. An absent object answers `null` whatever the field's nullability, raising GraphQL's non-null error on a non-null field.

What this item owes it: one precision, and otherwise nothing of its own. A node id field counts as column-mapped, absent when any of its key columns is null, as R1220's encoder is `null` where any key column is. R1228's node derives absence from `graphitron_occurrence_column`, which holds no node id field (the column rule skips `NODE_ID` and `FOREIGN_NODE_ID` claims); a foreign id's key columns are in `graphitron_occurrence_foreign_node_id_column`. Without them the stub, whose only field is a foreign `@nodeId`, has no column-mapped field and is never absent, an object with a null `id`. So the absence derivation reads the node id key column relations beside `graphitron_occurrence_column`, and this item adds that arm, agreed with R1228's driver on 2026-12-03: a node id field on a nesting type is refused until this item lifts `NODE_ID_FOREIGN_NOT_ROW_FIELD`, so no fact document can pin the arm before, and it lands in the same change. It is a third arm in R1228's `graphitron_occurrence_absence_column_rule.sql`: for a field under a nesting occurrence with no join path step, the key columns from `graphitron_occurrence_foreign_node_id_column`, and from `graphitron_occurrence_node_id` for a local `NODE_ID`, keeping only the columns of the row being read (the table `graphitron_tabletype` binds to `graphitron_occurrence_projection.type_name`). Its inputs are written upstream of the absence stage, and R1228's mode rule needs no change, the field's nullability feeding any or all. R1228 keys the absence relations per occurrence, the parent-row columns whose null makes a member absent read off the occurrence's bindings, so under a construct they are the columns the mapping fills the slots from. The Personbruker stub, whose only column-mapped field is `id`, is absent exactly where `tilordnet_subjekt_id` is null under `Sak`, and where the column its `Merknad` mapping names is null under `Merknad`; `id: ID!` changes nothing, the type's non-null field being its only one. `saksbehandler` is nullable, so the stub answers `null` there, the Goal's "null where the value is null".

### Capture and store

- `directive @construct(argMapping: String!) on FIELD_DEFINITION` in `directives.graphqls`, registered as a claim so `@construct` beside `@reference`, `@splitQuery`, `@service`, `@routine` or `@externalField` is the claims' `CLAIMS_CONFLICT`.
- The mapping is captured as every `argMapping` is (`GraphitronArgMappingEntries` reads any argument of that name): `graphitron_ast_argmapping_pair_entry` rows with `target_kind` `NAME`, and a `graphitron_argmapping_site` row with `directive_name` `construct`, owner `argMapping`, kind `ROOT`, as `@routine`'s.
- **The default context is stated once, as a fact.** `graphitron_argmapping_site` gains a generated `default_context` (a `CASE` over `directive_name`: `SOURCE` for `construct`, `ARGUMENTS` for the others); `graphitron_argmapping_pair` gains the resolved `context`, whether it was `WRITTEN` or `DEFAULT`, and the path with the sigil stripped. Converting `@routine`'s `$source.` readers (`Steps.java`, the `LIKE '$source.%'` in `graphitron_occurrence_routine_parameter_defect_rule.sql`) onto the fact is in scope if it stays mechanical, and filed as a follow-up otherwise.
- The per-field slot relation and the construct translation (above). Owners, keys and the stage of each are settled at Spec; every relation is declared in `meta_relation`, marked and swept.
- **R1220's refusal moves to the occurrence.** `NODE_ID_FOREIGN_NOT_ROW_FIELD`'s "not on a @table type" arm judges the declaration. Its "not an output field" and "beside @reference" arms stay; the table arm becomes an occurrence refusal wherever the occurrence's source is not a table row (`graphitron_occurrence_source`), which a nesting occurrence's is. Relaxing it before R1228 lands means the walk sees a foreign `@nodeId` on a plain nesting type; the deferral below covers that shape too until the walk or R1228 emits it.

### Sequencing: the store half first

Workable now, before R1228's emission: R1228's absence relations (`graphitron_occurrence_absence_column`, `graphitron_occurrence_nesting_absence`) are on trunk (2026-12-03). The store half is the directive and its claim, the default context, the slot relation and the binding rules reading it, the construct translation, the type-matching rule and every refusal, the node id absence arm (§ Presence), and the `@routine` conversion. Until emission lands, each `@construct` occurrence, and each foreign `@nodeId` on a nesting type, carries a stored deferral of basis `UNSUPPORTED` (`defects-as-facts.adoc` § supertype: "the generator cannot emit this yet" is a deferral in the store), which comes off when R1228's node "A nesting type and the units that nest it are emitted from the store, censused" lands: it flips a nesting type's fetchers together with every parent unit that reaches it (Alf coordinated it with R1228, 2026-12-02).

### Emission, through R1228

The parent's projection unit, emitted from the store by R1228, selects each filling column aliased by slot name under the nesting level, so two nesting fields of one type in one row do not collide (R1228's "A projection's SQL names read like the schema" and "A result column's alias is declared once"). The nesting type's fetchers and every parent unit reaching it are emitted from the store together by R1228's "A nesting type and the units that nest it are emitted from the store, censused"; each fetcher reads its slot through a filling column's `Field` aliased to the slot name, and returns `null` where the occurrence's projected absence is set. Nothing in the walk changes; the walk's per-type nesting fetchers and `compareNestedFieldsShape` go with R1228's flip.

### Refusals, reusing codes where the rule exists

- `CLAIMS_CONFLICT`: `@construct` beside another field-delivery directive (above).
- `ARGMAPPING_PATH_UNRESOLVED`: a right-hand side naming no column of the parent's table, its guidance fragment extended for `$source` at a construct; a sigil other than `$source` on the right, or `$tenant` on the left, is the `argmapping-pairs` sigil rules' existing defect with a construct arm.
- `ARGMAPPING_PARAMETER_UNKNOWN`: a left-hand name that is no slot of the target, its statement widened to a constructed type's slot.
- `PARAMETER_UNFILLED`: a slot of the target the mapping does not fill, reported at the `@construct`, where the author fixes it, the slot in a detail row (Alf agreed, 2026-12-02). `COLUMN_UNRESOLVED` stays the refusal of a plain nesting field's slot that no parent column of its name fills.
- A column whose type does not match the slot's other fills: a new code, or an existing one the Spec review finds, reported at the occurrence that introduces it.
- Deferrals of basis `UNSUPPORTED`: `@construct` where the occurrence's source is not a table row, until record and service parents are taken up; a field of a constructed type that is no column read (above); and, until emission lands, every construct occurrence (§ Sequencing).

Each new code gets a guidance fragment under `model/defects/` and a fact document under `defects/`.

### Tests

- fact documents: one per refusal above (the reused codes as cases in their existing documents); the construct case, the Personbruker stub under two parents whose key columns differ in name, with a plain field and an `@field(name:)` slot, pinning the slots, the bindings each parent's fill resolves to, the translation rows, and each occurrence's absence columns from the node id arm. It sits under `defects/` with the emission deferral until generation works (`testing.adoc` § "Where an example goes") and moves to `scenarios/` when the deferral comes off.
- unit, when emission lands: a construct case in R1228's projection and nesting-fetcher unit tests (`ProjectionEmitterExecutionTest`, or the nesting-fetcher test R1228 adds), compiling the aliased slot select and the fetcher reading it back (`testing.adoc` § Unit tier).
- execution, when emission lands, in `graphitron` from the scenario, as `ChildOutcomeExecutionTest` does: under each parent the stub's `id` equals the encoder's own `encode` for that parent's key, the stub is `null` for a null key under each parent, and a list of parents costs one query (`QUERY_COUNT`).

### Documentation

- a reference page `docs/manual/reference/directives/construct.adoc`: slots, the default context, one stub type under several parents, the matching-type rule;
- the manual's nesting type documentation: a nesting type's fields read slots named by their columns, and the parent fills them;
- `routine.adoc` § "Where a parameter takes its value": a bare name is an argument as `@routine`'s default context, the rule stated beside `@construct`'s;
- `nodeId.adoc`: a foreign `@nodeId` on a nesting type reads its key slots;
- `federation-keys.adoc`: a stub built by `@construct` instead of a view and a `@reference`;
- the regenerated directive-support report.

### Not delivered here

- The `@node(typeId:, keyColumns:, resolvable: false)` shorthand standing for the stub's `id` field and its `@key`, and with it the slots of a type-level `@node`. Alf: "we might want to support".
- `@construct` where the occurrence's source is a record or a service's result.

### Relation to R1220 and R1228

R1220 encodes another subgraph's node id as a scalar `ID` from the row's columns; this builds the object around it, so the supergraph can resolve the owner's fields. R1228 moves projection and fetchers onto the store, which is what lets a slot be filled from a column of another name.

### Revision (2026-12-02, at take-up)

Reopened from Ready by the implementing session before any code, after the take-up consultation with the principles architect found the signed plan leaning on code production does not run: `ProjectionEmitter` is censused but not called outside tests, `graphitron_argmapping_step` resolves argument paths and not `$source` (that is `Steps.java`), and R1220's handoff to the walk is keyed by declaration. A second round with the architect on the rewritten plan followed. Changed against the signed plan, by Alf's direction unless said:

- a construct is a nesting occurrence; the nesting type's fields read slots named by their columns, the query reaching it fills them, and a mismatch is refused (Alf);
- every column filling one slot has a matching type, and the fetcher reads through a column instance aliased to the slot (Alf);
- emission waits on R1228 (Alf), the store half lands first behind an `UNSUPPORTED` deferral (the architect's reading);
- the null rule is Alf's settled absence rule of 2026-12-02, recorded on its own and delivered by R1228, which this item reads; the separately filed R1234 is discarded;
- no new `target_kind`, no sibling binding and no fill relation: the existing per-occurrence bindings are the fill, a per-field slot relation replaces two inline spellings, and the construct translation is the one new per-occurrence fact (the architect's reading, within Alf's "an extra relation for the construct parts");
- the default context is a stored fact on the argMapping site and pair, rather than read off the raw string (the architect's reading);
- `NODE_ID_FOREIGN_NOT_ROW_FIELD`'s table check moves from the declaration to the occurrence's source;
- refusals reuse `CLAIMS_CONFLICT`, `ARGMAPPING_PATH_UNRESOLVED`, `ARGMAPPING_PARAMETER_UNKNOWN`, `PARAMETER_UNFILLED` (Alf agreed) and `COLUMN_UNRESOLVED`.

The Round 1 and 2 reviewer findings below judged the first signed plan; where they name a new `target_kind` or a per-site constructed key column binding, this Revision replaces them.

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
