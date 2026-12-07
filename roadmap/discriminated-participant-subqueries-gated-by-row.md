---
id: R1237
title: "Discriminated-interface participant subqueries run only for rows of that participant"
status: Spec
bucket: bug
priority: 3
theme: interface-union
depends-on: []
created: 2026-12-07
last-updated: 2026-12-07
---

# Discriminated-interface participant subqueries run only for rows of that participant

## Goal

A query over a single-table discriminated interface (an interface whose `@table` holds rows of every implementing type, told apart by an `@discriminate(on:)` column) computes each participant type's correlated subqueries only for rows whose discriminator value is that participant's. Today every participant's subqueries run for every row and the results for the other types are thrown away in Java, so the cost grows with the number of participants rather than with the data a row actually needs. Reported in [issue 595](https://github.com/sikt-no/graphitron/issues/595): an interface with 19 participants, each with two object fields read through a `@reference` condition hop, ran 38 subqueries per row and discarded 36. Answers stay as they are; only which subqueries execute changes.

## What happens today

Every query over such an interface (the root launcher, the child twin, the service single-table-interface fetcher, the DML discriminated follow-ups) builds its select list in `DiscriminatedTableFragments.fieldsList`, which adds each participant's `$project(...)` output (the participant type's projection unit, the generated method that turns a selection into select terms) to one shared field list. The gates there are Java-side selection checks ("was this field selected under `... on T`"), not SQL predicates, so once two inline fragments are selected both participants' subqueries land in the statement unconditioned. The discriminated lift does the same through its own per-participant `$project` call in `LiftEmitter.discriminatedLift`.

One case is already right: a participant scalar read one `@reference` hop off the base is lowered in `LauncherCommands.crossTableTerms` to a `SelectTerm.ScalarSubselect` whose `gate` (`ParentColumnEquals`) ANDs `<base>.<discriminator> = <value>` into the subselect's WHERE. Everything that reaches the select through the participant's projection unit carries no such conjunct: object-typed `@reference` children (the issue's case), condition-hop and multi-hop references, nested objects reading another table, and `@externalField` helper calls. The projection unit is the type's shared one and does not know it is being called as one participant of a discriminated fold.

The projection unit has two renderers today: `render/ProjectionUnitRenderer` for units still produced by the walk (the classifier-driven path being retired), and `emit/ProjectionEmitter` for units already rendered from the store. Both emit `$project(grouped, table, env[, rkPath][, dsl])` with no notion of a calling row, so both carry the defect.

Joined-table participants are not affected: their detail columns come from a `LEFT JOIN` whose ON clause already carries the discriminator equality, and they reach no participant projection unit.

## Approach: a row gate on the projection unit

`$project` gains one parameter, `Condition rowGate`: a predicate on the row `table` names, which every correlated read the unit emits off that row must also satisfy. The unit ANDs it into the WHERE of each correlated term:

* a scalar subselect (`SelectTerm.ScalarSubselect`);
* an inline child multiset (`CallWrap.Multiset`), a lookup multiset (`CallWrap.LookupMultiset`, both branches) and a pivot multiset (`CallWrap.PivotMultiset`);
* a nesting field (`CallWrap.Splice`), which projects off the same row, passes `rowGate` on to the nested unit unchanged.

A multiset's callee receives `DSL.noCondition()`: its rows are already confined by the enclosing subquery's WHERE. Plain column terms and pivot aggregates take no gate; they read no other row.

The two discriminated folds pass the participant's discriminator equality, built from what each already holds: `DiscriminatedTableFragments.fieldsList` from the branch's `participant().discriminatorValue()` through the existing `discriminatorRef` / `discriminatorValue` mints (typed bind), and the discriminated lift in `LiftEmitter` from `DiscriminatedQuery.Participant.value()`, spelled the way the lift already spells its discriminator comparisons. A participant with no `@discriminator` value passes `DSL.noCondition()`, which is today's behaviour for it. No command field and no fact is added: the gate's inputs are already stored per participant occurrence (`graphitron_occurrence_participant.discriminator_column` / `discriminator_value`).

Every other caller passes `DSL.noCondition()` explicitly. One signature, no delegating overload: the call sites are the ones the store-side flip is rewiring anyway, and an overload chosen by a "reachable as a participant" fact would put emitter vocabulary into the model. jOOQ drops `noCondition()` from an AND, so an ungated query renders the SQL it renders today.

What Postgres does with it: a WHERE conjunct inside a correlated subquery that reads only the outer row is a gating qual, planned as a `One-Time Filter` above the subquery's scan, so the subquery is never executed for a row of another participant. That is the plan the issue's hand-written workaround produced. A list-valued child on a non-matching row now yields an empty collection where it used to yield the full one; no fetcher reads it, since the row resolves to another type.

### Decisions this asks for

* **Extending the walk's unit.** `ProjectionUnitRenderer` is on the retiring side of the strangler frame (`docs/architecture/explanation/pipeline-overview.adoc` § "The strangler frame": extend the walk only when a flip is proving hard, and say so). This item extends it on purpose: the defect is a consumer-facing cost bug in shipped behaviour, and a participant unit can be rendered by either renderer today, so fixing only the store side would leave every walk-rendered participant ungated. The gate is given the same signature in both renderers so the flip carries it over rather than re-deriving it. This needs Alf's or Filip's sign-off at Spec review.
* **`@externalField` helpers stay ungated.** A helper owns its expression, which may or may not be a subquery. Wrapping every helper term in `CASE WHEN rowGate THEN ... END` changes the SQL of every helper in every query, ungated ones included, and emitting a runtime "is the gate trivial" branch to avoid that is generated complexity for one case. A helper on a participant type already receives the participant's table and can add the discriminator equality itself, which is the issue's workaround applied once per helper rather than once per condition. Named as a known cost in the manual. If a reviewer prefers "gate every term that is not a plain column", that is a rule no page states yet and goes to Alf or Filip.

## Phase 1: gate every correlated term

1. `ProjectionUnitRenderer.buildTableContextMethod`: add the parameter, thread it through `termExpression` (scalar subselect), `multisetInnerSelect`, `lookupInnerSelect` and the lookup empty-rows branch, `pivotMultisetArmBody`, and the `Splice` call.
2. `ProjectionEmitter`: the same parameter on its `$project` and on its splice helper (the `fields, grouped, table, env, rkPath` method), ANDed into the correlated arms it emits.
3. `ProjectionCall` / `ProjectionCalls`: the call builders take the gate expression; every existing caller (`RootReadEmitter`, `QueryNodeEmitter`, `BatchedRowsFragments`, `RootLauncherRenderer`, `ReentryRowsFragments`, `SelectMethodBody`, `MultiTablePolymorphicEmitter`, and both renderers' own nested calls) passes `DSL.noCondition()`.
4. `DiscriminatedTableFragments.fieldsList` and `LiftEmitter.discriminatedLift`: pass the participant's discriminator equality.
5. `docs/manual/reference/directives/discriminate.adoc`: the paragraph that describes the gate for `FilmContent.rating` alone is restated for every correlated read of a participant (object references, condition hops, lists, nesting fields), with the `@externalField` exception named.

### Tests

The testing rules forbid asserting on SQL text, so the pin makes the cost observable at the execution tier, on the sakila `FanItem` interface (participants `FanAlpha` / `FanBeta` over `fan_base`, discriminated on `fan_kind`), which already carries a per-participant object `target`, a list child and a nesting field (`betaPlacement`):

* **The issue's shape, pinned red-first.** Add to each of `FanAlpha` and `FanBeta` an object field reached through a `@reference` condition hop whose condition fails when evaluated for the other participant's row (for instance a STABLE plpgsql probe that raises unless the outer row's `fan_kind` is its own value). A query selecting both through inline fragments over mixed rows must fail before the fix and succeed after it. The implementer shows the red run in the handover: Postgres orders a subquery's quals by cost, so a probe that the planner can skip for its own reasons pins nothing, and the red run is what proves this one does not.
* **The splice path.** The same probe reached through a nesting field on one participant, so a `Splice` that drops the gate fails.
* **The lift path.** The same query through a discriminated lift (`DiscriminatedLiftExecutionTest` is the existing home).
* **Answers unchanged.** The existing `FanItem` and `Content` execution tests stay green untouched; they pin that every participant still reads its own children.

## Phase 2: retire the one-hop special case

With every correlated term gated, a participant scalar one `@reference` hop off the base no longer needs its own classification, lowering and fetcher: it is an ordinary scalar subselect in the participant's unit, gated like everything else. Phase 2 removes the special case on both sides, as its own commit, because the field's read changes from a fixed alias read by a dedicated fetcher to the unit's result-key alias.

It begins by confirming that the ordinary scalar-`@reference` classification takes such a field on a participant without a new mechanism; the carve-out also served the per-participant alias namespace, and `ParticipantAliasOwnerPipelineTest` and `QualifiedParticipantCrossTableReferencePipelineTest` are where that shows. If it does not, phase 2 is split off as a successor at the Done gate, with the reason, rather than forced.

Edits beside the code: the "A discriminated root is rendered from its own query" node in `roadmap/emitters-read-the-store.md`, whose "cross columns" disappear; the `discriminate.adoc` paragraph drops `FilmContent.rating` as a special case.

Pinned by the existing `FilmContent.rating` and `FanAlpha.note` execution coverage, which must stay green: non-matching rows still read as `NULL`.

### Retired vocabulary

`ParticipantColumnReferenceField`, `ParticipantRef.TableBound.CrossTableField`, `BuildContext.crossTableFieldsByParticipant`, `FieldBuilder.lookupParticipantCrossTableField`, `LaunchSource.DiscriminatedTable.Branch.SingleTable.CrossTableTerm`, `DiscriminatedTableFragments.crossTableProjections`, `SelectTerm.ScalarSubselect.gate` and `ParentColumnEquals`, `PathFragments.parentColumnEquals`, `LauncherCommands.crossTableTerms`; store side, the `graphitron_field_cross_column` relation, `DiscriminatedQuery.CrossField` and `StepColumn`, `RootQuery.Participant.crossColumns` and `RootQuery.Cross`, and the `SCALAR_PATH` refusal in `DiscriminatedQuery` (`ProjectionEmitter`'s own `SCALAR_PATH` stays).

## Other solutions we've considered

* **A per-participant copy of the projection unit with the gate baked in.** Rejected: one unit per participation is the same projection maintained twice, which drifts.
* **Wrapping terms in `CASE WHEN` at the fold.** Rejected: the fold receives a `List<Field<?>>` and cannot tell a base column from a subquery, and wrapping a shared base column per participant defeats the `LinkedHashSet` dedupe that collapses shared columns to one term.
* **A delegating three-argument overload, or a stored fact choosing which units get the gated arity.** Rejected for one signature with explicit `noCondition()` callers, as above.
* **Asserting the conjunct in rendered SQL.** Rejected by the testing rules; the execution-tier probe pins the cost itself.

## Principles-architect consultation

Consulted on taking the item up. What it raised and what this plan did with it:

* The fix extends retiring walk code; the plan must say so and carry the gate into `ProjectionEmitter` too. Done: the first decision above, and step 2 of phase 1.
* Runtime parameter over a per-participant copy or a fold-side `CASE`. Taken.
* No stored "reachable as a participant" fact deciding arity; one signature. Taken.
* Keeping `ScalarSubselect.gate` beside `rowGate` states one rule twice; phase the collapse in this item, with retired vocabulary and the node edit. Taken as phase 2, with an explicit split-off condition.
* No new command field or fact; assemble the gate at the fold sites from what they hold. Taken.
* The Backlog sketch's rendered-SQL pin is a banned tier; make the cost observable at execution. Taken, with the red-first requirement.
* The manual states the old rule. Taken: step 5 of phase 1.
* `@externalField` gating is not settled by any page; a Spec choice. Chosen above, with the escalation route named.

Related: [issue 593](https://github.com/sikt-no/graphitron/issues/593), from the same consumer, rejects an object-typed `@reference` on a participant when a base-table column shares its name.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvrerzZQ3MYQRKXnPRQ, 2026-12-07)

**F1 (question 2, and question 1's "answers stay as they are"). A participant-gated term under a shared alias returns wrong answers for every other participant's rows.** The fold puts all participants' `$project` output into one `LinkedHashSet<Field<?>>`, and an aliased jOOQ field compares equal on its alias alone, so where two arms write the same alias the first one to land survives (`LaunchSource.DiscriminatedTable.SelectionRestriction`'s javadoc states this, and `sharedAliasFieldNames` exists because of it). An interface-declared reference is such a term: `FanItem.details` is aliased by the interface, every participant's arm projects it, and the fold carries one term that serves every row (`GraphQLQueryTest.fanItems_interfaceDeclaredKey_divergingSubSelectionsReturnTheMergedUnion`). Under this plan, `FanAlpha`'s arm renders that multiset with `fan_kind = 'ALPHA'` ANDed in and `FanBeta`'s with `fan_kind = 'BETA'`. They still share the alias, so the set keeps `FanAlpha`'s, and every `BETA` row's `details` comes back empty. The plan says a non-matching row's list "yields an empty collection ... no fetcher reads it, since the row resolves to another type". That holds for an alias the participant owns, and is false for a shared one: the `BETA` row's fetcher reads the interface-owned alias that the `ALPHA` arm wrote. The discriminated lift dedupes the same way (`LiftEmitter.discriminatedLift`, through the same `restrictTo(..., sharedAliasFieldNames)`), so it has the same problem. Nesting-field leaves are the other kind of shared alias the restriction names, and they need the same answer. The pin the plan relies on would not catch this. The existing test asserts `allSatisfy(d -> containsKey(...))` on the `BETA` row's list, and that passes vacuously when the list is empty, so "the existing tests stay green untouched" is true of the broken build too.

What would satisfy it: the plan states how a term written under an alias the participant does not own is gated, so that every row whose fetcher reads that alias still gets its data. Possible answers include: the unit gates only the terms whose `AliasOwner` is the calling participant; the fold passes the gate per alias owner; or shared-alias terms are computed once outside the participant arms. Choosing among them is the author's call. The tests section also needs a test that fails on the broken shape, for instance a non-emptiness assertion on the `BETA` row's interface-declared `details` beside the probe tests.

### Non-blocking

* The walk extension under "Decisions this asks for" is marked as needing Alf's or Filip's sign-off. A gate reviewer cannot give that sign-off, so it is still outstanding whatever the verdict on the next round.
* Every other code, test, symbol, doc and store column the spec names exists under the name given, including the phase 2 retired vocabulary, the `emitters-read-the-store` node, the strangler-frame section and the `discriminate.adoc` paragraph. The Postgres claim also holds: a qual that reads only the outer row is pseudoconstant in the subplan and is planned as a one-time filter.
