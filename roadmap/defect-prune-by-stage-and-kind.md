---
id: R1273
title: "A stage raises defects at every kind of place its facts are judged at"
status: In Progress
bucket: architecture
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-16
last-updated: 2026-12-18
---

# A stage raises defects at every kind of place its facts are judged at

## Goal

A stage may raise defects at more than one kind of place, so each defect is raised by the stage whose facts it judges, wherever its place is. Today a stage writes defects of one kind only: `DefectSupertype` prunes `graphitron_defect` and `graphitron_defect_detail` by stage alone, so a stage's second write of another kind would delete the first's rows. That constraint is stated on no page, and it put the outbox configuration defects that `EVERY_MUTATION` raises at `<outbox>` into the `configuration` stage, although they judge only `outbox`-stage facts; the move left `graphitron_configuration_defect_rule.sql` at `ViewComplexityTest`'s ceiling and added the `configuration` stage's dependency on `outbox`. When this lands, the prune's slice is a stage and a kind together, the outbox arms move to the `outbox` stage, and § Ownership in `defects-as-facts.adoc` says a stage raises defects at every kind of place its facts are judged at.

## Decision

Filip, 2026-12-16, on the question R1129's handover consultation left open ("may a stage raise defects of more than one kind of place, pruned by `(stage, kind)`?"): allowed.

The page wording below was signed off by Filip, 2026-12-16. It lands with the code, not before, since the page would otherwise describe a prune the code does not run; it goes in in the page's own voice, the commit message carrying the record: the ruling's words, Filip's sign-off, the passages changed and this item (`roadmap/workflow.adoc`, capturing a ruling).

Filip, 2026-12-17, signed off the detail sentence of § Ownership as proposed under § Signed-off detail sentence. It lands with the code on the same terms.

## Signed-off passages

`docs/architecture/explanation/defects-as-facts.adoc` § Ownership. Today:

> The defects of one stage are a subtype of the relation, `stage` the column identifying it (Alf, 2026-12-02), so each stage writes only its own: it stages its defects, from every rule file of its own in one stage table or, for the walk, from the defects its depths gathered once the last depth is walked, prunes the rows of its own stage the stage table lacks, a defect's details going with it by cascade, and merges the stage table in, so no unchanged defect is written (Alf, 2026-11-29). The supertype is written in the same staged merge: the stage derives its `graphitron_defect` rows from the subtype rows it staged, prunes the subtype's rows and then the supertype's rows of its own stage that the reading no longer states, and merges the supertype before the subtype.

Proposed:

> The defects of one stage are a subtype of the relation, `stage` the column identifying it (Alf, 2026-12-02), so each stage writes only its own. A stage raises its defects at whatever kind of place each is judged at, an `@outbox` at its written position and the outbox configuration at its parameter, so a stage may write several of the subtypes, and its rows of one kind are its slice: the stage and the kind together own them, as the kind and the call's kind together own an argument binding. For each kind it raises, a stage stages its defects, from every rule file of its own of that kind in one stage table or, for the walk, from the defects its depths gathered once the last depth is walked, prunes the rows of its own stage and kind the stage table lacks, a defect's details going with it by cascade, and merges the stage table in, so no unchanged defect is written (Alf, 2026-11-29). The supertype is written in the same staged merge: the stage derives its `graphitron_defect` rows from the subtype rows it staged, prunes the subtype's rows and then the supertype's rows of its own stage and kind that the reading no longer states, and merges the supertype before the subtype.

`docs/architecture/explanation/fact-model.adoc`, the staging history's entry-defect sentence: "`stage` the column identifying the subtype and the prune's slice" becomes "`stage` the column identifying the subtype, and the stage with the defect's kind the prune's slice".

Contradicted: none. Alf's 2026-12-02 ruling makes `stage` the column identifying a defect subtype, which `fact-model.adoc` reads within `graphitron_entry_defect` ("`stage` identifies an entry defect's subtype"); that stands. What changes is the supertype's prune, which no ruling states. The precedent extended is `fact-model.adoc`'s "the kind and the call's kind together are the owner" (Alf, 2026-11-13).

## Signed-off detail sentence

The sentence that follows the signed-off passage in § Ownership describes the detail prune, and this change makes it wrong:

> A detail row names the stage that wrote it, which is the stage that raised its defect, and that stage stages its details the same way after its defects, pruning the details of its own stage that the reading no longer states under a defect it still raises, as `fact-model.adoc` describes for every stage-written relation.

Proposed:

> A detail row names the stage that wrote it, which is the stage that raised its defect, and that stage stages its details the same way after its defects, pruning the details of its own stage and kind that the reading no longer states under a defect it still raises, the kind read off the defect a detail hangs under, as a pair carrying no kind is sliced by the kind of the fill it hangs under, and as `fact-model.adoc` describes for every stage-written relation.

This brings the page in line with the rule Filip signed off and adds no rule of its own. Because it still changes how the page states a rule, it went to Filip, who signed it off as proposed on 2026-12-17.

## Implementation

### The prune's slice is the stage and the kind

A *kind* is the kind of place a defect is at: `ENTRY` (a written position in an SDL document), `MODULE` (a workspace module read stale) or `CONFIGURATION` (a configuration parameter). Each kind is a subtype relation under the supertype `graphitron_defect`. Each subtype carries its kind as a generated constant, and `graphitron_defect.kind` repeats it.

`DefectSupertype.stage` writes one stage's defects of one subtype. It stages them, then prunes: first the subtype's rows of the stage, then the details, then the supertype's rows. Then it merges. Today both the details and the supertype rows are pruned by stage alone. A stage that calls it once per kind therefore deletes the supertype rows its first call merged, and the subtype rows go with them by cascade. That happens within one reading, because `RuleText.prune` skips a target only on a first reading's *first* write of it, and earlier stages have already written `graphitron_defect` before `outbox` runs. The changes:

* **The caller names the subtype by a handle that carries its kind.** `DefectSupertype` gains `enum Subtype { ENTRY, MODULE, CONFIGURATION }`. Each constant holds its subtype table (`GRAPHITRON_ENTRY_DEFECT`, `GRAPHITRON_MODULE_DEFECT`, `GRAPHITRON_CONFIGURATION_DEFECT`), and its name is the kind the table generates. Both `stage` overloads take a `Subtype` in place of the `Table<?> subtype` argument. The table and the kind are then one argument, so no caller can pair a table with the wrong kind. A mismatch there would be silent, because no foreign key checks a `DELETE` predicate: the call would delete another kind's slice, which is the very bug this item fixes. The kind cannot be read off the staged rows instead, since a stage whose defects all went away stages none. `identity` and `columns` stay as arguments, since they belong to the writer and a wrong one fails as SQL. The callers are `EntryDefects.derive` and `EntryDefects.stage`, `ConfigurationDefects.write` and `StaleModuleDefects`.
* **The supertype prune** becomes `d.STAGE.eq(stage).and(d.KIND.eq(subtype.name()))`. The index `graphitron_defect_graph_stage_ix (graph_name, stage)` still leads it.
* **The detail prune** becomes `x.STAGE.eq(stage)` and a semi-join, `EXISTS (graphitron_defect d)` on the detail's four key columns with `d.KIND = ?`. The detail prune already runs before the supertype prune, so every parent it tests is still there. `graphitron_defect_detail` gains no column. `kind` is a function of the defect, `(graph_name, place, code, stage)`, not of the part, and `fact-model.adoc` § Grain does not restate a fact at a finer grain for a reader's convenience. The precedent is a pair, which carries no kind and is sliced by the kind of the fill it hangs under. No DDL change and no writer change.
* The subtype prune is unchanged: the subtype relation is already one kind's.
* `DefectSupertype`'s class javadoc says a stage writes each subtype it raises in a call of its own, each call pruning only its own stage and kind.

### The outbox block's faults under `EVERY_MUTATION` move to `outbox`

`<outbox><begin><fields>EVERY_MUTATION</fields>` has every mutation writer write through the `<outbox>` block whether or not it carries `@outbox`. So the block's faults are raised at the configuration element that states each one, as `graphitron_configuration_defect` rows. That happens besides the entry defects the `outbox` stage already raises at each `@outbox`. Today the `configuration` stage raises these rows. They judge the outbox block, though, and three of the four read relations the `outbox` stage writes.

* `outbox/graphitron_outbox_configuration_defect_rule.sql` is new. It holds the four arms of `configuration/graphitron_configuration_defect_rule.sql` that judge the outbox block under `EVERY_MUTATION`: `OUTBOX_NO_TARGET` and `OUTBOX_TARGET_INVALID` at `outboxTarget`, and the two `OUTBOX_PAYLOAD_INVALID` arms at `outboxPayload` / `outboxBeginPayload`. Each arm's stage literal becomes `'outbox'`.
  * The criterion is "judges the outbox block under `EVERY_MUTATION`", not "reads an `outbox`-stage relation". `OUTBOX_NO_TARGET` reads only captured relations (`store_graph_outbox`, `store_graph_outbox_begin`). It is still the other outcome of the same judgment as `OUTBOX_TARGET_INVALID`: `graphitron_outbox_target_fault`'s comment says a block naming no target has no row, that being `OUTBOX_NO_TARGET`. It also reports at the same parameter, and the `outbox` stage already raises the same code from the same relation at each `@outbox`. Leaving it behind would split one judgment of one parameter across two stages.
  * The file's header comment carries the moved arms' comments and states the criterion. Like the rule it leaves, it holds no apostrophe (the rule plan gate counts bind markers outside quotes).
* `graphitron_configuration_defect_rule.sql` keeps `DISABLED_RULE_UNKNOWN`, `DISABLED_RULE_NAMES_ERROR`, `SESSION_STATE_MISSING` and `OUTBOX_BEGIN_FIELDS_INVALID`. `OUTBOX_BEGIN_FIELDS_INVALID` judges the configured value alone, so it stays. The header comment drops the outbox block's faults. After the move, the rule reads only captured and vocabulary relations, and it goes from eight arms to four.
* `Outboxes.derive` ends with `ConfigurationDefects.write(dsl, graph, "outbox", "graphitron_outbox_configuration_defect_rule")`, after `EntryDefects.derive`. Once the prune is sliced, the order between the two writes does not matter; last is where a stage writes its defects. `Outboxes`' class javadoc names both kinds it raises.
* `ConfigurationDefects`' class javadoc drops the outbox block, the `outbox` reads and the sentence "a stage prunes its defects by stage, so each stage writes one subtype". It says that the `configuration` stage judges the lint block, the session and `<begin><fields>`, and that `write` serves every stage raising configuration defects: `configuration`, `tenant-columns` and `outbox`.
* `meta_stage_write` gains `('outbox', 'graphitron_configuration_defect')`. `configuration` keeps its row, since it still raises configuration defects.
* `meta_stage_dependency` drops `('configuration', 'outbox')`: nothing `configuration` reads is written by `outbox`. The roster position stays (`outbox` 52, `configuration` 53), because `lint-findings` depends on `configuration` and the order is otherwise free; moving it buys nothing.
* `meta_stage_write_kind` gains no row. No stage rule reads `graphitron_configuration_defect` or `graphitron_defect`. Their readers are views and Java, which read after every stage. So the stage-order gate does not need the split declared. If `DefectStageGateTest` or `RelationRegistrationGateTest` asks for one anyway, follow the gate; that row is then `('outbox', 'graphitron_configuration_defect', 'stage', 'outbox')`, beside the entry defect's.

### DDL comments

* `graphitron_defect.stage`: the stage that raised the row, completing the key. A stage may raise defects of several kinds, and its rows of one kind are its slice, staged, pruned and merged by the stage and the kind together.
* `graphitron_defect_detail.stage`: the details are pruned within the stage and the kind of the defect they hang under.
* `graphitron_entry_defect.stage`: the clause "a stage stages, prunes and merges only the rows it raised" stays true and gains nothing; it keeps identifying the subtype, per Alf's 2026-12-02 ruling.
* `graphitron_configuration_defect.stage`: `tenant-columns` for the tenant column's defects; `configuration` for the lint block's, the session's and `<begin><fields>`; `outbox` for the `<outbox>` block's faults under `EVERY_MUTATION`.

### Pages

These land with the code and are recorded in its commit message (`roadmap/workflow.adoc`, capturing a ruling):

* `defects-as-facts.adoc` § Ownership: the signed-off passage and the signed-off detail sentence (§ Signed-off detail sentence).
* `fact-model.adoc`: the staging history's entry-defect sentence, as signed off.

## Tests

The fact documents are the evidence. Each claim below fails on today's tree.

* **`defects/outbox-every-mutation-target-invalid.graphqls` becomes the two-kind case.** It is the existing document for an unresolved target under `EVERY_MUTATION`, and today it has no `@outbox`. Extending it is better than adding a sibling. Its schema moves to a shape, `shapes/outbox-every-mutation-target-invalid/m-t0`, so the scenario can read it twice. `Mutation.createFilm` gains `@outbox`. Its `@assertEmpty` on `graphitron_entry_defect_site` drops.
  * After the first reading, the `outbox` stage has raised `OUTBOX_TARGET_INVALID` both at `Mutation.createFilm`'s `@outbox` (an entry defect) and at `<outbox>` (a configuration defect). Claims on `graphitron_defect` (`place, code, stage, kind`, filtered to `code = 'OUTBOX_TARGET_INVALID'`) show both rows under stage `outbox`. Claims on `graphitron_defect_detail` show each defect's detail. Today the second call's prune deletes the entry defect, so this fails.
  * `@tick`, then `@withConfiguration` flipping `outboxBeginFields` to `WITH_OUTBOX`, then `@withFacts` of the same shape. The configuration defect and its detail are gone. That shows the `outbox` stage ran and pruned its configuration slice. The entry defect and *its* detail remain. That shows the per-kind detail prune, which a pair of defects without details would never test. `FirstReadingInsertTest` runs every document both ways, so the second write within a first reading is covered too.
* The three other `EVERY_MUTATION` documents change their expected `stage` from `configuration` to `outbox`: `outbox-every-mutation-target`, `outbox-every-mutation-payload` and `outbox-every-mutation-execution-keys`. `outbox-begin-fields-invalid` keeps `configuration`.
* `DefectStageGateTest` gains a case binding `DefectSupertype.Subtype` to the DDL. Each constant's name equals the generation expression of its table's `kind` column, read from the store's `INFORMATION_SCHEMA.COLUMNS`. And every table holding a foreign key to `graphitron_defect`'s `(graph_name, place, code, stage, kind)` is some constant's table. A fourth subtype then fails the build until it has a handle.
* The existing gates cover the rest: `DefectStageGateTest`'s rule-file checks (the new file's suffix maps it to `graphitron_configuration_defect`), the stage-order gate over `meta_stage_dependency`, and `ViewComplexityTest`. `MAX_UNION_DEPTH` stays at 7: the configuration rule leaves the ceiling, but six other rule files still measure 7 at the time of writing (among them `graphitron_fetcher_entry_defect_rule` and `graphitron_root_field_entry_defect_rule`).

## Implementation notes

Where the implementation departs from the plan above, and why:

* **The two-kind document claims no entry place.** An entry defect's place is the absolute path of the file the scenario writes, so the document slices by `place = '<outbox>'` and `place <> '<outbox>'` instead, and pins the entry defect at `Mutation.createFilm` through `graphitron_entry_defect_site`. Run against the tree before the change, its first reading loses the entry defect and both details, and its second the entry defect and its detail.
* **The gate also holds the constants to `graphitron_defect`'s `CHECK` on `kind`** (the take-up consultation's suggestion), so a kind added to the check before any table exists for it fails too. Its foreign-key scan reads `SchemaCatalog`, as the gate's other cases do; only the generation expression is a direct `INFORMATION_SCHEMA.COLUMNS` read.
* **`meta_relation`'s rationale for `graphitron_configuration_defect`** said `configuration` judges the `<outbox>` block after the `outbox` stage resolves it; it now names `outbox` as the writer of the block's faults. The take-up consultation found it; § DDL comments did not list it.
* **R1129's implementation note** recording the constraint this item lifts gains a sentence saying it is superseded.
* No `meta_stage_write_kind` row was needed: no gate asked for one.
* **Left open for Alf or Filip (handover consultation).** § Ownership places a rule's codes at the stage its inputs end at, and § Adding a defect at the first stage holding the facts it reads. Neither places `OUTBOX_NO_TARGET`'s `EVERY_MUTATION` arm at `outbox`, since it reads only captured relations, though neither forbids it. The rule file's header gives the reason (the other outcome of one judgment at one parameter) rather than stating a criterion. "One judgment of one parameter stays in one stage" is a candidate ruling for § Adding a defect if they want it stated.

## Retired vocabulary

* "each stage writes one subtype" and "a stage prunes its defects by stage": `ConfigurationDefects` javadoc, the DDL comments above, and anywhere else the sweep finds them.
* `('configuration', 'outbox')` in `meta_stage_dependency`.

## Other solutions we've considered

* **`graphitron_defect_detail` gains `kind`,** its foreign key moving to the supertype's `UNIQUE (graph_name, place, code, stage, kind)` as the subtypes' do, so the detail prune is a plain column predicate. Rejected:
  * It restates a fact of the defect once per part, as a written column that three writers would have to spell.
  * The comparison with the subtypes does not hold. A subtype's `kind` is a generated constant identifying the subtype, while the detail is not a subtype of one kind.
* **A free `kind` argument to `DefectSupertype.stage`,** or a private map from subtype table to kind inside it. Rejected:
  * The free argument can disagree with the table silently.
  * The map refuses a mismatch only at run time, and restates the DDL constant with nothing tying the two together. The enum plus the gate does both jobs.
* **Leaving `OUTBOX_NO_TARGET`'s `EVERY_MUTATION` arm in `configuration`** because it reads only captured relations. Rejected because it splits one judgment of one parameter between two stages; see above.

## Not in this item

Once the arms sit together under `outbox/`, the stage spells some graph-level answers twice:
* "no target" appears in both the entry and the configuration rules;
* "the common payload has no key reading `executionId` / `responseKey`" is written with `COUNT` in the begin entry rule and `NOT EXISTS` in the configuration rule.

Storing such an answer once, as `graphitron_outbox_target_fault` already does for a target's fault, is a follow-up for its own Backlog item, not this one.

## Reviewer findings

### Round 1

Spec → Ready review (session_01FY5Uvw8gvxkLNnahyP1nBU), 2026-12-17: request revisions, question 2, on one unmet precondition. The design is otherwise ready to hand over.

Question 1 holds. A stage can raise defects at more than one kind of place without its writes deleting each other. So the `<outbox>` block's faults under `EVERY_MUTATION` are raised by `outbox`, the stage whose facts they judge, and `configuration` stops depending on `outbox`. A consumer sees the same defects at the same places, each now under the stage that judged it. The mechanism the Goal blames is the one in the tree: `DefectSupertype.stage` prunes the details and the supertype by `stage` alone, and no stage calls it twice today. The plan extends shapes the tree already has: the call-kind slice with a pair sliced by the kind of the fill above it, the subtype's generated `kind`, and the `stage` column identifying the subtype. It stands up no parallel mechanism.

1. **The page text the implementer lands is not settled.** § Passage awaiting sign-off says the detail sentence "needs Filip's sign-off before Ready". It names a fallback if he declines: drop the sentence's last clause. Nothing in the item or its history records either answer; commit `27b07c3` covers the passages signed before this sentence was found. Until it is settled, the implementer cannot know which text § Ownership gets, and choosing between the two named arms is not the reviewer's call (`roadmap/workflow.adoc`, findings not fixes). Satisfied by recording Filip's answer under § Decision: his sign-off of the proposed sentence, or his choice of the fallback, with the date. The returning pass then checks only that record.

   Response: Filip signed off the proposed sentence on 2026-12-17, recorded under § Decision. The fallback is withdrawn and the section is renamed § Signed-off detail sentence.

Corrected in passing: the roster positions in § The outbox block's faults read `outbox` 50, `configuration` 51; they are 52 and 53 in `meta_stage` today. The argument does not change.

