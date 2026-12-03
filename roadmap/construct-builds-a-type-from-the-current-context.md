---
id: R1232
title: "@construct builds a type from the current context through argMapping"
status: Ready
bucket: feature
priority: 4
theme: nodeid
depends-on: [emitters-read-the-store]
created: 2026-12-02
last-updated: 2026-12-03
---

# @construct builds a type from the current context through argMapping

## Goal

A field can return an object type built from the current context, with no join and no table of its own to reach it. `@construct(argMapping: "...")` names, on the left, the values the target type reads (the names its fields' directives read, such as a key column) and, on the right, what the current context holds, in the same path syntax `argMapping` has everywhere else. One stub type then serves every parent, whatever each parent calls the column it fills the stub from. The case that asks for it is a federation stub. Opptak keeps a one-column view, `saksbehandling.tilordnet_personbruker (subjekt_id)`, with foreign keys into it from `sak` and `merknad`, only so a `@reference` path exists to `Personbruker`; with this the view and its keys go (Alf, 2026-12-02):

```graphql
type Sak @table(name: "saksbehandling.sak") {
  saksbehandler: Personbruker @construct(argMapping: "subjekt_id: tilordnet_subjekt_id")
}

type Personbruker @key(fields: "id", resolvable: false) {
  id: ID @nodeId(typeId: "20022", keyColumns: ["subjekt_id"])
}
```

`Sak.saksbehandler` is a `Personbruker` whose `subjekt_id` is the parent row's `tilordnet_subjekt_id`, so its `id` is the node id the owner issues for that key (R1220's `@nodeId(typeId:, keyColumns:)`), and the field is `null` where the value is `null`. The supergraph resolves the rest of `Personbruker` from its owner as for any stub. A shorthand may later state the same stub on the type (Alf: "we might want to support"); it is not delivered here (§ Not delivered here):

```graphql
type Personbruker @node(typeId: "20022", keyColumns: ["subjekt_id"], resolvable: false)
```

## Plan

The shape Alf set (2026-12-02), revised at take-up the same day, after a round with the principles architect and after an internal review on 2026-12-03. A `@construct` field is a nesting field: a single object with no table and no producer, which reads its parent's row (a *nesting occurrence* in the store, `graphitron_occurrence_nesting`). A nesting type's fields read *slots*, named values the parent's row must carry, and the query that reaches a nesting field fills them; `@construct` is how a field says which of its parent's columns fill them when the names differ. The store half of the item is workable now; generating code waits on R1228, because projection is still the walk's, which cannot fill a slot from a column of another name (Alf: "What's blocking us is the fact that projection is on the walk and it can't handle this. We depend on R1228."). The item stays In Progress from the store half until the execution test below passes.

### Slots: what a nesting type's fields read

- **The definition gives the slots** (Alf, 2026-12-02: "The available slots are given by the nesting type definition, including any @nodeId or @node directive"). A field's slot is its column name: its `@field(name:)` where it has one, else its own name (Alf: "If a nesting type contains a @field directive on a field then that's what the slot is called"). A foreign `@nodeId(typeId:, keyColumns:)` field reads one slot per key column, named as written. A type-level `@node(keyColumns:)` gives slots too, but nothing reads them until the shorthand lands, so they arrive with it: an unread slot would refuse valid schemas.
- **A stored relation, `graphitron_element_slot`.** Grain: "element `e` reads the value spelled `s` at position `p`". Keyed (graph, element coordinate, position), with a foreign key to the element and the spelling as its one value column; a column field has position 0, a foreign node id field one row per key column at its `keyColumns` position. It holds every element the column and foreign node id binding rules bind today, whatever type declares it: each scalar or enum output field that reads a column, whether or not `@field` is written on it (a `COLUMN` claim exists only where it is), and each foreign `@nodeId` field. A nesting type's slot set is a query over it and not a second rule. Owner: the `graphitron` gatherer's `binding-claims` stage, which writes it beside the binding claims, declared in `meta_relation`. Like every relation it is staged: the stage computes its rows, prunes its own slice of what the stage lacks, and merges only new or changed rows (`modeling-discipline.adoc` § "What a stored relation owes").
- **Its readers stop spelling the slot inline.** Each of these joins `graphitron_element_slot` in place of `COALESCE(cl.named, o.name)` or `keycolumn_entry.column_ref`:
  - `occurrence-bindings/graphitron_occurrence_column_rule.sql` (through `sql_column_spelling`);
  - `occurrence-bindings/graphitron_occurrence_foreign_node_id_column_rule.sql`;
  - `occurrence-bindings/graphitron_occurrence_foreign_node_id_rule.sql` (lines 29-37);
  - `occurrence-bindings/graphitron_occurrence_binding_entry_defect_rule.sql` (lines 366-385);
  - `occurrence-depth-defects/graphitron_occurrence_column_entry_defect_rule.sql`;
  - `occurrence-tenants/graphitron_occurrence_filter_column_entry_defect_rule.sql`.
  Behaviour does not change for any schema without `@construct`: the spelling each read is the one the relation states. The implementer re-greps for the two inline spellings before closing the store half, since a reader added since this list was made joins it too.
- **The fetchers read slots through a column instance.** A wired fetcher reads a value off the jOOQ record with a column's `Field` today; there is no Java class per slot (Alf: "It's the columns that matter, not the class"). Under a nesting occurrence the fetcher reads with a filling column aliased to the occurrence's result column for the slot (§ Emission), so one fetcher per field and occurrence shape serves every parent: `Personbruker.id` reads `subjekt_id` and encodes it with R1220's foreign helper for that column's type, whether it sits under `Sak` or `Merknad`.

### Filling slots: the query reaching the nesting field

- **The query is responsible** (Alf: "The query we generate for the occurrences taking us to the nesting field is responsible for matching the target expectations. A mismatch is a refusal."). The parent's projection selects, for each slot of a nesting occurrence, the column filling it.
- **The fill is the existing binding.** `graphitron_occurrence_column` and `graphitron_occurrence_foreign_node_id_column` already state, per occurrence, the parent column each field reads. Occurrences are keyed by their nested coordinate, so `Sak.saksbehandler.id` and `Merknad.forfatter.id` are two occurrences with two bindings of one field. They are the fill, and no fill relation is added. A plain nesting field's slot `s` binds the parent's column `s`, as today.
- **`@construct` fills slots through its mapping, stated in `graphitron_occurrence_construct_slot`.** Alf: "we need an extra relation for the construct parts". Grain: "under its construct, the field occurrence `o` fills its slot at position `p` from the mapping pair `x`". Keyed (graph, field occurrence coordinate, position): the occurrence of a field of the constructed type, so `Sak.saksbehandler.id` at 0. It carries the occurrence's element coordinate as a column, so foreign keys go to the occurrence in `graphitron_occurrence` on (graph, coordinate, element coordinate), which a unique constraint there admits and which pins the column to the occurrence's own element, to the slot in `graphitron_element_slot` on (graph, element coordinate, position), and to the pair in `graphitron_argmapping_pair`, all `ON DELETE CASCADE`. It is not a binding subtype: it is written before the bindings, which read it.
- **Its stage is new, `occurrence-constructs`, right after `occurrences`.** It reads only what is upstream of it: the occurrences, the `@construct` applications, the slots (`binding-claims`) and the argMapping pairs, which are written at capture. It pairs left-hand names with slots only; resolving a right-hand side to a column needs the occurrence's source table, which `occurrence-depths` decides, so that is the binding rules' work at `occurrence-bindings`. `StageOrderGateTest` checks the placement. It is upstream of `occurrence-bindings`, `occurrence-tenants` and `occurrence-depth-defects`, the stages that read it.
- **The binding rules read the translation.** Under a construct, the column rule and the foreign node id rules take the column name from the pair's right-hand side, its resolved path (§ The mapping's right-hand side), in place of the slot's own spelling. The mapping closes the scope: a slot the mapping does not fill is not filled from a parent column of the same name, and is `PARAMETER_UNFILLED` (§ Refusals).
- **Every column filling one slot has a matching type** (Alf, 2026-12-02: "All columns that are projected into the same slot must have matching types and the slot name is the column name"). Matching is the Java type the fetcher's column instance reads, after the converter or binding the column carries, since that is what the fetcher reads with and what picks R1220's encoder overload. A new code, `NESTING_SLOT_TYPES_DIFFER`, refuses a disagreement: a defect rule at `occurrence-depth-defects` groups the bindings of every nesting occurrence of one type by slot, and where a slot's fills have more than one type it reports every occurrence filling it, the detail naming the slot and the type that occurrence fills it with. Every disagreeing occurrence is reported, so the report does not depend on an order. This also covers a plain nesting type reached from two parents: the walk refuses the same disagreement today (`GraphitronSchemaValidator.compareNestedFieldsShape`, same SQL name and column class), so no schema the walk accepts is newly refused; the same-name half is gone, since the slot name is now what the fetcher reads by. The walk's check goes with R1228's flip of that type.
- **Which fields a constructed type may hold.** Its fields read slots: plain column fields and foreign `@nodeId` fields. Any other field (an inner nesting field, another object, `@reference`, `@splitQuery`, `@service`, `@externalField`, a local `@nodeId`) has no slot the mapping can fill, and is `CONSTRUCT_FIELD_UNSUPPORTED`, a deferral of basis `UNSUPPORTED` reported at the `@construct` with the field in the detail, until a case for one arrives. Inner nesting levels are among them: filling a nested type's slots through the outer mapping is a design of its own and nothing asks for it yet.

### The mapping's right-hand side

- **The directive's default context, as in every `argMapping`.** An unqualified name is looked up in the directive's default context, and a qualified path names its context (Alf, 2026-12-02: "the bare name is an unqualified lookup from the default context which is the $source in this directive"). `@service` and `@routine` default to the field's arguments, which is why a bare name binds an argument there; `@construct` has no arguments to bind, so it defaults to `$source`: `tilordnet_subjekt_id` and `$source.tilordnet_subjekt_id` are the same path. This item delivers `@construct` where the occurrence's source is a table row, where `$source` is the parent row's columns.
- **Other sigils.** `$context`, `$parentKeys` and `$tenant` at a construct are refused by their existing site codes (`CONTEXT_SITE_UNSUPPORTED`, `PARENT_KEYS_SITE_UNSUPPORTED`, `TENANT_SITE_UNSUPPORTED`), whose rules already refuse every directive but the one that reads them; their guidance fragments name `@construct` among those. `$session`, `$scope` and `$result` on a construct's right-hand side are `CONSTRUCT_SIGIL_UNSUPPORTED`, a new deferral of basis `UNSUPPORTED` at the `argmapping-pairs` stage, detail the right-hand side as written: filling a slot from them is coherent but has no case yet. The existing `$session` and `$scope` arms there (`SESSION_BINDING_WITHOUT_IDENTITY`, `SESSION_HANDLE_UNNAMED`, `SCOPE_MEMBER_UNKNOWN` and the rest) skip a site whose `directive_name` is `construct`, so the author sees one refusal.

### Presence: the settled rule, delivered by R1228

Alf settled when a nesting field is absent on 2026-12-02; the rule is `code-generation-triggers.adoc` § Producer, in the paragraph on single children, and R1228's node "A nesting occurrence's absence is stated and projected" delivers it. In short: absence is decided in the query, never in the fetcher. A nesting field is absent by its column-mapped fields: a plain column field by its column being null, a keyed reference by any parent-side column of its first step's key being null, an inner nesting field by the same rule. If the type has non-null column-mapped fields, the object is absent when any of them is, otherwise when all are; no other field takes part, and a type with none is never absent. An absent object answers `null` whatever the field's nullability, raising GraphQL's non-null error on a non-null field.

What this item owes it: one precision, and otherwise nothing of its own. A node id field counts as column-mapped, absent when any of its key columns is null, as R1220's encoder is `null` where any key column is. R1228's node derives absence from `graphitron_occurrence_column`, which holds no node id field (the column rule skips `NODE_ID` and `FOREIGN_NODE_ID` claims); a foreign id's key columns are in `graphitron_occurrence_foreign_node_id_column`. Without them the stub, whose only field is a foreign `@nodeId`, has no column-mapped field and is never absent, an object with a null `id`. So the absence derivation reads the node id key column relations beside `graphitron_occurrence_column`, and this item adds that arm, agreed with R1228's driver on 2026-12-03: a foreign node id field on a nesting type is refused until this item lifts `NODE_ID_FOREIGN_NOT_ROW_FIELD`, so no fact document can pin the arm before, and it lands in the same change.

The arm is a third `UNION` arm in R1228's `occurrence-bindings/graphitron_occurrence_absence_column_rule.sql`: for a field under a nesting occurrence with no join path step, the key columns from `graphitron_occurrence_foreign_node_id_column`, and from `graphitron_occurrence_node_id` for a local `NODE_ID`, keeping only the columns of the row being read (the table `graphitron_tabletype` binds to `graphitron_occurrence_projection.type_name`), never a key carried from another table. Its inputs are written upstream of the absence stage, and R1228's mode rule needs no change, the field's nullability feeding any or all. The local half is not new behaviour: the walk's `Presence.Columns` leaf already counts a `@nodeId` field's key columns, the encoder answering `null` on any null key, and the arm makes the store say the same. R1228 keys the absence relations per occurrence, the parent-row columns whose null makes a member absent read off the occurrence's bindings, so under a construct they are the columns the mapping fills the slots from. The Personbruker stub, whose only column-mapped field is `id`, is absent exactly where `tilordnet_subjekt_id` is null under `Sak`, and where the column its `Merknad` mapping names is null under `Merknad`; `id: ID!` changes nothing, the type's non-null field being its only one. `saksbehandler` is nullable, so the stub answers `null` there, the Goal's "null where the value is null".

### Capture, conflicts and store

- `directive @construct(argMapping: String!) on FIELD_DEFINITION` in `directives.graphqls`.
- **Not a producer, so no claim.** `@construct` is not a producer: it runs no query of its own, and its values are columns of the parent's existing query (Alf, 2026-12-03: "Construct is not a producer. It's part of an existing query."). It registers no `graphitron_claim` row. A construct field is a nesting field, which is exactly what it is without a claim: no producer, a `NESTED` reader, a row in `graphitron_occurrence_nesting`. A `PRODUCER` claim would say otherwise to every reader of that family: it would make the field a producer candidate (`fetchers/graphitron_producer_candidate_rule.sql`) and drop it as a reader (`fetchers/graphitron_reader_rule.sql`, `occurrence-depths/graphitron_occurrence_reader_rule.sql`). Its conflicts go where a routine path element's already go, as one more arm of the contender set in `path-claims/graphitron_path_claim_entry_defect_rule.sql`: each `@construct` application contends as `CONSTRUCT`, and at a coordinate carrying one, a written path claim of kind `FIELD` (a `@reference`) contends as `REFERENCE` and a `@splitQuery` application as `SPLIT_QUERY`. No `graphitron_claim_inclusion` row admits a pair with any of the three, so `@construct` beside `@service`, `@routine`, a write or lookup, `@field`, `@nodeId`, `@externalField`, `@reference` or `@splitQuery` is `CLAIMS_CONFLICT`, and the `REFERENCE` and `SPLIT_QUERY` contenders exist only at construct coordinates, so no existing schema changes. `REFERENCE_WITHOUT_TARGET_TABLE` in the same rule skips a coordinate carrying `@construct`, so the author sees one refusal. The fact document pins that a construct field has no producer candidate, a `NESTED` reader and no `FIELD_WITHOUT_FETCHER`.
- **What it may return.** `@construct` on a list field, on a field returning a `@table` type, or on one returning an interface, union, scalar or enum is `CONSTRUCT_TARGET_INVALID`, a new error at `occurrence-constructs`, the detail naming what the field returns.
- The mapping is captured as every `argMapping` is (`GraphitronArgMappingEntries` reads any argument of that name): `graphitron_ast_argmapping_pair_entry` rows with `target_kind` `NAME`, and a `graphitron_argmapping_site` row with `directive_name` `construct`, owner `argMapping`, kind `ROOT`, as `@routine`'s.
- **The default context is stated once, as a fact.** `graphitron_argmapping_site` gains a generated `default_context` (a `CASE` over `directive_name`: `SOURCE` for `construct`, `ARGUMENTS` for the others); `graphitron_argmapping_pair` gains the resolved `context`, whether it was `WRITTEN` or `DEFAULT`, and the path with the sigil stripped. Converting `@routine`'s `$source.` readers (`graphitron-model/src/main/java/no/sikt/graphitron/model/derive/Steps.java`, `occurrence-producers/graphitron_occurrence_routine_parameter_rule.sql`, and the `LIKE '$source.%'` in `occurrence-producers/graphitron_occurrence_routine_parameter_defect_rule.sql`) onto the fact is in scope if it stays mechanical, and filed as a follow-up otherwise.
- `graphitron_element_slot` and `graphitron_occurrence_construct_slot` (above), each declared in `meta_relation` and staged by its owning stage, which prunes its own slice; the prune is the root `ON DELETE CASCADE` collects a removed construct's rows from.
- **R1220's refusal moves to the occurrence.** `NODE_ID_FOREIGN_NOT_ROW_FIELD`'s "not on a @table type" arm in `binding-claims/graphitron_binding_claim_foreign_entry_defect_rule.sql` judges the declaration. Its "not an output field" and "beside @reference" arms stay; the table arm moves to an occurrence entry-defect rule at `occurrence-bindings`, which reads the occurrence's source and its table (written at `occurrence-source-claims` and `occurrence-depths`, both upstream), refusing a foreign node id field wherever its occurrence's source is not a table row. A nesting occurrence's source is its parent's row, so a foreign `@nodeId` on a nesting type under a `@table` parent is admitted. `NodeIdEncoderQuery.readForeign` assumes every occurrence of one declaration reads the same parent table (lines 90-118), which holds for a field on a `@table` type and not for a nesting type's field; it is not called for a nesting type's field until R1228 emits it, and the deferral below keeps that so.

### Sequencing: the store half first

Workable now, before R1228's emission: R1228's absence relations (`graphitron_occurrence_absence_column`, `graphitron_occurrence_nesting_absence`) are on trunk (2026-12-03). The store half is the directive and its conflicts, the default context, the slot relation and its readers, the construct translation, the type-matching rule and every refusal, the node id absence arm (§ Presence), and the `@routine` conversion.

Until emission lands, two deferrals of basis `UNSUPPORTED` hold the shapes the walk cannot emit (`defects-as-facts.adoc` § supertype: "the generator cannot emit this yet" is a deferral in the store). A stored refusal stops the walk (`GraphQLRewriteGenerator.java`, lines 533-541), so the walk never sees either shape:

- `CONSTRUCT_EMISSION_DEFERRED` at each `@construct` occurrence;
- `NODE_ID_FOREIGN_NESTING_DEFERRED` at each foreign `@nodeId` occurrence under a nesting occurrence, the shape the moved `NODE_ID_FOREIGN_NOT_ROW_FIELD` now admits.

Both come off whole, in the change that lands this item's emission (§ Emission). Nothing is lifted type by type, because nothing is migrated: `@construct` is new and a foreign `@nodeId` on a nesting type is refused today, so no existing schema reaches either shape and the walk has no version of them to hand over (Alf, 2026-12-03).

After that, one case is left: a construct whose parent unit the store does not emit. `ProjectionFlip` (`no.sikt.graphitron.emit`) decides, in the generator, which units and nesting types the store emits, from the emitter's own results; a unit it holds back is the walk's, and the walk cannot fill a slot from a column of another name. So the generator refuses a `@construct`, and a foreign `@nodeId` on a nesting type, whose parent unit `ProjectionFlip` does not flip, naming the reason it gives (a `ProjectionEmitter.Refusal` of the unit, or the census reason). This refusal is the generator's rather than the store's, since the verdict it reads is computed in Java and not stored; that is acceptable because the change is additive: it can stop only a schema that has just taken up one of these shapes, never one that generates today (Alf agreed, 2026-12-03).

### Emission, through R1228

Nothing in the walk changes. The parent's projection unit, emitted from the store by R1228, selects each filling column under an alias made of the nesting occurrence's result-key path and the slot (`saksbehandler` then `subjekt_id` under `Sak`), so two nesting fields of one type in one row do not collide. The alias is declared once by R1228's "A result column's alias is declared once"; if R1228 orders that node behind its blocked "A projection's SQL names read like the schema", this item's emission waits with it. The nesting type's fetchers and every parent unit reaching it are emitted from the store together, as `ProjectionFlip` decides, and a construct's nesting type is never left to the walk (§ Sequencing); the store's nesting fetcher is `ProjectionEmitter.nestingFetcher`, which returns `null` where the occurrence's `ABSENT$<chain>` flag is set and the source otherwise, and the units go to `ProjectionEmitter.PACKAGE`. Reading a column field by its slot is this item's, left to it by R1228: each field fetcher under a nesting type reads through the filling column's `Field` under that alias. `ProjectionFlip` holds back a nesting type reached by a nesting field nested in another (`Reason.INNER_NESTING`), which matches this item's deferral of inner nesting under a construct; R1228 holds that reason open for Alf and Filip (an inner nesting field's absence flag is keyed per occurrence while its fetcher is one per definition), and lifting `CONSTRUCT_FIELD_UNSUPPORTED` for inner nesting waits on the same answer. The walk's per-type nesting fetchers and `compareNestedFieldsShape` go with R1228's flip.

### Refusals

Reused codes, each gaining an arm or a widened statement:

- `CLAIMS_CONFLICT`: `@construct` beside another claim, `@reference` or `@splitQuery` (§ Capture, conflicts and store), at `path-claims`.
- `ARGMAPPING_PATH_UNRESOLVED`: a right-hand side naming no column of the parent's table, its guidance fragment extended for `$source` at a construct, at `occurrence-bindings`, where the source table is known; it skips an occurrence `CONSTRUCT_SOURCE_UNSUPPORTED` covers, so a non-table source draws that deferral alone.
- `ARGMAPPING_PARAMETER_UNKNOWN`: a left-hand name that is no slot of the target, at `occurrence-constructs` (the slots are not known at `argmapping-pairs`, which runs at capture), its statement widened to a constructed type's slot.
- `PARAMETER_UNFILLED`: a slot of the target the mapping does not fill, reported at the `@construct`, where the author fixes it, the slot in a detail row (Alf agreed, 2026-12-02), at `occurrence-constructs`. `COLUMN_UNRESOLVED` stays the refusal of a plain nesting field's slot that no parent column of its name fills.
- `CONTEXT_SITE_UNSUPPORTED`, `PARENT_KEYS_SITE_UNSUPPORTED`, `TENANT_SITE_UNSUPPORTED`: as today, their guidance naming `@construct`.

New codes:

- `CONSTRUCT_TARGET_INVALID` (error): a list, a `@table` type, or no object type returned, at `occurrence-constructs`.
- `NESTING_SLOT_TYPES_DIFFER` (error): fills of one slot of differing types, at `occurrence-depth-defects`.
- `CONSTRUCT_SOURCE_UNSUPPORTED` (deferral): `@construct` where the occurrence's source is not a table row, until record and service parents are taken up, at `occurrence-bindings`, which reads the source.
- `CONSTRUCT_FIELD_UNSUPPORTED` (deferral): a field of a constructed type that reads no slot, inner nesting included, at `occurrence-constructs`.
- `CONSTRUCT_SIGIL_UNSUPPORTED` (deferral): `$session`, `$scope` or `$result` on a construct's right-hand side.
- `CONSTRUCT_EMISSION_DEFERRED` and `NODE_ID_FOREIGN_NESTING_DEFERRED` (deferrals): until emission lands, then removed whole (§ Sequencing), at `occurrence-bindings`.

One refusal is the generator's, not the store's: a `@construct`, or a foreign `@nodeId` on a nesting type, whose parent unit `ProjectionFlip` does not flip, named with the reason it gives (§ Sequencing).

Each new code gets a guidance fragment under `model/defects/` and a fact document under `defects/`.

### Tests

- fact documents: one per new code, and the reused codes as cases in their existing documents. The construct case is the Personbruker stub under two parents whose key columns differ in name, with a plain field and an `@field(name:)` slot, pinning the slots, the bindings each parent's fill resolves to, the translation rows, and each occurrence's absence columns from the node id arm. It sits under `defects/` with the emission deferral until generation works (`testing.adoc` § "Where an example goes") and moves to `scenarios/` when the deferral comes off. A plain nesting type under two parents whose columns disagree in type pins `NESTING_SLOT_TYPES_DIFFER`.
- unit, when emission lands: a construct case in the nesting-fetcher unit test R1228 adds, compiling the aliased slot select and the fetcher reading it back (`testing.adoc` § Unit tier).
- pipeline, when emission lands: the generator's refusal of a construct under a parent unit `ProjectionFlip` holds back, its reason named (`testing.adoc` § "Pipeline tier").
- execution, when emission lands: a construct case in `ProjectionEmitterExecutionTest` (`@ExecutionTier`, on PostgreSQL), and a scenario test in `graphitron` as `ChildOutcomeExecutionTest` does: under each parent the stub's `id` equals the encoder's own `encode` for that parent's key, the stub is `null` for a null key under each parent, and a list of parents costs one query (`QUERY_COUNT`).

### Documentation

- a reference page `docs/manual/reference/directives/construct.adoc`: slots, the default context, one stub type under several parents, the matching-type rule, what a constructed type may hold;
- `docs/manual/how-to/map-types-to-tables.adoc` § "When a single object resolves to `null`": a constructed object is `null` where the columns filling its slots are. R1228 rewrites this section to the settled rule at its first flip that changes an answer; this item adds the construct case to that text, and if it lands first, states the construct case beside the section as it then stands;
- the manual's nesting type documentation: a nesting type's fields read slots named by their columns, and the parent fills them;
- `routine.adoc` § "Where a parameter takes its value": a bare name is an argument as `@routine`'s default context, the rule stated beside `@construct`'s;
- `nodeId.adoc`: a foreign `@nodeId` on a nesting type reads its key slots;
- `federation-keys.adoc`: a stub built by `@construct` instead of a view and a `@reference`;
- the regenerated directive-support report.

### Not delivered here

- The `@node(typeId:, keyColumns:, resolvable: false)` shorthand standing for the stub's `id` field and its `@key`, and with it the slots of a type-level `@node`. Alf: "we might want to support".
- `@construct` where the occurrence's source is a record or a service's result.
- Fields of a constructed type that read no slot, inner nesting levels among them.

### Relation to R1220 and R1228

R1220 encodes another subgraph's node id as a scalar `ID` from the row's columns; this builds the object around it, so the supergraph can resolve the owner's fields. R1228 moves projection and fetchers onto the store, which is what lets a slot be filled from a column of another name.

### Revision (2026-12-02, at take-up)

Reopened from Ready by the implementing session before any code, after the take-up consultation with the principles architect found the signed plan leaning on code production does not run: `ProjectionEmitter` is censused but not called outside tests, `graphitron_argmapping_step` resolves argument paths and not `$source` (that is `Steps.java`), and R1220's handoff to the walk is keyed by declaration. A second round with the architect on the rewritten plan followed. Changed against the signed plan, by Alf's direction unless said:

- a construct is a nesting occurrence; the nesting type's fields read slots named by their columns, the query reaching it fills them, and a mismatch is refused (Alf);
- every column filling one slot has a matching type, and the fetcher reads through a column instance (Alf);
- emission waits on R1228 (Alf), the store half lands first behind `UNSUPPORTED` deferrals (the architect's reading);
- the null rule is Alf's settled absence rule of 2026-12-02, recorded on its own and delivered by R1228, which this item reads; the separately filed R1234 is discarded;
- no new `target_kind`, no sibling binding and no fill relation: the existing per-occurrence bindings are the fill, a per-element slot relation replaces two inline spellings, and the construct translation is the one new per-occurrence fact (the architect's reading, within Alf's "an extra relation for the construct parts");
- the default context is a stored fact on the argMapping site and pair, rather than read off the raw string (the architect's reading);
- `NODE_ID_FOREIGN_NOT_ROW_FIELD`'s table check moves from the declaration to the occurrence's source.
- the emission deferrals come off whole when emission lands, and a construct under a parent unit the store does not emit is refused by the generator; `@construct` being additive, nothing is lifted type by type (Alf, 2026-12-03).

An internal review on 2026-12-03, before the hand-off, settled what the plan had left open: the keys, owners and stages of both new relations, every reader of the slot, how its conflicts are found without a claim, the refusals of a construct's target, the named codes, and the per-type lifting of the deferrals. Inner nesting under a construct is deferred rather than filled through the outer mapping.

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

### Round 3 (session_01WkW2JGodTf9HW9JxiJyTNW, 2026-12-03): signed off

Question 1: what changes for a consumer is clear. A field returning a table-less object, typically a federation stub, takes `@construct(argMapping: "slot: column")` and is filled from the parent row's columns, so one stub type serves several parents whose columns are named differently, it answers `null` where the filling key is null, and Opptak's one-column view and its foreign keys can go. The outcome can be reached. The store half rests on relations and stages already on trunk (R1228's absence relations, `binding-claims` running before `occurrences`, `argmapping-pairs` at capture), and generating code waits on R1228, which is In Progress, behind deferrals a stored refusal enforces.

Question 2: the plan extends shapes the tree already has. A construct field is a nesting occurrence as the nesting rule derives it, with no claim. The existing per-occurrence bindings are the fill. One per-element relation replaces two inline spellings, and one per-occurrence relation carries the construct translation. Conflicts are one more contender arm beside the routine path element's. I would hand it to an implementer as written.

Non-blocking:
- No unique constraint on `graphitron_occurrence (graph_name, coordinate, element_coordinate)` exists yet. The construct-slot foreign key needs one added, which is cheap since the primary key's columns are a subset.
- `occurrence-producers/graphitron_occurrence_routine_parameter_rule.sql` does not read `$source` (it binds root parameters only). The optional `@routine` conversion touches `Steps.java` and the defect rule's `LIKE '$source.%'`, not this file.
