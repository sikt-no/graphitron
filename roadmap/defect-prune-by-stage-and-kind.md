---
id: R1273
title: "A stage raises defects at every kind of place its facts are judged at"
status: Backlog
bucket: architecture
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-16
last-updated: 2026-12-16
---

# A stage raises defects at every kind of place its facts are judged at

## Goal

A stage may raise defects at more than one kind of place, so each defect is raised by the stage whose facts it judges, wherever its place is. Today a stage writes defects of one kind only: `DefectSupertype` prunes `graphitron_defect` and `graphitron_defect_detail` by stage alone, so a stage's second write of another kind would delete the first's rows. That constraint is stated on no page, and it put the outbox configuration defects that `EVERY_MUTATION` raises at `<outbox>` into the `configuration` stage, although they judge only `outbox`-stage facts; the move left `graphitron_configuration_defect_rule.sql` at `ViewComplexityTest`'s ceiling and added the `configuration` stage's dependency on `outbox`. When this lands, the prune's slice is a stage and a kind together, the outbox arms move to the `outbox` stage, and § Ownership in `defects-as-facts.adoc` says a stage raises defects at every kind of place its facts are judged at.

## Decision

Filip, 2026-12-16, on the question R1129's handover consultation left open ("may a stage raise defects of more than one kind of place, pruned by `(stage, kind)`?"): allowed.

The page wording below was signed off by Filip, 2026-12-16. It lands with the code, not before, since the page would otherwise describe a prune the code does not run; it goes in in the page's own voice, the commit message carrying the record: the ruling's words, Filip's sign-off, the passages changed and this item (`roadmap/workflow.adoc`, capturing a ruling).

## Signed-off passages

`docs/architecture/explanation/defects-as-facts.adoc` § Ownership. Today:

> The defects of one stage are a subtype of the relation, `stage` the column identifying it (Alf, 2026-12-02), so each stage writes only its own: it stages its defects, from every rule file of its own in one stage table or, for the walk, from the defects its depths gathered once the last depth is walked, prunes the rows of its own stage the stage table lacks, a defect's details going with it by cascade, and merges the stage table in, so no unchanged defect is written (Alf, 2026-11-29). The supertype is written in the same staged merge: the stage derives its `graphitron_defect` rows from the subtype rows it staged, prunes the subtype's rows and then the supertype's rows of its own stage that the reading no longer states, and merges the supertype before the subtype.

Proposed:

> The defects of one stage are a subtype of the relation, `stage` the column identifying it (Alf, 2026-12-02), so each stage writes only its own. A stage raises its defects at whatever kind of place each is judged at, an `@outbox` at its written position and the outbox configuration at its parameter, so a stage may write several of the subtypes, and its rows of one kind are its slice: the stage and the kind together own them, as the kind and the call's kind together own an argument binding. For each kind it raises, a stage stages its defects, from every rule file of its own of that kind in one stage table or, for the walk, from the defects its depths gathered once the last depth is walked, prunes the rows of its own stage and kind the stage table lacks, a defect's details going with it by cascade, and merges the stage table in, so no unchanged defect is written (Alf, 2026-11-29). The supertype is written in the same staged merge: the stage derives its `graphitron_defect` rows from the subtype rows it staged, prunes the subtype's rows and then the supertype's rows of its own stage and kind that the reading no longer states, and merges the supertype before the subtype.

`docs/architecture/explanation/fact-model.adoc`, the staging history's entry-defect sentence: "`stage` the column identifying the subtype and the prune's slice" becomes "`stage` the column identifying the subtype, and the stage with the defect's kind the prune's slice".

Contradicted: none. Alf's 2026-12-02 ruling makes `stage` the column identifying a defect subtype, which `fact-model.adoc` reads within `graphitron_entry_defect` ("`stage` identifies an entry defect's subtype"); that stands. What changes is the supertype's prune, which no ruling states. The precedent extended is `fact-model.adoc`'s "the kind and the call's kind together are the owner" (Alf, 2026-11-13).

## Plan sketch

* `DefectSupertype.stage` prunes the supertype by stage and kind. `graphitron_defect_detail` carries no kind, so its prune either semi-joins `graphitron_defect` of the kind or the detail gains `kind` under the supertype's `UNIQUE (graph_name, place, code, stage, kind)`; the spec chooses.
* The `EVERY_MUTATION` arms of `graphitron_configuration_defect_rule.sql` that read `outbox`-stage relations move to `outbox/graphitron_outbox_configuration_defect_rule.sql`, written by `Outboxes`; `OUTBOX_BEGIN_FIELDS_INVALID`, which judges the configuration alone, stays. `meta_stage_write` gains `('outbox', 'graphitron_configuration_defect')`, and `meta_stage_dependency` drops `('configuration', 'outbox')`.
* Comments on `graphitron_defect.stage`, `graphitron_entry_defect.stage` and `graphitron_configuration_defect` say the slice is the stage and the kind.
* A fact document pins a stage raising both kinds, and a recapture that keeps both.
