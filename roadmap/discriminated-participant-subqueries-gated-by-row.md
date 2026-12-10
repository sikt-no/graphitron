---
id: R1237
title: "Discriminated-interface participant subqueries run only for rows of that participant"
status: In Progress
bucket: bug
priority: 3
theme: interface-union
depends-on: []
created: 2026-12-07
last-updated: 2026-12-10
---

# Discriminated-interface participant subqueries run only for rows of that participant

## Goal

A query over a single-table discriminated interface (an interface whose `@table` holds rows of every implementing type, told apart by an `@discriminate(on:)` column) computes the correlated subqueries a participant type declares itself only for rows whose discriminator value is that participant's. Today every participant's subqueries run for every row and the results for the other types are thrown away in Java, so the cost grows with the number of participants rather than with the data a row actually needs. Reported in [issue 595](https://github.com/sikt-no/graphitron/issues/595): an interface with 19 participants, each with two object fields read through a `@reference` condition hop, ran 38 subqueries per row and discarded 36. Answers stay as they are; only which subqueries execute changes. Two kinds of read keep today's behaviour. A field the interface declares is read once per row for every participant, which wastes nothing. A read under a participant's nesting field (an object field reading the same row, such as `FanAlpha.alphaPlacement`) still runs for every row, and the plan names that as a known cost.

## What happens today

Every query over such an interface (the root launcher, the child twin, the service single-table-interface fetcher, the DML discriminated follow-ups) builds its select list in `DiscriminatedTableFragments.fieldsList`, which adds each participant's `$project(...)` output (the participant type's projection unit, the generated method that turns a selection into select terms) to one shared field list. The gates there are Java-side selection checks ("was this field selected under `... on T`"), not SQL predicates, so once two inline fragments are selected both participants' subqueries land in the statement unconditioned. The discriminated lift does the same through its own per-participant `$project` call in `LiftEmitter.discriminatedLift`.

One case is already right: a participant scalar read one `@reference` hop off the base is lowered in `LauncherCommands.crossTableTerms` to a `SelectTerm.ScalarSubselect` whose `gate` (`ParentColumnEquals`) ANDs `<base>.<discriminator> = <value>` into the subselect's WHERE. Everything that reaches the select through the participant's projection unit carries no such conjunct: object-typed `@reference` children (the issue's case), condition-hop and multi-hop references, nested objects reading another table, and `@externalField` helper calls. The projection unit is the type's shared one and does not know it is being called as one participant of a discriminated fold.

The projection unit has two renderers today: `render/ProjectionUnitRenderer` for units still produced by the walk (the classifier-driven path being retired), and `emit/ProjectionEmitter` for units already rendered from the store. Both emit `$project(grouped, table, env[, rkPath][, dsl])` with no notion of a calling row, so both carry the defect.

Joined-table participants are not affected: their detail columns come from a `LEFT JOIN` whose ON clause already carries the discriminator equality, and they reach no participant projection unit.

## Approach: a row gate on the projection unit

A type's anchor `$project` (the unit for a table-bound type, as opposed to a nesting type's unit reached through a splice) gains one parameter, `Condition rowGate`. It is a predicate on the row `table` names. The unit ANDs it into the WHERE of each correlated term whose alias the type itself owns:

* a scalar subselect (`SelectTerm.ScalarSubselect`);
* an inline child multiset (`CallWrap.Multiset`), a lookup multiset (`CallWrap.LookupMultiset`, both branches) and a pivot multiset (`CallWrap.PivotMultiset`).

**Which terms the gate reaches.** It reaches exactly the terms whose alias is owned by the unit's own type. A term qualifies when its contribution's stamped `AliasOwner` is `QualifiedBy(<the unit's type>)`. That is the verdict `LauncherCommands.selectionRestriction` already reads as `participantQualified`, and such a field is never in `sharedAliasFieldNames`. The gate rides on alias ownership because the fold merges every participant's output into one `LinkedHashSet<Field<?>>`, and aliased jOOQ fields compare equal on their alias alone (`LaunchSource.DiscriminatedTable.SelectionRestriction`). A term under an alias several arms write is kept once, from whichever arm landed first, and that one copy serves every participant's rows. Gating such a term per participant would leave the other participants' rows reading the first arm's empty result: `FanItem.details` on a `BETA` row would come back empty. So a term is gated exactly when no other arm's rows read its alias. Two kinds of term stay ungated:

* A field the interface declares (`QualifiedBy(<interface>)`) is one deduplicated term per row in the fold, so it is already computed once per row rather than once per participant.
* A nesting field (`CallWrap.Splice`) passes no gate. Its spliced leaves alias as `Shared` plus `rkPath`, and every nesting field is in `sharedAliasFieldNames`, so its leaves cannot be told apart per participant today. Nesting units therefore keep their signature.

The rule is stated once. A named predicate over the stamped verdict ("this field's alias is owned by this type") replaces the inline `participantQualified` test in `selectionRestriction`, and the walk-side unit calls the same predicate. On the store side, `ProjectionQuery` returns the ownership as a row value beside `aliasOwner`, so `ProjectionEmitter` does not re-derive it by comparing strings. No new `AliasOwner` arm is added.

A multiset's callee receives `DSL.noCondition()`, because the enclosing subquery's WHERE already confines its rows. Plain column terms and pivot aggregates take no gate, because they read no other row.

The two discriminated folds pass the participant's discriminator equality, built from what each already holds: `DiscriminatedTableFragments.fieldsList` from the branch's `participant().discriminatorValue()` through the existing `discriminatorRef` / `discriminatorValue` mints (typed bind), and the discriminated lift in `LiftEmitter` from `DiscriminatedQuery.Participant.value()`, spelled the way the lift already spells its discriminator comparisons. A participant with no `@discriminator` value passes `DSL.noCondition()`, which is today's behaviour for it. No command field and no fact is added: the gate's inputs are already stored per participant occurrence (`graphitron_occurrence_participant.discriminator_column` / `discriminator_value`).

Every other caller passes `DSL.noCondition()` explicitly. One signature, no delegating overload: the call sites are the ones the store-side flip is rewiring anyway, and an overload chosen by a "reachable as a participant" fact would put emitter vocabulary into the model. jOOQ drops `noCondition()` from an AND, so an ungated query renders the SQL it renders today.

What Postgres does with it: a WHERE conjunct inside a correlated subquery that reads only the outer row is a gating qual, planned as a `One-Time Filter` above the subquery's scan, so the subquery is never executed for a row of another participant. That is the plan the issue's hand-written workaround produced. A participant-owned list on a non-matching row now yields an empty collection where it used to yield the full one. No fetcher reads it: the alias belongs to that participant alone, and the row resolves to another type.

### Decisions this asks for

* **Extending the walk's unit.** `ProjectionUnitRenderer` is on the retiring side of the strangler frame (`docs/architecture/explanation/pipeline-overview.adoc` § "The strangler frame": extend the walk only when a flip is proving hard, and say so). This item extends it on purpose: the defect is a consumer-facing cost bug in shipped behaviour, and a participant unit can be rendered by either renderer today, so fixing only the store side would leave every walk-rendered participant ungated. The gate is given the same signature in both renderers so the flip carries it over rather than re-deriving it. This needs Alf's or Filip's sign-off at Spec review.
* **`@externalField` helpers stay ungated.** A helper owns its expression, which may or may not be a subquery. Wrapping every helper term in `CASE WHEN rowGate THEN ... END` changes the SQL of every helper in every query, ungated ones included, and emitting a runtime "is the gate trivial" branch to avoid that is generated complexity for one case. A helper on a participant type already receives the participant's table and can add the discriminator equality itself, which is the issue's workaround applied once per helper rather than once per condition. Named as a known cost in the manual. If a reviewer prefers "gate every term that is not a plain column", that is a rule no page states yet and goes to Alf or Filip.
* **Reads under a participant's nesting field stay ungated.** This item does not gate them, because gating them needs leaves that are told apart per participant. Qualifying the walk's `rkPath` aliases per participant would extend the alias scheme that `roadmap/emitters-read-the-store.md` is replacing. Its "A projection unit is emitted from the store, censused" node moves nesting arms inline into the anchor's unit, aliases them from the row's owner down, and retires `CallWrap.Splice`. Once a participant-declared nesting field's leaves are aliased under the anchor's owner, they are participant-owned and take this gate with no new mechanism, and the nesting family in `sharedAliasFieldNames` dissolves too. The cost is recorded on that node, not filed as a free-standing item, and named as a known cost in the manual.
* **Where the rule is written down.** The rule "a term is gated by its row exactly when the calling participant owns its alias" is stated for authors in `discriminate.adoc` (phase 1, step 6). No contributor page states it yet. `docs/architecture/reference/code-generation-triggers.adoc` is the likely home if Alf or Filip want it there; that is their call, and this item does not decide it.

## Phase 1: gate every participant-owned correlated term

1. The ownership predicate: a named predicate over the stamped `AliasOwner` ("owned by this type"), with `LauncherCommands.selectionRestriction`'s `participantQualified` test replaced by a call to it.
2. `ProjectionUnitRenderer.buildTableContextMethod`, anchor units only:
   - add the parameter;
   - for a contribution the predicate holds for, thread it through `termExpression` (scalar subselect), `multisetInnerSelect`, `lookupInnerSelect` and the lookup empty-rows branch, and `pivotMultisetArmBody`;
   - the `Splice` call and nested units are unchanged.
3. `ProjectionQuery` / `ProjectionEmitter`:
   - the query returns the ownership verdict per arm, beside `aliasOwner`;
   - the emitter's anchor `$project` takes the same parameter and ANDs it into the correlated arms that verdict marks;
   - its level helpers (the `fields, grouped, table, env, rkPath` methods) take it too, each passing it on. Revised at implementation: this emitter has no splice callee, its nesting levels being private methods of the unit's class generated by one code path, so the gate reaches level 0 that way. A nesting level's arms are owned by no participant today and read nothing of it; once the store-side projection node aliases them under the anchor's owner they take it with no signature change.
4. `ProjectionCall` / `ProjectionCalls`: the anchor call builders take the gate expression. Every existing caller passes `DSL.noCondition()`: `RootReadEmitter`, `QueryNodeEmitter`, `BatchedRowsFragments`, `RootLauncherRenderer`, `ReentryRowsFragments`, `SelectMethodBody`, `MultiTablePolymorphicEmitter`, `LiftEmitter.lift`, and both renderers' own anchor calls. Revised at implementation: they pass it as one named constant, `ProjectionCalls.NO_ROW_GATE`, through the factories rather than a defaulting overload, so no caller can omit it by accident. A pivot unit's `$project` is rendered by its own method and is no anchor, so it keeps its gateless signature behind its own builders (`ProjectionCalls.pivotFromGrouped`, `ProjectionCall.pivotFromOccurrences` and `pivotFromLauncher`); the two callers that reach it are a pivot-multiset contribution and a batched pivot launcher, so the command shape picks the builder and nothing re-derives pivot-ness. A pivot arm inside a participant's anchor is still gated, on its correlation.
5. `DiscriminatedTableFragments.fieldsList` and `LiftEmitter.discriminatedLift` pass the participant's discriminator equality. The store-fed lift applies the same ownership rule from the start. Its current refusals (no interface-declared field off the shared table, no participant nesting, no shared-alias names) keep shared-alias terms out of it today, so an "always gate" shortcut there would reopen the wrong-answer case once those refusals are lifted.
6. `docs/manual/reference/directives/discriminate.adoc`: the paragraph that describes the gate for `FilmContent.rating` alone is restated in author terms:
   - every correlated read a participant declares itself (object references, condition hops, lists) runs only for that participant's rows;
   - a read under a field the interface declares runs once per row, shared by every participant;
   - reads under a participant's nesting field and `@externalField` helpers are not gated, named as known costs.
7. `roadmap/emitters-read-the-store.md`, node "A projection unit is emitted from the store, censused": add the gate to the readers of the stored owner per field occurrence, so the flip moves the alias, the restriction and the gate together. Record the nesting-field cost there as one the node closes (see the decision above).

### Tests

The testing rules forbid asserting on SQL text, so the pin makes the cost observable at the execution tier, on the sakila `FanItem` interface (participants `FanAlpha` / `FanBeta` over `fan_base`, discriminated on `fan_kind`), which already carries a per-participant object `target`, an interface-declared list `details`, and nesting fields (`alphaPlacement`, `betaPlacement`):

* **The issue's shape, pinned red-first.** Add to each of `FanAlpha` and `FanBeta` an object field reached through a `@reference` condition hop whose condition fails when evaluated for the other participant's row (for instance a STABLE plpgsql probe that raises unless the outer row's `fan_kind` is its own value). A query selecting both through inline fragments over mixed rows must fail before the fix and succeed after it. The implementer shows the red run in the handover: Postgres orders a subquery's quals by cost, so a probe that the planner can skip for its own reasons pins nothing, and the red run is what proves this one does not.
* **The lift path.** The same query through a discriminated lift (`DiscriminatedLiftExecutionTest` is the existing home).
* **A shared alias stays ungated.** `GraphQLQueryTest.fanItems_interfaceDeclaredKey_divergingSubSelectionsReturnTheMergedUnion` gains a size assertion on each row's `details`: three for the `ALPHA` row `1` and two for the `BETA` row `2`, per the `fan_detail` seed in `graphitron-sakila-db`'s `init.sql`. Its current `allSatisfy` passes on an empty list, so it cannot tell a `BETA` row that lost its data. With the size assertion, a gate applied to the interface-owned term fails the test. Add a sibling test that selects `details` on the interface itself, without fragments, and asserts the same sizes.
* **Answers unchanged.** The existing `FanItem` and `Content` execution tests stay green, the placement tests among them. Together they pin that every participant still reads its own children, and that nesting leaves read as they do today.

## Phase 2: split off to R1253

Phase 2 was to retire the one-hop special case (`ParticipantColumnReferenceField` and the store's cross columns) once the gate made it redundant, provided the ordinary scalar-`@reference` classification took such a field without a new mechanism and stamped it `QualifiedBy` its participant. The second condition holds; the first does not, so per the condition above it is split off rather than forced. The ordinary path would turn mixed participation (a single-table participant of one interface and a joined participant of another) from accepted into a `mixedParticipationDeferral`; it would drop the "already exists on the interface/base table" contradiction diagnostic, which lives only in `TypeBuilder.extractCrossTableFields`; it would move an interface-declared one-hop scalar to interface ownership, ungated; and it would trade the discriminated root's `NOT_ONE_TABLE` for the projection unit's different refusals. R1253 carries the findings, restated store-first at the pre-handover consultation: the store retires its cross columns, the walk half is deleted with the store flip rather than re-classified, and the contradiction diagnostic is first asked whether it is a rule at all. Nothing this item ships depends on it: the gate already covers every participant-owned term, and the special case keeps its own discriminator gate meanwhile.

## Other solutions we've considered

* **A per-participant copy of the projection unit with the gate baked in.** Rejected: one unit per participation is the same projection maintained twice, which drifts.
* **Wrapping terms in `CASE WHEN` at the fold.** Rejected: the fold receives a `List<Field<?>>` and cannot tell a base column from a subquery, and wrapping a shared base column per participant defeats the `LinkedHashSet` dedupe that collapses shared columns to one term.
* **A delegating three-argument overload, or a stored fact choosing which units get the gated arity.** Rejected for one signature with explicit `noCondition()` callers, as above.
* **Asserting the conjunct in rendered SQL.** Rejected by the testing rules; the execution-tier probe pins the cost itself.
* **Gating a shared-alias term by the IN-list of every participant that writes it.** Rejected: that is the fold's base WHERE already, so it buys nothing.
* **Hoisting shared-alias terms out of the participant arms into a fold-level projection.** Rejected: it is a second projection path for one family of fields, a parallel mechanism beside the unit.
* **Qualifying nesting leaves per participant now, so splices can be gated.** Rejected: it extends the walk's `rkPath` alias scheme and its readers, which the store-side projection node replaces; that node closes the cost instead.

## Principles-architect consultation

Consulted on taking the item up. What it raised and what this plan did with it:

* The fix extends retiring walk code; the plan must say so and carry the gate into `ProjectionEmitter` too. Done: the first decision above, and step 3 of phase 1.
* Runtime parameter over a per-participant copy or a fold-side `CASE`. Taken.
* No stored "reachable as a participant" fact deciding arity; one signature. Taken.
* Keeping `ScalarSubselect.gate` beside `rowGate` states one rule twice; phase the collapse in this item, with retired vocabulary and the node edit. Taken as phase 2, with an explicit split-off condition.
* No new command field or fact; assemble the gate at the fold sites from what they hold. Taken.
* The Backlog sketch's rendered-SQL pin is a banned tier; make the cost observable at execution. Taken, with the red-first requirement.
* The manual states the old rule. Taken: step 6 of phase 1.
* `@externalField` gating is not settled by any page; a Spec choice. Chosen above, with the escalation route named.

Consulted again at the design fork that review round 1 opened: which terms the gate may reach, given that the fold dedupes by alias. What it raised and what this plan did with it:

* Gating on the stamped alias-owner verdict makes alias, restriction and gate three readers of one verdict decided at capture, rather than putting fold vocabulary into the unit. Taken.
* Keep the predicate in one place: a named predicate shared by `selectionRestriction` and the walk-side unit, an ownership value returned by `ProjectionQuery` rather than a string comparison in the emitter, and no new `AliasOwner` arm on the retiring type. Taken: phase 1, steps 1 to 3.
* Record the nesting-field cost on the store-side projection node that closes it, not in a free-standing follow-up that invites a walk-side `rkPath` change. Taken: the decision above, and phase 1 step 7.
* Restate the manual in author terms, drop the splice probe, and add a non-emptiness pin on `BETA`'s `details`. Taken: phase 1 step 6 and the tests.
* Phase 2's "gated like everything else" now depends on ownership, so its confirmation step should check the alias owner too. Taken.
* The store-fed lift cannot reach the shared-alias case today because of its refusals, but must use the same rule from the start. Taken: phase 1 step 5.
* No page states the gating rule for contributors; capturing it is Alf's or Filip's decision. Named under the decisions above.

Consulted at implementation take-up. What it raised and what the implementation did with it:

* `ownedBy` on `AliasOwner` and the anchor type on `AnchorUnit`, rather than a stamped flag or a type name parsed back out of a class name. Taken.
* The store-side verdict is a boolean computed in SQL beside the owner, not a string comparison in the emitter. Taken.
* Thread the gate through every `ProjectionEmitter` level, and route the hand-spelled `$project` calls through `ProjectionCalls` with no defaulting builder. Taken: the revisions recorded in phase 1 steps 3 and 4.
* Name `graphitron_interface_shared_field` among the readers the stored owner collapses in the node edit. Taken.
* A unit-tier test on the store-emitted gate. Taken: `ProjectionEmitterExecutionTest`.

Consulted before handover, on phase 1 as shipped and the phase 2 split. What it raised and what was done with it:

* Phase 1 deletes nothing; the deletion was phase 2, and the successor as first drafted made it by re-classifying on the walk, which forces walk work the flip deletes again. Taken: R1253 is restated store-first, and the walk half is recorded on the "A discriminated root is rendered from its own query" node as that node's to delete.
* The contradiction diagnostic may not be a rule at all, since its justification is an artifact of the cross path; if it is one, it is a stored defect raised by `occurrence-bindings`, not a check re-homed in `FieldBuilder`. Taken into R1253 as its first decision.
* Accepting the mixed-participation rejection as a `feat` runs against "existing schemas keep working". Taken: R1253 keeps the case accepted, and names any surviving refusal for Alf or Filip.
* `ProjectionQuery.aliasOwner` and `DiscriminatedQuery`'s stored shared set derive overlapping halves of one ownership rule; they agree today only because nesting arms are not gated. Already recorded as the stored owner per field occurrence on the projection-unit node (phase 1 step 7); no new work here.
* The pivot unit's gateless arity was unrecorded. Taken: phase 1 step 4 now records it, and why nothing re-derives pivot-ness.

Related: [issue 593](https://github.com/sikt-no/graphitron/issues/593), from the same consumer, rejects an object-typed `@reference` on a participant when a base-table column shares its name.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvrerzZQ3MYQRKXnPRQ, 2026-12-07)

**F1 (question 2, and question 1's "answers stay as they are"). A participant-gated term under a shared alias returns wrong answers for every other participant's rows.** The fold puts all participants' `$project` output into one `LinkedHashSet<Field<?>>`, and an aliased jOOQ field compares equal on its alias alone, so where two arms write the same alias the first one to land survives (`LaunchSource.DiscriminatedTable.SelectionRestriction`'s javadoc states this, and `sharedAliasFieldNames` exists because of it). An interface-declared reference is such a term: `FanItem.details` is aliased by the interface, every participant's arm projects it, and the fold carries one term that serves every row (`GraphQLQueryTest.fanItems_interfaceDeclaredKey_divergingSubSelectionsReturnTheMergedUnion`). Under this plan, `FanAlpha`'s arm renders that multiset with `fan_kind = 'ALPHA'` ANDed in and `FanBeta`'s with `fan_kind = 'BETA'`. They still share the alias, so the set keeps `FanAlpha`'s, and every `BETA` row's `details` comes back empty. The plan says a non-matching row's list "yields an empty collection ... no fetcher reads it, since the row resolves to another type". That holds for an alias the participant owns, and is false for a shared one: the `BETA` row's fetcher reads the interface-owned alias that the `ALPHA` arm wrote. The discriminated lift dedupes the same way (`LiftEmitter.discriminatedLift`, through the same `restrictTo(..., sharedAliasFieldNames)`), so it has the same problem. Nesting-field leaves are the other kind of shared alias the restriction names, and they need the same answer. The pin the plan relies on would not catch this. The existing test asserts `allSatisfy(d -> containsKey(...))` on the `BETA` row's list, and that passes vacuously when the list is empty, so "the existing tests stay green untouched" is true of the broken build too.

> Author response: Revised. The gate now reaches only terms whose alias the calling participant owns (stamped `AliasOwner` is `QualifiedBy` the unit's own type). That is the predicate `selectionRestriction` already reads, now named once and shared, with the store side returning it as a value from `ProjectionQuery`. Interface-owned terms stay ungated; they are computed once per row already. Splices pass no gate, and the nesting cost is recorded on the store-side projection node, which closes it. One correction to the finding: the store-fed lift does not reach this case today, because its refusals keep interface-declared off-table fields and participant nesting out of it. The plan still has the lift apply the same rule from the start. Tests: the splice probe is dropped, and the union test plus a fragment-free sibling assert `details` sizes per row, so an emptied `BETA` list now fails. Phase 2's confirmation step also checks the alias owner.

What would satisfy it: the plan states how a term written under an alias the participant does not own is gated, so that every row whose fetcher reads that alias still gets its data. Possible answers include: the unit gates only the terms whose `AliasOwner` is the calling participant; the fold passes the gate per alias owner; or shared-alias terms are computed once outside the participant arms. Choosing among them is the author's call. The tests section also needs a test that fails on the broken shape, for instance a non-emptiness assertion on the `BETA` row's interface-declared `details` beside the probe tests.

### Non-blocking

* The walk extension under "Decisions this asks for" is marked as needing Alf's or Filip's sign-off. A gate reviewer cannot give that sign-off, so it is still outstanding whatever the verdict on the next round.
* Every other code, test, symbol, doc and store column the spec names exists under the name given, including the phase 2 retired vocabulary, the `emitters-read-the-store` node, the strangler-frame section and the `discriminate.adoc` paragraph. The Postgres claim also holds: a qual that reads only the outer row is pseudoconstant in the subplan and is planned as a one-time filter.
