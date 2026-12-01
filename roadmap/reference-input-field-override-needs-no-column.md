---
id: R1213
title: "A @condition on an argument or input field with a @reference path is never called, and under override it still demands a column"
status: In Progress
bucket: bug
priority: 3
theme: classification-model
depends-on: []
created: 2026-11-27
last-updated: 2026-12-01
---

# A @condition on an argument or input field with a @reference path is never called, and under override it still demands a column

## Goal

An argument or input field that carries a `@reference` path and its own `@condition` has its method called on the table the path reaches, inside a correlated `EXISTS` that ties that table to the row through the path. With `override: true` it needs no column. Today, on trunk, the method is not called at all, whether or not a column is named; under `override: true` the implicit `column = value` comparison the override should suppress is generated in its place. An input field of this shape that names no column is refused at build time, and an argument of this shape that names no column builds with no filter at all. A column miss without the override stays refused as today.

The shape, from the sis port (an input consumed by `Query.evuKursSoknader`, whose table is `KURSSOKNAD`):

```graphql
input QueryEvuKurssoknaderFilterInput {
  personenErDod: Boolean @reference(path: [{table: "DELTAKER"}, {table: "PERSON"}])
    @condition(condition: {className: "no.fellesstudentsystem.kjerneapi_service.conditions.PersonConditions",
                           method: "personErDodFilterCondition"}, override: true)
}
```

```java
public static Condition personErDodFilterCondition(Person person, Boolean personenErDod)
```

When this lands the field builds as written, and the generated condition is a correlated `EXISTS` over `DELTAKER` and `PERSON` that calls `personErDodFilterCondition` with the `PERSON` alias and the field's value, and nothing else. Adding `@field(name: "STATUS_DOD")` changes nothing in the generated code. Leaving out `override: true` (with the column named) makes the same `EXISTS` also compare `PERSON.STATUS_DOD` to the value. The comparison and the method then hold on the same `PERSON` row.

Two neighbouring shapes also change:
* A `@nodeId` input field without override that carries its own `@condition` gets the same single `EXISTS`. On a to-many path, the comparison and the method must now hold on the same row. Today each has an `EXISTS` of its own.
* A `@condition` on an element field of a list of input objects, reached over a `@reference` path, stays refused at build time, as `LIST_ELEMENT_CONDITION` already refuses every `@condition` on a list element (see Implementation notes).

## Reported by the sis port, on RC58 (`f6e16dd53`)

Relayed by the sis porting session on 2026-11-27, verified there by a build:

* The build refuses the field: `Input field 'QueryEvuKurssoknaderFilterInput.personenErDod': no column 'personenErDod' reachable via @reference path; did you mean: PERSONNR, PERSON_ALDER, STATUS_DOD, PLNR, KJONN`.
* Naming any column of `PERSON` through `@field(name:)` passes, and on RC58 the generated code is the same whichever column is named: the method is called on the `PERSON` alias and no named column is read.
* sis carries 101 such placeholder declarations across 8 distinct fields, which mislead: `Boolean` fields name `String` columns (`EMAILADRESSE`, `UTDREGID_SPESIFIKASJON`), `undervisningsenhetErApen` names `STATUS_LUKKET`, and `personErDodFilterCondition` actually reads `STATUS_DOD` on another table.

RC58 predates `f34cef0`, after which the filter conditions are emitted from the *store* (the fact database a build captures the schema into) rather than from the *walk* (the older classifier that turns each schema field into a model carrier). The placeholder workaround that works on RC58 does not work on trunk; see the next section. A sis upgrade past `f34cef0` would silently replace each of the 101 method calls with a comparison against the placeholder column.

## What trunk does (probed at `f0caaec`)

A throwaway pipeline probe captured five shapes on sakila into the store, then read them with `ConditionQuery.read` and rendered them with `ConditionEmitter.emit`, the pair `ConditionUnitRenderer` drives in a real build. Each shape is a field on `Query` returning `[Customer!]!` (table `customer`), with `@reference(path: [{key: "customer_address_id_fkey"}])` and `@condition` calling `InputFieldConditionFixtures.addressDistrictAlberta(Address, Integer)`. The store raised no defect for any of them.

| Shape | Walk | Store-emitted condition |
|---|---|---|
| input field, `@field(name: "address_id")`, override | admitted (`ColumnBackedReferenceField`) | `EXISTS(address … address_id = value)`; the method is not called |
| input field, same, no override | admitted | the same; the method is not called |
| argument, `@field(name: "address_id")`, override | admitted (`ColumnBackedArg`) | the same; the method is not called |
| input field, no column, override | refused, "no column … reachable via @reference path" | no condition at all |
| argument, no column, override | admitted (`ConditionOwnedArg`, no path) | no condition at all: the field is unfiltered |

The store's capture is already right. For all five, `graphitron_occurrence_condition` holds the call at `bound = public.address`, the table the path lands on, with `override_written` set where written. The occurrences without a column carry a `TABLE` binding at `public.address`, and the four overrides are in `graphitron_occurrence_overridden`. The loss is in the read:

* `ConditionQuery.read` keeps a call only where `cc.BOUND.eq(rbBound).or(cb.KIND.eq("NODE_ID"))`: bound at the row's own table, or a node id's. It reads a call's join steps (`callTargets`) only for `NODE_ID` calls. A call bound where a `@reference` path lands is neither, so it is dropped.
* The term suppression an override owes is driven by the applied calls (the `overriding` filter in `ConditionQuery.read`), so a dropped call also leaves its occurrence's implicit term standing.
* `ConditionEmitter.emit` reaches over a call's steps only when `onNode`; every other call is handed `table`.
* `graphitron_occurrence_condition_signature_rule` evaluates the same `cc.bound = rb.bound OR cb.kind = 'NODE_ID'` predicate to decide `takes_context` and `takes_session`.

The node-id arm is already the rule this item needs ("a call is applied at the table its occurrence's path lands on, reached over that path"), limited to one binding kind. The fix lifts the limit.

## Implementation

**Store: the conditions a field's filter applies are a stored fact, the sibling of its filter terms.** Three places ask which condition calls apply for a field's rows on a table: the `calls` and `callTargets` multisets in `ConditionQuery.read`, and the `applied` CTE of `graphitron_occurrence_condition_signature_rule`. Each spells it out for itself. Per `docs/architecture/explanation/fact-model.adoc` § "Every relation has a grain; derived facts are stored, and a view stays trivial", a derivation with a second reader gets a relation, and no view reads another view. So the answer is stored once, by the stage that owns the condition calls, and all three read it.

* **The relation:** `graphitron_occurrence_filter_condition`.
  * **Grain:** *a row input's path need, from a table the field's rows are on, that lands where the row input's own `@condition` is applied.* A *row input* is an argument or input field read under a field's rows (`graphitron_occurrence_row_input`). A *need* is one type an occurrence must reach, with the table it starts on and the table it lands on (`graphitron_path_need_table`).
  * **Precedent:** it is a subtype of the need on the need's own key, as `graphitron_path_need_table` is of `graphitron_path_need`. `fact-model.adoc` § "Every relation has a grain; derived facts are stored, and a view stays trivial" asks for this: a derived fact at a grain some relation already keys hangs under that relation and states more about the same thing. It is also the condition sibling of `graphitron_occurrence_filter_term`, which is the row input's subtype in the same way.
  * **Key:** `(graph_name, coordinate, target_type)`, the need's key. The need fixes its row table (its start) and its landing, so one row per need is the finest grain and nothing else needs to be in the key. A node id landing on several node tables from one row table has one need per node type, so it is several rows here too.
  * **Columns beyond the key:** the row table (`table_source_name`, `table_schema`, `table_name`), copied from the need's start, and `bound`, the table the call is applied at, as `graphitron_occurrence_condition` spells it. All NOT NULL.
  * **Foreign keys,** each `ON DELETE CASCADE`:
    * to `graphitron_path_need_table` on `(graph_name, coordinate, target_type, start_source_name, start_schema, start_table)`, so the row-table copy cannot disagree with the need's start. That target is a new `UNIQUE` superkey on `graphitron_path_need_table`, the same device `graphitron_path_need` uses with `UNIQUE (…, start_kind)` so a subtype row can only hang under a need of its kind;
    * to `graphitron_occurrence_row_input` on the row input and the row table;
    * to `graphitron_occurrence_condition` on `(graph_name, coordinate, bound)`.
  * **What it does not restate:** the join. The steps stay in `graphitron_join_path_step`, read by need as `ConditionQuery`'s `steps` already does.
* **Why a new relation:** no existing relation can take this fact as a column at its grain. `graphitron_path_need_table` is at the grain, but a need whose landing carries no `@condition` of its occurrence has nothing to say here, and a nullable `bound` on every need would be a fact about a few rows spread across all of them. `graphitron_occurrence_condition` is keyed per occurrence and applied table, with no need. `graphitron_occurrence_filter_term` has neither the need nor the applied table.
* **Several needs on one row table landing on one `bound`.** A field whose target is a single-table interface gives each argument one need per member (`graphitron_path_need_claim_argument_member_rule`, `graphitron_path_need_claim_argument_copy_rule`), each starting and landing on the interface's table. A row input there with its own `@condition` is one row per member here. Where they reach `bound` by the same steps, as they do when one `@reference` or no path is written, they are one predicate stated more than once. The read collapses them (below). They can reach it by different steps only through per-type paths: `@referenceFor(type:)` on an input under that field. The store does not refuse it there today; `REFERENCE_FOR_MISPLACED` judges output fields only, and `referenceFor.adoc` calls the input case inert. Applying both paths would AND two joins over every row, and picking one would decide between two paths the author wrote. So that case is refused, see `FILTER_CONDITION_PATHS_DIVERGE` below, and the read never compares steps.
* **The rule:** `graphitron_occurrence_filter_condition_rule` reads stored relations only. Its predicate is one equality: a row input's need is in the relation where it lands on the `bound` of a call of the same occurrence. The landing is `graphitron_join_path`'s target for a need that writes a path, else the need's own landing.
  * `PathNeeds` gives every row input a need per target type from its start table. For a row input with no path, that need lands on its start, so a call bound at the row's own table and a call bound where a `@reference` path lands are the same rule. Neither needs a disjunct.
  * The node-id case dissolves into this rule. Today's `cb.KIND = 'NODE_ID'` disjunct and the `graphitron_occurrence_node_id` landing match in `callTargets` both become the landing equality.
  * The field's own `@condition` is not a row input. It stays the key equality it already is: `cc.coordinate = rb.coordinate AND cc.bound = rb.bound`.
* **Owner:**
  * **Stage:** a new step of `OccurrenceBindings`, after `OccurrenceConditions`' write and sweep and before `OccurrenceConditionSignatures.derive`. The condition calls are this stage's already.
  * **Mark and sweep:** by `touched_at`, like its neighbours.
  * **Registration:** declared in `meta_relation`, and registered in `RelationRegistrationGateTest` as `Arm.DERIVED`, as `graphitron_occurrence_filter_term` is.
* **The readers:**
  * `graphitron_occurrence_condition_signature_rule`: its `applied` CTE reads the new relation on the field's row table, unioned with the field's own calls. Its `GROUP BY` already collapses several needs to one row per field and table.
  * `ConditionQuery.read`: its `calls` multiset drives from the new relation for the row input calls, plus the field's own calls by key. Each row input call carries its `target_type`, and its steps are read by `(coordinate, target_type)`.
  * What goes: the `callTargets` multiset, the `cc.BOUND.eq(rbBound).or(cb.KIND.eq("NODE_ID"))` filter, and the `k.value8().size() == 1` guard that gives a call with several targets no steps. With `target_type` in the key, every row names exactly one need.
* **Override suppression:** works unchanged. The call is now applied, so the `overriding` filter removes its occurrence's terms.

**Read and emitter: a term and its occurrence's own call over a path share one `EXISTS`, paired by key in the read.**

* **Why one `EXISTS`:** an occurrence that is not overridden contributes both its implicit term and its own call. When it reaches its table over a path, both must hold on the same far-side row. With two `EXISTS` on a to-many path, the term and the method could be satisfied by different rows, and the occurrence states one path, not two.
* **This is new structure.** Today `ConditionEmitter.emit` renders each term in its own `reached(...)` `EXISTS` over its own `hops(...)`, and a node-id call in another over aliases from `fresh(...)`.
* **The pairing is decided in the read, by key:** a term and a call pair where they share the occurrence and the need (`target_type`, which fixes the row table), and the need has steps. The `terms` multiset already carries each term's `target_type`, read off the need starting on the row table.
  * `ConditionQuery.Term` carries its paired `Call` as an optional component, and a paired call is not repeated in `Row.calls`.
  * Unpaired calls stay in `Row.calls`. These are the field's own calls, calls at the row's own table, and override calls whose term the override removed.
* **Several needs, one predicate: the read collapses by key.** On a row table, the read keeps one call per row input occurrence and `bound`, and with it one paired term, the first need by `target_type`. It compares no steps. The rows it drops reach `bound` by the same steps, since `FILTER_CONDITION_PATHS_DIVERGE` refuses the build otherwise. So the method is called once, and a term paired with it is compared once. `fact-model.adoc` § "Every relation has a grain; derived facts are stored, and a view stays trivial" asks for this split: the fact is stored at its finest grain, and the reader collapses it. A term with no call of its own is read one per need as today. That is not this item's to change.
  * The emitter renders a paired term as `reached(steps, hops, and(compare, invoke))`: one set of hops, the method handed the last hop's alias.
* **Node ids follow the same rule.**
  * A node-id term with a paired call is rendered over the need's steps beside its call. The need lands on the node's own table, so the id's key decodes there. It is not decoded onto key columns the row's own table carries (`decodeOnto(...).own()`), which is what that term does today when it has no call.
  * On a to-one path this changes the emitted code and not the rows selected. On a to-many path, a node-id occurrence without an override that carries its own call now selects only rows where the term and the method hold on the same far-side row. That is a deliberate behaviour change, recorded in the docs and pinned by the to-many execution test below. The commit that lands it is a `fix`.
* **A list term** compares with `.in(...)` inside the shared `EXISTS`. Nothing structural changes for it.
* **Presence guard:**
  * A call reached over a path is emitted only where its occurrence carries a value. An omitted field, an explicit `null` and, for a list, an empty list contribute no predicate, and the method is not called. The `EXISTS` is a semi-join, and an absent filter must not drop the rows with no far-side match.
  * A paired call takes its term's guard.
  * An unpaired call over a path is guarded on its own occurrence's value. That is null, plus empty for a list, which today's node-id arm (`!= null` only) lacks. A value declared non-null on every step of its path needs no null check.
  * A call at the row's own table keeps today's behaviour: it is called whatever the value. The method sees the null, and existing methods rely on that.
* **A call on an element of a list of input objects, reached over a path,** is refused at build time with a new store defect, `LIST_ELEMENT_CONDITION_OVER_PATH_UNSUPPORTED`. It has its `defects/` page and a near-miss fact document, per `docs/architecture/explanation/defects-as-facts.adoc` § "Adding a defect".
  * `list(...)` renders an element's comparisons as row values, and an element's own method over a path would need an `EXISTS` per element, which this item does not build.
  * **Check first** whether any such shape, node id or not, builds and selects correctly on trunk today: a fact document or the sakila example. If one does, the defect is narrowed to what does not work, since a defect on a working schema is a regression.
* **Two needs of one row input that reach one `bound` from one row table by different steps** are refused at build time with a new store defect, `FILTER_CONDITION_PATHS_DIVERGE`. It is reported at the row input's `@condition`, and its detail names the row table and the types whose paths differ.
  * The rule is SQL over stored relations, an arm of `graphitron_occurrence_binding_entry_defect_rule`: two rows of `graphitron_occurrence_filter_condition` with one coordinate, row table and `bound` whose needs differ in step count, or at some position in the table a step reaches (`graphitron_join_path_step`) or the column pairs it joins on (`graphitron_join_path_step_column`).
  * It is narrow by construction: it needs a field whose target is a single-table interface, an input under it carrying its own `@condition`, and a `@referenceFor(type:)` on that input whose path differs from its siblings'. `referenceFor.adoc` already says `@referenceFor` means nothing on a single-table consumer, so no schema that works today is refused. The same check-first applies as for the list defect above.
  * It has its `defects/` page and a near-miss fact document, per `defects-as-facts.adoc` § "Adding a defect".

**Walk: stop refusing, add nothing.** The walk only admits now; it renders no condition code, and its carriers are a surface being drained (`docs/architecture/explanation/pipeline-overview.adoc` § "Classification gathers").

* `BuildContext.classifyInputField`, `@reference` arm: on a column miss, read the field's own `@condition` as the plain arm below it already does. With `override: true` return `InputField.ConditionOwnedField(cond, Optional.empty())`; otherwise keep today's `Rejection.unknownColumn` with today's message. The carrier carries no path; the store holds it.
* `FieldBuilder`'s argument arm already returns `ConditionOwnedArg` here and needs no change.
* Before relying on the carriers being inert, establish that no walk-side consumer still renders a condition from `ConditionOwnedField` or `ConditionOwnedArg` for a reference-path occurrence (`TypeFetcherGenerator`, `ParentSourceBinding`, the plan's `ConditionCommands`). If one does, it hands the method the row's table, and the item routes it to the store's rendering rather than teaching the walk the path.

**Not in this item.** The walk's `FkTargetConditionFilter` wrap and the `@reference` + override + column-hit case still minting `ColumnBackedReferenceField` are left alone. Neither affects emitted code once the store applies the call, and retiring them belongs to the walk's drain.

## Tests

* **Store scenario.** Extend `graphitron-model/src/test/resources/facts/scenarios/condition-filter.graphqls` with the five shapes above, plus a two-hop path (`customer` → `address` → `city`) with no column under override (the sis shape), and a to-many path from `customer` (a reverse key, for example into `rental`) both with and without override. Claim the `graphitron_occurrence_filter_condition` rows: for each occurrence, the row table, the `bound` it is applied at and the `target_type` it is reached over. That pins the pairing key at the pipeline tier. Claim too that a plain argument's `@condition` with no path has its row there, applied at the row's own table.
* **Several needs on one table.** The same scenario gains a root field returning a single-table interface over sakila's `content`, typed as `discriminated-interface.graphqls` types it (`Content`, `FilmContent`, `ShortContent`). It has an argument with its own `@condition` and no path, and an input field with its own `@condition` over `@reference(path: [{key: "content_film_id_fkey"}])`. Claim two `graphitron_occurrence_filter_condition` rows for each, one per member type, with the same row table and `bound`. `ConditionEmitterExecutionTest` checks that the emitted condition calls each method once and selects as the method alone does. The fixture is a new `InputFieldConditionFixtures` method taking sakila's `Content` table.
* **Near miss.** `facts/defects/filter-column-unresolved.graphqls` gains an input field with the path, its own `@condition` without override and no column; it still draws `COLUMN_UNRESOLVED`. A walk test (`GraphitronSchemaBuilderTest`, beside `plainInput_overrideFalseWithoutMatchingColumn_stillFailsTheBuild`) pins today's "no column … reachable via @reference path" message for the same shape. A second near-miss document holds a list of input objects whose element field carries a `@reference` path and its own `@condition`, and draws `LIST_ELEMENT_CONDITION_OVER_PATH_UNSUPPORTED`. Its passing sibling is the same element field without the path. A third holds the single-table interface field above, whose input field adds `@referenceFor(type: "ShortContent")` with a path landing on `film` by other steps (for example `content` → `film` → `inventory` → `film`), and draws `FILTER_CONDITION_PATHS_DIVERGE`. Its passing sibling is the `@referenceFor` path equal to the `@reference` one.
* **Walk admission.** `GraphitronSchemaBuilderTest`, beside `plainInput_overrideTrueWithoutMatchingColumn_classifiesAsConditionOwnedField`: the `@reference` input field with no column under its own override classifies as `ConditionOwnedField`.
* **Emitted code runs.** `ConditionEmitterExecutionTest` (it reads the `condition-filter` scenario) compiles the emitted conditions and selects through them against PostgreSQL. Each shape is checked with a value, with `null` and with the field omitted. With a value, the customers selected are those whose address (or city) the method accepts. With `null` or omitted, every customer is selected. The non-override shape selects the customers that satisfy both the term and the method on the same address. The to-many shape is the one that tells one `EXISTS` from two, since on the to-one paths above both select the same rows. Seed data where one far-side row satisfies the term and another satisfies the method, and assert that the customer is *not* selected. Add a node-id occurrence without override, with its own call, on a to-many path, with the same check. New fixture methods in `InputFieldConditionFixtures` (`graphitron-sakila-service`) cover a typed `City` parameter for the two-hop case, and a `Table<?>` parameter whose predicate only holds on the landing table, so a method handed the row's table fails the test rather than compiling and passing.
* **Existing node-id coverage.** `NodeIdOverrideConditionFkTargetPipelineTest` and the sakila example's `ConditionExecutionTest` stay green in what they select. Where one of them pins the emitted code of a node-id term with its own call, its expectation changes to the single `EXISTS`, and that change is reviewed as the deliberate one named under the emitter rule above, not regenerated in bulk.
* **Store relation hygiene.** The new relation passes the store's existing gates for a stored relation (registration, grain sentence, owner), with no new gate added.

## Documentation

* `docs/manual/reference/directives/condition.adoc`: generalise the `@nodeId(typeName:)` bullet ("binds the condition method's table parameter to the FK-*target* table") to any argument or input field with a `@reference` path: the method's table parameter is the table the path reaches, the predicate is a correlated `EXISTS` over the path, and the presence rule applies. Extend the argument-level `override: true` bullet, which says the argument then needs no column, to input fields and to `@reference` paths, the path still choosing the table. State the one-`EXISTS` rule: an input field's implicit comparison and its own method, reached over one path, must hold on the same row the path reaches. Say on the `@nodeId` bullet that this now holds for node ids too. Say that a method on an element of a list of input objects cannot be reached over a path.
* `docs/manual/how-to/condition-cascade.adoc` (two places) and `docs/architecture/reference/argument-resolution.adoc` say a field that resolves on no column of a consumer's table fails the build. Each gains the exemption: unless the field's own `@condition(override: true)` owns its predicate.
* `docs/manual/reference/directives/reference.adoc`: check its statement of what a path on an argument or input field does and align it with the above.

## Neighbours

* R1139 admits an argument that matches no column under a *field-level* override, and R1205 drops the route demand for an unrouted `@nodeId` under a field-level override. Both read "an override at or above the occurrence owes no column or route" from `graphitron_occurrence_overridden`, as `COLUMN_UNRESOLVED` already does. That half is shared, and the store side of it already holds for this item's shape. This item adds the other half, which they lack: where the leaf's own method is applied when the leaf has a path. The items stay separate.
* R1092 is the non-override sibling: an input field's `@condition` without override drops the implicit predicate it demands a column for. After this item, the `@reference` case of R1092 is covered by the one-`EXISTS` rule above; R1092's non-path case is untouched.

## Other solutions we've considered

* **Mint `ColumnBackedReferenceField` without a column** (the reporter's suggestion). Its compact constructor requires a column, and it is also a lookup key and a write column, so a column-less instance breaks invariants other consumers rely on. It also fixes nothing on trunk, where the walk renders no condition.
* **Give `ConditionOwnedField` and `ConditionOwnedArg` a join path** so the walk carries the path to its filter assembly. This extends two retiring carriers with a fact the store already holds for each occurrence, and, the walk no longer rendering conditions, delivers nothing.
* **Re-spell the applied-call predicate in each reader**, generalised alike in `ConditionQuery` and the signature rule and pinned together by a test. This is the two-spellings shape `fact-model.adoc` § "Every relation has a grain; derived facts are stored, and a view stays trivial" names: a test notices drift only after it happens.
* **A shared view both readers read.** The signature rule would then read a view, and no view reads another view (same section).
* **Pair a term with its call in the emitter**, grouping by coordinate and comparing steps. That decides in the emitter something the store states by key.
* **Key the relation per applied table, `(coordinate, row table, bound)`, and pick one need** where several land on one `bound`. That key is coarser than the fact: on a single-table interface it holds one row per member need. Picking one, say the least `target_type`, decides between paths the author may have written differently, and records nothing about the choice (`fact-model.adoc` § "Provenance"). Per need, the store holds every need, a defect states the one conflict, and the read collapses by key.
* **Collapse in the read by comparing steps.** That would decide in Java whether two needs share a path, a fact the store can state. It is stated in SQL instead, as `FILTER_CONDITION_PATHS_DIVERGE`.
* **Keep node ids on two `EXISTS`.** That would keep a node-id special case in the read or the emitter, which is the special case this item removes. Separately, the to-many semantics of two `EXISTS` is the defect this item fixes for every other binding.
* **Split the column-hit regression into its own item.** It has the same root cause and the same fix site as the column-miss case, and fixing the read for one fixes it for the other. One item, with the column-hit shapes in its tests, is the honest scope.

## Implementation notes

Where the implementation departs from the plan above, and why.

* **No `LIST_ELEMENT_CONDITION_OVER_PATH_UNSUPPORTED`.** The check-first found the opposite of a working shape: the `LIST_ELEMENT_CONDITION` arm of `graphitron_occurrence_list_element_defect_rule` already refuses every `@condition` on an element field of a list a filter compares, over a path or not, under a list-level override too. A second code would split one rule in two (`defects-as-facts.adoc` § "The supertype"). The path variant is pinned instead, as `FilmLanguageConditionCell.name` in `facts/defects/list-element-cell.graphqls`. The Goal's list bullet and `condition.adoc` say "no `@condition` on a list element", not "not over a path". One hole stays open and is not this item's: a `@lookupKey` list is excluded from that arm, and an element of one carrying its own `@condition` is refused by nothing in the store, with or without a path; the emitter's `THROUGH_LIST` backstop meets it at render. Trunk behaves the same for the no-path case.
* **The node-id disjunct does not fully dissolve.** A node id that no path from the row table reaches is applied to the row table itself, as `graphitron_occurrence_condition_candidate_rule` picks its overload (`facts/scenarios/condition-node-id-on-rows-table.graphqls`, the sakila example's `filmsWithActors`). The landing equality misses it, since the need lands on the row table and the call is bound at the node's table. `graphitron_occurrence_filter_condition_rule` keeps it as a second arm: a `NODE_ID` call whose need writes no path, lands on its start, where the occurrence binds nothing on the start and no need from that start has a path to the node's table. The last clause keeps one bound per need, so a participant's need takes its own node table's call alone. The emitter keeps today's `!= null` guard for that call.
* **The applied table is spelled twice.** The candidate rule and the new rule both decide where a node id's call is applied. principles-architect suggested storing the applied table on `graphitron_occurrence_condition`. Not taken: the fallback table depends on the row table the call is read under, not on `(coordinate, bound)`, so it is not at that relation's grain, and the candidate rule runs upstream of the condition and could not read it there. Storing it once would take a relation upstream of the candidates: filed as R1221, which also covers the emitter's `NODE_ID` guard check. Until it lands, `facts/scenarios/condition-node-id-on-rows-table.graphqls` claims the fallback row in `graphitron_occurrence_filter_condition`, and `ConditionEmitterExecutionTest` and the sakila example's `filmsWithActors` pin its behaviour.
* **`FILTER_CONDITION_PATHS_DIVERGE` has a rule file of its own**, `graphitron_occurrence_filter_condition_entry_defect_rule`, run as `EntryDefects.FILTER_CONDITIONS`, rather than an arm of the binding rule. That follows the architect, after `fact-model.adoc` on keeping rules shallow. It compares routine hops as well as tables, column pairs and method hops. Whether two needs take the same steps is now stated twice, here and in `LIST_ELEMENT_PATHS_DIFFER`: filed as R1222.
* **No `COLUMN_UNRESOLVED` near miss in `filter-column-unresolved.graphqls`.** An input field with a path, its own `@condition` without override and no column draws no `COLUMN_UNRESOLVED` on trunk either: that rule exempts a field its own `@condition` takes. The walk's refusal ("no column … reachable via @reference path") is what fails the build. It is pinned by `GraphitronSchemaBuilderTest.referenceInput_overrideFalseWithoutMatchingColumn_stillFailsTheBuild`. Whether the store should refuse it once the walk drains belongs to R1092, the non-override sibling.
* **The to-many tests go from `address` to its residents in `customer`**, not from `customer` into `rental`, because the fixture's `rental` table is empty. Address 1 houses an active and an inactive resident, which is the seed the one-`EXISTS` check needs.
* **"Calls each method once" is observed, not read off the code.** The `content` fixtures in `InputFieldConditionFixtures` count their own calls per thread, and `ConditionEmitterExecutionTest.authoredOnceForSeveralNeeds` builds the `Query.contentBy` condition with both values given and asserts one call each. The one-`EXISTS` rule is pinned only by what the to-many tests select. No test matches text in the emitted method body (round 4).

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvsCPZH787jJjRijbDG, 2026-11-27)

Question 1 passes. The goal reads on its own: a `@condition` on an argument or input field that carries a `@reference` path gets its method called on the table the path reaches, inside an `EXISTS` over that path. Under `override: true` the field needs no column. Without the override, the implicit comparison and the call share one `EXISTS`. Today the method is not called on trunk, and an argument with no column builds with no filter. The outcome is reachable. Every class, method, relation, test, fixture, doc page and section the spec names exists under that name. The read-side diagnosis matches the code: the `calls` filter `cc.BOUND.eq(rbBound).or(cb.KIND.eq("NODE_ID"))` and `callTargets`' `cb.KIND.eq("NODE_ID")` in `ConditionQuery.read`, the `onNode` gate in `ConditionEmitter.emit`, the same predicate in the `applied` CTE of `graphitron_occurrence_condition_signature_rule`, and the `@reference` arm's `Rejection.unknownColumn` in `BuildContext.classifyInputFieldInternal`.

Question 2 fails on two points. Each is a decision the implementer would have to make mid-implementation, and the spec either states it in a form that cannot be followed or attributes it to existing code that does not have it.

1. **"The predicate is stated once" cannot be followed as written. The fallback it names does not exist, and the other ways out contradict "No new relation is added" (question 2).** The spec says that where the SQL view and the Java read cannot share a statement, the view is the owner and `ConditionQuery` joins it. They cannot share one. The view's output, and the stored `graphitron_occurrence_condition_signature` that `ConditionQuery.read` already joins, are keyed per field occurrence and row table (`graph_name, coordinate, bound`). The `applied` set is per call, and it exists only as a CTE inside the view. So `ConditionQuery` has nothing per call to join to choose its calls or their `callTargets`. That leaves three ways forward, and the spec rules out or leaves out each one:
   - Store the applied-call fact as a relation. The spec's own grain sentence ("one row per filter occurrence and condition call, applied at the table the occurrence's path from the row's table lands on") describes that relation, and it owes an owner, a mark and a sweep. "No new relation is added" rules this out, and so does the architect's advice the author adopted.
   - Lift the CTE into a view that both readers read. Under `fact-model.adoc` § "Every relation has a grain; derived facts are stored, and a view stays trivial", that view would itself need justifying.
   - Generalise the predicate separately in Java and SQL, which is what the tree does today. This contradicts "stated once".

   To satisfy this, pick one, say why, and drop the conditional. If you pick the relation, add its grain, owner and stage to the Implementation section. If you pick two statements, say that the predicate stays stated twice, and name the test that pins the two together.

   *Author response:* Option A, a stored relation, chosen on the architect's advice and on `fact-model.adoc` § "Every relation has a grain; derived facts are stored, and a view stays trivial". That section says a derivation with a second reader gets a relation, and no view reads another view, which rules out the shared view.
   - The relation is `graphitron_occurrence_filter_condition`, the condition sibling of `graphitron_occurrence_filter_term`, keyed on the row input, the row table and `bound`.
   - The Implementation section now gives its grain, foreign keys, NOT NULL `target_type`, rule, owning stage step, and the one sentence on why no existing relation can take it as a column.
   - The `NODE_ID` disjunct disappears into one landing equality. That holds because `PathNeeds` gives every row input a need from its start table.
   - Both readers join the relation; `callTargets` and the single-target guard go.
   - "No new relation is added" is gone. The architect's earlier "no new relation" advice assumed the fact was joinable from what is already stored, which this finding showed it is not.

2. **"One `EXISTS` per occurrence" does not carry over from the node-id arm. It is new emitter structure, and the plan does not say where the pairing is decided (question 2, with a factual correction under question 1).** In `ConditionEmitter.emit` the terms and the calls are rendered in separate loops. Each term builds its own `reached(...)` `EXISTS` over its own `hops(...)` aliases. A node-id call builds another `EXISTS` over aliases from `fresh(...)`. So a node-id occurrence with a term and its own call gets two `EXISTS` today. That is the to-many hazard the spec describes, already present in the arm it calls the model. To make term and call share one `EXISTS`, something must pair a term with its occurrence's call: the emitter grouping by coordinate, or the read nesting the call on its term. That pairing does not exist yet.

   To satisfy this:
   - State the rule as new, and say which side pairs them.
   - Say whether the rule also applies to node-id occurrences that are not overridden. If it does, their emitted shape changes, and "existing node-id coverage stays green" then needs a named check rather than following automatically.
   - Say how it meets the list arms: a list term compares with `.in(...)`, and list elements go through `list(...)`.
   
   The presence guard also carries over only in part. The node-id call arm guards `!= null` and nothing else. The empty-list half the spec requires, which `condition.adoc` already documents for node ids, is not in that arm, so the Tests section's checks with `null` and omitted values should include an empty list wherever a list shape is covered.

   *Author response:* The rule is now stated as new structure, and the pairing is decided in the read, by key: a term and a call pair where they share the occurrence, the row table and the need, and the need has steps. `Term` carries its paired `Call`, and the emitter renders both in one `reached(...)`.
   - **Node ids:** merged under the same rule, named as a deliberate behaviour change. It appears in the Goal and in `condition.adoc`, and is pinned by a to-many execution test that the existing to-one tests could not provide. The "stays green" claim now covers what the existing tests select, not the code they pin.
   - **List terms:** a list term is another comparison inside the shared `EXISTS`.
   - **List elements:** a call on a list element reached over a path is refused with a new `LIST_ELEMENT_CONDITION_OVER_PATH_UNSUPPORTED`. That comes after a check that no such shape works on trunk today.
   - **Presence guard:** now spelled out per case, including the empty-list half, and the Tests section covers it.
   - **Ruled:** Filip ruled on 2026-11-30 to merge node ids too, as the spec proposes. The ruling is recorded in `docs/architecture/reference/code-generation-triggers.adoc` § "Paths on arguments and input fields". When the implementation lands, the manual's `condition.adoc` follows it in the same commit, as that page's rule requires.

The store-capture claims ("for all five, `graphitron_occurrence_condition` holds the call at `bound = public.address`") rest on the author's probe. This review did not rerun it. What the review checked is that `OccurrenceConditions` writes a condition for each table its occurrence binds, which is consistent with the probe.

### Round 2: Spec → Ready, revisions requested (session_01FY5UvuxTzfUu17pw5gmonF, 2026-11-30)

Question 1 passes. When this lands, an argument or input field with a `@reference` path and its own `@condition` has that method called on the table the path reaches, inside an `EXISTS` over the path. Under `override: true` the field needs no column, and the build stops refusing an input field that names none. Without the override, the comparison and the method must hold on the same far-side row. A sis upgrade past `f34cef0` then keeps its 101 method calls instead of silently swapping them for comparisons against placeholder columns. Both round-1 findings are answered: the predicate now has one owner, a stored relation, and the read pairs a term with its call by key.

Question 2 fails on one point, in the grain of the new relation.

1. **`graphitron_occurrence_filter_condition`'s key does not determine its `target_type`. The rule as written yields two rows for one key on a field whose target is a single-table interface (question 2).** The spec puts `bound` in the key because a node id can land on several node tables from one row table, and keeps `target_type` a NOT NULL non-key column, "the need the call is reached over". That assumes one need per row input, row table and landing. `PathNeeds` does not give that. For a field whose target is an interface or a union, the needs are one per member: `graphitron_path_need_claim_field_member_rule` for a field, and `graphitron_path_need_claim_argument_member_rule` or `_argument_copy_rule` for its arguments. For a single-table interface every member's need starts on the interface's table and lands there. So for an argument of a field like sakila's `allContent: [Content!]!` that carries its own `@condition`, the rule's landing equality matches the call at `public.content` once for `FilmContent` and once for `ShortContent`, under one `(coordinate, row table, bound)`. `RuleText.write` is a `MERGE ... KEY`, so this would not fail: it would keep whichever row came last, with a grain sentence that the rows do not honour. The same holds for a `@reference` path on such an argument, where each member's need writes its own copy of the path. This also reaches the read. The pairing key is `(occurrence, row table, target_type)`, and the `terms` multiset already yields one term per need on such a field, so how the relation resolves the tie decides what pairs with what. No fact document or sakila field pins this shape today, so neither the build nor the planned tests would catch it.

   To satisfy this, say which grain the relation has and what follows for the readers. Two options:
   - Put `target_type` in the key, and say how `ConditionQuery` keeps the method from being called once per need. The signature rule's `GROUP BY` already collapses the duplicates.
   - Keep the key, and say which need the rule picks where several land on one `bound`, and why that choice is sound. The steps are per need, so "they share steps" has to hold, not be assumed.

   Either way, add the single-table interface shape to the store scenario's claims.

   *Author response (session_01FY5UvuxTzfUu17pw5gmonF, 2026-11-30):* The relation is keyed per need, `(graph_name, coordinate, target_type)`, the key of `graphitron_path_need_table`, of which it is now a subtype. Neither of the round's two options as written.
   - **Grain.** One row per need is the finest grain the fact has, and the need fixes the row table and the landing. `fact-model.adoc` § "Every relation has a grain; derived facts are stored, and a view stays trivial" says a derived fact at a grain some relation keys hangs under that relation. The row-table copy is held to the need's start by a foreign key on a new `UNIQUE` superkey of `graphitron_path_need_table`.
   - **Readers.** The signature rule's `GROUP BY` collapses as it does today. `ConditionQuery` keeps one call per row input occurrence and `bound` on a row table, with its paired term, and compares no steps.
   - **Why it may collapse.** Needs that reach one `bound` by different steps, which only per-type `@referenceFor` on an input under a single-table interface can produce, are refused by a new SQL defect, `FILTER_CONDITION_PATHS_DIVERGE`. Picking one need was rejected because it would decide silently between paths the author wrote (`fact-model.adoc` § "Provenance"). Both alternatives are recorded under "Other solutions".
   - **Tests.** The single-table interface shape is in the store scenario and the execution test, and the defect has its near miss.
   - **principles-architect,** consulted at this fork. It raised:
     - the per-need grain fits the grain section, and the precedents are `graphitron_path_need_table` and `graphitron_occurrence_filter_term` (adopted);
     - hold the row-table copy with a superkey foreign key (adopted);
     - collapse by key in the read, but state path agreement in the store, not by comparing steps in Java (adopted, as the defect);
     - where a need lands, `COALESCE(jp.target_*, pn.landing_*)`, is spelled out across about fifty rules and stored nowhere. It belongs in its own item and should not hold this one (not taken up here);
     - see the next bullet.
   - **Open for Alf or Filip.** `fact-model.adoc` (Alf, 2026-11-11) says a condition on an argument or input field reaches its table "along the path its occurrence already states", and that "neither the filter a condition sits in nor the join that reaches it is a relation of its own". This relation names which of the occurrence's needs a condition is reached over, and stores no steps. The author reads that as keeping to the ruling, not as storing the join. The architect flagged that a relation pairing a condition with its need is close enough to ask before Ready.

Non-blocking:
- Every class, method, relation, rule file, test, fixture, doc page, section and neighbouring item the spec names exists under that name. "registered in `RelationRegistrationGateTest` as the rule view's derived arm" means registering the relation name as `Arm.DERIVED`, as `graphitron_occurrence_filter_term` is.
- The Goal's list-element exception ("a shape the check under the emitter rule finds working on trunk") leaves the defect's scope open until that check is run. That is acceptable as a check-first instruction, but the commit that lands the defect should record the outcome of the check.

### Round 3: Spec → Ready, signed off (session_01FY5UvvbfdGv3L8AhTyswQW, 2026-11-30)

Question 1 passes. When this lands, an argument or input field that carries a `@reference` path and its own `@condition` has its method called on the table the path reaches, in a correlated `EXISTS` over that path. Under `override: true` it needs no column. Without the override, the comparison and the method hold on one far-side row, node ids included. The sis shape builds as written, and the column-hit shapes that silently lose their method on trunk get it back. The diagnosis matches the code: `ConditionQuery.read`'s `calls` filter and `callTargets`, the `k.value8().size() == 1` guard, the `onNode` gate in `ConditionEmitter.emit` and its `!= null`-only guard, the `applied` CTE of `graphitron_occurrence_condition_signature_rule`, and the `@reference` arm of `BuildContext.classifyInputFieldInternal`. The landing equality holds for node ids because `graphitron_occurrence_node_id` checks `bound = table_schema || '.' || table_name`, so a node-id call is bound at the node's table, where its need lands.

Question 2 passes. The per-need relation is a subtype on `graphitron_path_need_table`'s key, beside `graphitron_occurrence_filter_term`. Its foreign key targets exist or are named as new: `graphitron_occurrence_condition`'s primary key is `(graph_name, coordinate, bound)`, and the superkey follows `graphitron_path_need`'s `start_kind` device. The two readers drop their own spellings for it.

On the "Open for Alf or Filip" bullet: `graphitron_occurrence_filter_term` landed in `83034e23` (2026-11-23), twelve days after the ruling it is asked against, as a per-row-input fact about a filter. The new relation is keyed on the row input's own need, not on the filtering field, and stores no steps. The condition reaches its table over the need's own steps, which is the path the occurrence already states. The principles-architect, consulted independently for this review, read it the same way. So this review does not hold the item for that question. If Alf or Filip want the distinction between "which need a condition is reached over" and "the join that reaches it" stated, it is a one-line addition to `fact-model.adoc`, not a change to this plan.

Non-blocking:
- `FILTER_CONDITION_PATHS_DIVERGE` compares step count, step tables and column pairs. A step can also be a method or routine hop (`graphitron_join_path_step_method`, `graphitron_join_path_step_routine`) with no column pairs, so two needs that differ only in which method hop they take would compare equal, and the read would collapse them silently. Compare whatever identifies a step, not just its tables and pairs. The case is narrow, since it needs `@referenceFor` with condition hops under a single-table interface.
- The relation's DDL comment should say that it carries no join, so a later edit does not add step columns to it.

### Round 4: In Review → Done, rework requested (session_01FY5Uvw5sG1YwVvGJPgEk6f, 2026-12-01)

Reviewed at trunk `8625236`, which carries the implementation `f2dab33d2`. The verification build (`mvn install -Plocal-db`) passes on that tree, `ConditionEmitterExecutionTest` (32 tests) and `FactExpectationTest` included.

Question 1 passes. The delivery is the change the spec approved, and the code is correct as far as this review read it. `graphitron_occurrence_filter_condition` has the approved per-need key, the superkey foreign key into `graphitron_path_need_table`, the foreign keys into `graphitron_occurrence_row_input` and `graphitron_occurrence_condition`, the DDL note that it carries no join, and registration in `meta_relation`, `meta_grain`, `meta_stage_write` and `RelationRegistrationGateTest`. Both readers now read it. `callTargets`, the `NODE_ID` disjunct in `ConditionQuery.read` and the single-target guard are gone. The read pairs a term with its call by `(coordinate, target_type)` and keeps one call per row input and `bound`. The emitter renders a paired term and its call as `and(compare, invoke)` inside one `reached(...)`, and it guards an unpaired call over a path on null and, for a list, on empty. The walk's `@reference` arm admits a column miss under the field's own override. No walk consumer renders that carrier: `TypeFetcherGenerator` and `ParentSourceBinding` list `ConditionOwnedField` as not dispatched, and the UPDATE and DELETE walkers refuse it. The departures from the plan are recorded under Implementation notes with their reasons: no new list-element defect, the node-id fallback arm, the defect rule in its own file, no `COLUMN_UNRESOLVED` near miss, and the to-many seed on `address`. Each is sound, and R1221 and R1222 hold the two duplicated spellings they leave. The docs in `condition.adoc`, `reference.adoc`, `condition-cascade.adoc` and `argument-resolution.adoc` match what shipped.

Question 2 fails on one point. The evidence for two of the stated behaviours is matching on generated code, which this gate's preconditions rule out (`docs/architecture/how-to/testing.adoc`: "Banned in every test that reads generated source: code-string body matching").

1. **Two new assertions in `ConditionEmitterExecutionTest` match the text of the emitted method body (question 2).**
   - `authoredBesideTheComparisonOverAPath` splits `results.get("Query.customersByAddressBoth").method().toString()` on `.exists(` and asserts one `EXISTS`.
   - `authoredOnceForSeveralNeeds` splits the `Query.contentBy` body on `contentFilmTitlePrefix(` and `contentTitlePrefix(` and asserts each method is called once.

   The first is redundant. On a to-one path one `EXISTS` and two select the same rows, and the to-many tests (`authoredBesideTheComparisonOverAPathToMany`, `authoredBesideANodeIdOverAPathToMany`) already pin the one-`EXISTS` rule by what they select. The second is the only evidence for a behaviour the spec's Tests section names ("calls each method once"), and the row assertions beside it cannot tell one call from two, since the predicate is idempotent.

   To satisfy this:
   - Drop the `.exists(` count.
   - Replace the method-name counts with an observation of behaviour. For example, the two `content` fixtures in `InputFieldConditionFixtures` can count their own invocations, and the test asserts one call each while building the condition for `Query.contentBy`.

   No other change is asked. The pre-existing `emittedShape` test in the same class predates this item and is not part of this finding.

Non-blocking, for the next pass if convenient:
- `referenceInput_overrideTrueWithoutMatchingColumn_classifiesAsConditionOwnedField` asserts there is no diagnostic and no `GeneratedConditionFilter`. It does not assert the `ConditionOwnedField` its name and the spec promise. Asserting the carrier would make the name true.
- The execution tests cover value, `null` and omitted for the input-field shapes. For `customersByAddressArgument`, `customersInDistrict`, `customersByCityName` and the node-id shape they check a value and omitted only. The node-id `!= null` guard is exercised elsewhere, so this is a gap in thoroughness, not in evidence.

   *Implementer response (session_01FY5Uvw5sG1YwVvGJPgEk6f, 2026-12-01):* Both code-string assertions are gone.
   - The `.exists(` count is dropped. Its test's display name now says what it checks.
   - The method-name counts are replaced by the fixtures' own call counts, as the finding suggested.
   - Both non-blocking points are taken. `referenceInput_overrideTrueWithoutMatchingColumn_classifiesAsConditionOwnedField` asserts the carrier's mark the same way its plain sibling does: the field's own method is the one explicit `ConditionFilter`. The argument, two-hop and node-id shapes gain explicit-`null` checks.
   - This session reviewed round 4 and then implemented the rework, so it is disqualified from the next In Review → Done gate as well.
