---
id: R1253
title: "A discriminated participant's one-hop scalar reads through its projection unit, with no cross columns"
status: Backlog
bucket: cleanup
priority: 5
theme: interface-union
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# A discriminated participant's one-hop scalar reads through its projection unit, with no cross columns

## Goal

On the store side, a scalar on a participant of a single-table discriminated interface (an interface whose `@table` holds every implementing type's rows, told apart by an `@discriminate(on:)` column) that reads one `@reference` hop off the shared table is read as an ordinary correlated subselect in the participant's projection unit, gated by the participant row gate. The store keeps no cross columns for it: no `graphitron_field_cross_column` relation and no cross half in the discriminated queries. Authors see the same answers: such a field still reads `NULL` on rows of other participants, and every schema that validates today still validates. What changes is that the store states one rule for which participant reads what, so the flip of the discriminated root to the store carries one path instead of two.

## Where it comes from

The participant row gate shipped at `c9ff8d9`. On a discriminated fold, every correlated read whose alias is owned by a participant (`AliasOwner.ownedBy`) is ANDed with that participant's discriminator equality, so it runs only for that participant's rows. That made the one-hop special case (`ParticipantColumnReferenceField` on the walk side, the `graphitron_field_cross_column` cross columns on the store side) look redundant: its only job was a per-participant subselect gated by the discriminator, which the ordinary path now gives for free. The item that shipped the gate planned this retirement as its phase 2, on condition that two things held:

- the ordinary scalar-`@reference` classification takes such a field without a new mechanism;
- the field's alias owner comes out `QualifiedBy` its participant, which is what earns it the gate.

The second holds: `TypeBuilder.aliasOwnerIndex` stamps `QualifiedBy(<participant>)`. The first does not on the walk, where retiring `ParticipantColumnReferenceField` means routing the field through another walk leaf (`ColumnBackedReferenceField`), and that would force walk work, listed below, which the flip to the store deletes again. So the retirement was split off here rather than forced, and it is scoped to the store side.

## Scope: the store side retires its cross columns; the walk half goes with the flip

`ProjectionEmitter` already renders a scalar down a column-pair path as a correlated subselect, and gates it when the arm is `participantOwned`. So on the store side the cross columns are redundant now: `graphitron_field_cross_column`, `DiscriminatedQuery.CrossField` and `StepColumn`, the cross half of `RootQuery` (`RootQuery.Participant.crossColumns`, `RootQuery.Cross`) and `DiscriminatedQuery`'s own `SCALAR_PATH` refusal can go, the field reading through the participant's projection unit instead. The walk's `ParticipantColumnReferenceField`, `crossTableTerms` and the rest are not re-classified here: they die with the "A discriminated root is rendered from its own query" node and the projection-unit node in `roadmap/emitters-read-the-store.md`, which record them as theirs to delete.

## Decisions this asks for

1. **Is the contradiction diagnostic a rule at all?** "carries @reference but its resolved column ... already exists on the interface/base table ... must be removed" is raised only in `TypeBuilder.extractCrossTableFields`, and pinned by `DiscriminatorReferenceContradictionPipelineTest` and `QualifiedParticipantCrossTableReferencePipelineTest`. Its own comment justifies it by an artifact of the cross path: a fetcher that reads a join-only alias that is never populated. An ordinary subselect into the detail table reads the detail column correctly, so if that is the whole justification the rule dissolves with the special case, and re-homing it would refuse a shape that becomes valid. If it is a real schema rule, it becomes a stored defect raised by the stage whose facts it judges (`occurrence-bindings`, which already writes `graphitron_field_cross_column` and `graphitron_interface_shared_field`) at the `@reference` position, with a guidance fragment and a fact document that carries a near miss; never a check re-homed in `FieldBuilder`.
2. **Mixed participation stays accepted.** A type can be a single-table participant of one discriminated interface and a joined-table participant of another. Today the walk's cross-table pass claims its one-hop scalar, so `JoinedTableReprojection` never sees it (`ParticipantAliasOwnerPipelineTest.mixedParticipation_theInheritedReferenceIsClaimedByTheCrossTableParticipantPass`). Re-classifying it on the walk would turn that SDL into a `mixedParticipationDeferral`, which existing schemas cannot be made to absorb as a side effect of a cleanup. Done store-first the case never reaches the joined re-projection. If any refusal remains for it, it is named for Alf or Filip to decide, not chosen by the author.
3. **Interface-declared one-hop scalars converge on one ownership rule.** A cross field aliases `<Participant>_<field>` whatever the interface declares, which is a second ownership rule beside `AliasOwner`. Read through the unit, an interface-declared field is owned by the interface: read once per row, ungated, in the shared-alias set. That removes the second rule; the only cost to count is the existing "declared on the interface" deferral where two participants reach the field over different paths. No fixture has that shape today; the plan adds one.
4. **Refusals that survive are stored defects at the field.** On a discriminated root, a cross column with no bound column, no target table or no foreign key makes the whole root `NOT_ONE_TABLE` in `RootQuery`; the projection unit refuses a condition-filtered hop as `SCALAR_PATH`, while the cross path accepts any single hop with column pairs. Whichever refusal survives is a stored defect or deferral at the field, not a Java refusal moving from one emitter to another.

## Edits beside the code

The "A discriminated root is rendered from its own query" node in `roadmap/emitters-read-the-store.md`, whose cross columns disappear; `discriminate.adoc` and `polymorphic-types.adoc`, which describe `FilmContent.rating` as a special correlated subquery once the store renders the root; `service.adoc` and the `SCALAR_PATH` defect page, which describe the lift following one step. The existing `FilmContent.rating`, `FanAlpha.note` and `AlertSignal.widgetName` execution coverage stays green: non-matching rows still read `NULL`. Assertions on the fixed alias in store-rendered output (`DiscriminatedLiftExecutionTest`) change to the result-key alias.

## Retired vocabulary

Store side: the `graphitron_field_cross_column` relation, `DiscriminatedQuery.CrossField` and `StepColumn`, `RootQuery.Participant.crossColumns` and `RootQuery.Cross`, and the `SCALAR_PATH` refusal in `DiscriminatedQuery` (`ProjectionEmitter`'s own `SCALAR_PATH` stays). Walk side, deleted with the nodes named above rather than here: `ParticipantColumnReferenceField`, `ParticipantRef.TableBound.CrossTableField`, `BuildContext.crossTableFieldsByParticipant`, `FieldBuilder.lookupParticipantCrossTableField`, `TypeBuilder.extractCrossTableFields`, `LaunchSource.DiscriminatedTable.Branch.SingleTable.CrossTableTerm`, `DiscriminatedTableFragments.crossTableProjections`, `SelectTerm.ScalarSubselect.gate` and `ParentColumnEquals`, `PathFragments.parentColumnEquals`, `LauncherCommands.crossTableTerms`.
