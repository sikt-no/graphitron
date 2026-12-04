# Roadmap staleness audit: 2026-12-04

A point-in-time review of every active roadmap item under [`roadmap/`](../) against the **current**
state of the codebase on `claude/graphitron-rewrite` (HEAD `1cd4fe0`, committed 2026-12-04 01:21 UTC,
audited 2026-12-04). The goal is to find items whose premise no longer holds: work already shipped,
constructs renamed or removed, dependencies that have since landed or been discarded, or specs grown
stale enough to mislead an implementer. Every flagged item carries a recommended action and the reason
for it.

This file is an analysis artifact, not a roadmap item: it lives in a subdirectory so the roadmap-tool
(which scans `roadmap/*.md` non-recursively and requires `id:` front-matter on each) ignores it, and it
is Markdown so the `check-adoc-tables` build step (which scans `.adoc` only) leaves it alone.

This audit supersedes the `2026-12-03` staleness audit, which has been renamed into this file; only the
latest **staleness** audit is retained. The other files in this directory are provenance (spikes,
censuses, measurements, lineage notes) that shipped and active items cite by path; they are not staleness
audits and are left in place.

**Baseline and method.** The prior audit measured trunk at `d2a35d7` (`next-id: R1235`, 394 item files).
This audit measures at `1cd4fe0` (`next-id: R1235`, **394** item files, max id on the board R1235): a
window of **about one day and 69 commits**, one of them the prior audit itself (`7aa34e0`). By scope:
R1228 23 (eleven plan revisions, seven `refactor`, four `feat`, one `test`), R876 16, R1232 9, R1131 8,
R1235 4, R1107 2, R1230 3, R1169 1, R1231 1, one unscoped `docs` ruling and one `chore(roadmap)` (the
prior audit). The clone was shallow again; `git fetch --unshallow` reached `d2a35d7`. The delta below
is a real commit diff:

1. Parse every `roadmap/*.md` front-matter (id, status, slug) at both commits and diff the two tables:
   **R1169 and R1231 left the board as Done**, each with its changelog lines; **R1230** went In
   Progress -> In Review; **R1107** went Backlog -> Spec -> Ready inside the window; **R1232** went
   Spec -> Ready; **R1235** went Backlog -> Spec. No item was filed, discarded or deleted, so the file
   count is unchanged and **`next-id` still collides with R1235** (§D).
2. Diff `d2a35d7..1cd4fe0`: every roadmap file touched, every changelog entry added, and the set of
   identifiers present in removed lines of the non-roadmap, non-docs diff and absent from the tree now
   (**152** candidates, measured against the tree with binary files excluded). Each of the 394 item
   bodies was tested against that set. Outside R876, R1131 and R1235, **eleven active items cite a name
   that went this window**: `FactSink` (deleted with the `sdl` gatherer, `2749d1a`) in R697 (edited
   for it), R733, R762, R924 and R963; `SdlFactCapture` (same commit) in R730, R857, R872 and R877;
   `ClassificationDomainCapture` and `intent_type_domain` (`4a8a433`) in R963 (edited for it), R1119
   and R736; `StoredRecipe` in R872. One older drift surfaced through the sweep: **R895** cites
   `graphitron_minted_type` and `graphitron_minted_field`, gone since `102af02` (2026-10-09) and missed
   by every prior audit (§C.6).
3. The window's promotions were checked against the reviewer rule by their `Claude-Session` trailers:
   R1107's Spec -> Ready (`64c3bff`, `session_01FY5Uvuh71RUgRptuJknLgg`) differs from its Backlog -> Spec
   author (`b6c14d3`, `session_01FY5UvuCHfqbmf7c5dkYTPG`); R1232's Spec -> Ready (`42067d9`, `session_01WkW2JGodTf9HW9JxiJyTNW`) differs
   from the session that wrote its plan revisions this window (`session_01WkW2JEmYP65ArqZkN2aRAF`); R1169's and R1231's Done gates
   name a different session than the implementer in their changelog lines. The reviewer rule held.
   R1107's unresolved backticked names (`graphitron_inferred_key`, `graphitron_node_key_constraint`,
   the `org_*` constraint names) are proposals and fixture names; it is clean.
4. Recheck the prior audit's flags. The retired names the clusters rest on were re-`grep`ped as whole
   words (`CompletionData`, `meta_materialize`, `SlotParse`, `looksLikeSourcesShape`, `TableInputType`,
   `RewriteSchemaLoaderTest`, `SourceRowDirectiveResolver`, `graphitron_runtime_class`,
   `graphitron_node_entry`, `ConnectionResult`, `DefaultPageSizeDefects`, `ServiceDirectiveResolver`,
   `JooqRecordInstantiationEmitter`, `ErrorChannelWalker`, `ConditionGlueRenderer`, `isMountFailure`,
   `GraphCountGrowthGateTest`, `ScatterLookupByIdxTest`, `StageAnswerAgreementTest`,
   `GraphitronFactCapture`, `FactWrites`, `StoreRefresh.childrenFirst`: all still `grep`=0). **Two
   item bodies were edited for a prior flag's subject by the commits that deleted it:** R697 now says
   `FactSink` and `FactWrites` are retired (`2749d1a`), and R963 carries a dated note
   that its second tail holds nothing (`4a8a433`). **None of the §A discards, the three Ready-to-Spec
   recommendations (R555, R730, R1168), R427's open question or the §D changelog backfills and
   `next-id` bump was actioned.**
5. Read the window's `feat`/`fix`/`perf`/`refactor` commits and the one docs ruling for work that
   delivers or undercuts a filed item, and grep the active bodies for each one's subject (`touched_at`,
   the touched-coordinate work list, the classification domain, `lint_violation`, a second `@orderBy`,
   `@orderBy` on a write, a request's `DESC`, a keyless list's default, a nesting occurrence's absence,
   `$parentKeys` on a connection's source, pinning rows read off `EXPLAIN ANALYZE`). Results: **one new
   §C note (R895)**, **firmer discards for R924, R963 and R872** (§B), **R697's dependency now fully
   met** (§B.2), the `touched_at` flags on **R1184, R1099 and R1168** now describe a column no relation
   carries (§C.5, observation 15), and **one new §D note** (R1228's four refusals and a changed `DESC`
   reading with no changelog line).

As before, the carried flags are **symbol-evidence-backed, not a full prose read of every body**; the
recommended action for most is a re-derive that will confirm or dissolve the flag.

## What changed since the 2026-12-03 audit

- **Done (two), each with a changelog line:**
  - **R1169** (`routine-child-connection`): Done gate `c488261`, with its detailed entry, its two
    `Breaking:` lines (a list-valued `@orderBy` never stands in for `@defaultOrder`; a keyless list
    with no `@defaultOrder` and a nullable `@orderBy` is `LIST_ORDER_UNDETERMINED`) and its
    `@splitQuery` inference line. The prior audit's §C.5 row is resolved.
  - **R1231** (`condition-method-receives-batch-keys`): Done gate `44bbad7`. Its entry leaves three
    questions "open for Alf and Filip"; one of them, pinning a planner effect with `EXPLAIN`, was
    answered the same morning by an unscoped docs ruling (`fd72481`: a test may pin rows the database
    visited, read off `EXPLAIN ANALYZE`, where nothing else can show the change). Not a flag.
- **In Review: R1230** (`batched-connection-source-restricted-to-parent-keys`): delivered `fd6b696`
  (a batched child keyed on its target's own columns restricts them to the batch's keys), In Review
  `4112c5a`, both from one session; it waits on a Done gate from a different one. Clean.
- **R1107** (`fk-ambiguity-resolved-by-node-key-columns`, **Ready**): taken from Backlog to Spec
  (`b6c14d3`) and promoted by a different session (`64c3bff`) the same afternoon. Its plan states its
  two new relations staged, with in-family `ON DELETE CASCADE`, and its rule as a file (`Alf
  2026-12-02`), which is the store's current form. Clean.
- **R1232** (`construct-builds-a-type-from-the-current-context`, **Ready**, blocked by R1228): seven
  plan revisions settled its internal review (relations keyed and staged, refusals coded, `@construct`
  contending without a claim), and a different session promoted it (`42067d9`). Its body still records
  "the separately filed R1234 is discarded", which has no changelog line to point at (§D). Clean
  otherwise.
- **R1235** (`fact-model-page-explains-the-store`, **Spec**): taken to Spec (`42b66b1`) and revised
  twice; its plan now names the `CLAUDE.md` "mark and a sweep" sentence and `modeling-discipline.adoc`
  as edits it owns, which **takes up the docs edit observation 15 left unowned**. Still the id
  `next-id` will hand out again (§D).
- **R876** (still In Progress, 16 commits): **`touched_at` is gone from every relation** (`fb8172b`:
  `graphql_ast_touched_coordinate` dissolved, the anchors' scope handed over within the reading, and
  the reading-instant refusal in `ModelCapture` deleted with it); `code_graph_class` staged and its
  skip node retired (`efd8dea`, `01dc8ca`); the `graphql_` document capture, the `graphitron_ast_`
  entries, the configuration, federation and handed families staged (`36cef17` to `e614150`); **the
  `sdl` gatherer, `SdlFactCapture`, `SdlCoordinates`, `FactSink` and `StoredRecipe` deleted**
  (`2749d1a`); **`intent_type_domain` and `ClassificationDomainCapture` deleted** (`4a8a433`;
  R876's body now records that `DerivationStratum.steps()` lists no step); `lint_violation` owned by graphitron and
  `build_warning_stale_module_hint` gone (`c38dc9c`); and a graph-led index on three defect relations
  (`ab18189`). The window's staleness, again, is deletion under filed bodies (the eleven items in
  method step 2) and one more filed subject emptied without a close (R963, §B.2).
- **R1228** (still In Progress, 23 commits): S0a, S0c, S1 and S2 done (`1cd4fe0`, `cb6f2e0`). Every
  list a query reads states its choice set with its default among it (`904b273`); a root connection in
  its default order and a child list read inline page and order through their orders' methods
  (`331f20e`, `422ea62`); a nesting occurrence's absence is stated in the store and projected
  (`7eda4ce`, `1eb8ddd`); NamedCity's unit and nesting are emitted from the store (`4f5dafd`). Four
  `feat` commits refuse new shapes or change a reading (`ac81ab0`, `ade5101`, `f2cc0a6`, `a6afd86`), none
  with a changelog line yet (§D). Its plan now calls the child producer's lift a **Load** (`24436c0`), a
  vocabulary change for observation 14's rename watch. No filed item cites the refused shapes or the
  old `DESC` behaviour.
- **R1131** (still In Progress, 8 commits): steps 40 to 43 (a fact document's claim check reads only
  its graph, the population's statement cache, a long-lived store's 4,096-statement cache, three stores
  a catalog in the fact population). Its body's two `touched_at` mentions are measurement history.
- **Docs ruling (one, unscoped):** a test may pin rows the database visited, read off `EXPLAIN
  ANALYZE` (`fd72481`).
- **Effect on flags.** **New:** R895 (§C.6), one §D note (R1228's refusals). **Firmed:** R924, R963
  (§B.2: discard), R872 (§B.3: discard). **Sharpened:** R697 (§B.2: its stated dependency has fully
  landed), R1184, R1099, R1168 (`touched_at` now on no relation), R730, R857, R877, R733, R762, R1119,
  R736 (one more dead name each, below). **Resolved:** R1169's §C.5 row (Done); observation 15's
  unowned `CLAUDE.md` edit (R1235 owns it). R1113 (fifteen days) and R534 (eleven) still wait in In
  Review, now beside R1230. No `wip` subject reached trunk.

**Flag totals.** Prior ~167; one added (R895), one removed (R1169's row): **~167 flagged items: 13 §A
(+R901 structural) / ~72 §B / ~82 §C**, plus six board-level structural flags. **None of the prior
audit's recommendations was actioned this window** beyond the edits R876's own commits made to R697 and
R963 and R1235 taking up the `CLAUDE.md` sentence.

## Standing headline (unchanged): R876's dissolution of the `intent_` family and the materialization register stales about 40 Backlog and Spec items at once

- **R682 was discarded, absorbed by R876** (`planners-read-facts-emitters-read-commands`, changelog
  "Discarded"). R876 (`derived-read-cost-is-a-shape-problem`, still **In Progress**) is the single large
  model-level item. It has retired the `intent_` relation family (7 `intent_*` names remain in
  `graphitron-model.sql` against the 100+ the board cites), `meta_materialize` and its `_live`
  registration views (R955: the register is gone, `meta_materialize` is `grep`=0),
  `MaterializeDependencies`, `MaterializeRegistryGateTest`, `CompletionData`, the `@sourceRow` directive
  (`SourceRowDirectiveResolver`, `LifterRef`, `BatchKeyLifterDirectiveResolver` are `grep`=0), and the
  `*ShadowTest` family; the 2026-11-13 window retired the scope-table chain, the runtime connection
  vocabulary relations and `graphitron_routine_entry`, the 2026-11-16 window `graphitron_entry_defect_rule`,
  `graphitron_node_type`, `SlotParse` and the argMapping call relations, and the 2026-11-17 window
  `code_method_parameter_table`. `DerivationStratum` is still present but, since `4a8a433`, lists
  no step. The 2026-11-18 window reached filed items by **taking their subject into its
  own plan** (R234's embeddables, R1168's client exception, R722's transaction, the last of which was
  discarded properly). The 2026-11-19 window did the same once, properly (R606), removed `@globalData`
  and the walk's override reader check, and **delivered a filed item outright without closing it**
  (R660's routine-write ordering). The 2026-11-20 window **flipped every `@service` fetcher to the store**
  (`6af820d`), retired the `$source` field sigil, and moved the first walk lint into the store as a
  warning-severity defect. The 2026-11-23 window deleted the walk's `@service` path outright (`4df4e92`,
  `93f8329`, `a5b3134`, `9a1e2a9`): the ten service leaves, `ServiceDirectiveResolver`, the service
  half of `ServiceCatalog`, `OutcomeType`, `ErrorChannelWalker`, `JooqRecordInstantiationEmitter` and
  the bean-helper queue. Items that polish that code are no longer on a condemned seat, they have no
  seat (R655, R536, R665, R274, R402, R707 in §A), and a Ready item's plan is written into it (R555, §B.3).
  **This window it flipped the filter conditions to the store** (`f34cef0`), deleting
  `ConditionGlueRenderer` and the walk's predicate model, and moved list order and the root read's
  null contract into the store (`bb949ea`, `5fc05bd`). It discarded the three items it emptied in the
  same commits (R677, R561, R903), and one Ready item's plan was again written into a deleted class
  (R1202, since re-planned at implementation and Done on 2026-11-25). **The 2026-11-24 window deleted almost
  nothing and moved six root families to the store** (lookups, `@orderBy` lists, single-table
  connections, node fetchers, discriminated and multi-table roots), which is condemnation again: the
  walk's root paths for those shapes are now code a named node deletes, and the child-side flips are
  named as their second readers. No filed item cites a root-only seat that went, so no flag follows yet.
  **The 2026-11-25 window continued the root flips and began storing what the walk's child paths
  decide** (a split child `@routine` as a path routine, a sort key's path at its grain, the
  routine-write deferrals, the participant key refusals). Again almost nothing a filed item cites was
  deleted; this time the staleness came from R876's *node list*, which filed a node for one Backlog
  item's whole subject (R626) and already carries another's (R935). **The 2026-11-26 window again
  deleted almost nothing a filed item cites** (`WireCoercionError.NodeIdDecodedType` and a tenant-slot
  relation, cited only in the changelog) and stored what a call's parameters receive and what routes a
  tenanted root read. Its staleness came from a fix landing beside a Spec item filed hours earlier
  (R1211) and from a probe table moved under a Spec item by two commits (R1205). **The 2026-11-27 to
  2026-11-30 window deleted the whole `graphitron_occurrence_sort_key*` family and the walk's root
  lookup chain**, and again almost nothing a filed item cites (R669's test and examples, R857's
  `last_seen`). Its staleness came from duplication (an R876 node filed on R938's whole subject), from a
  test tool built for a Backlog item's census (R801), and from **R876 changing how a rule is written**:
  a stage's rule is now a file of its own, not a schema view, which reaches every filed item that plans
  a new `_rule` view (R1210, R1213) and every item about view cost (R938, R942). **The 2026-12-01
  to 2026-12-02 window finished that change** (`04ec85c`: no stage's rule is a view; 41 views remain,
  none a rule) and **split R876 in two**: its emitter destination, critical path and emitter branches
  moved verbatim into **R1228** (`emitters-read-the-store`, Spec), so a recommendation that sends an item
  into an R876 emitter node now sends it into R1228 (observation 14). R876 keeps the store facts.
  **The 2026-12-02 to 2026-12-03 window staged the store**: almost every stage-written relation and the
  catalog and code families are now pruned and merged per source, so an unchanged reading writes
  nothing and `touched_at` with its mark-and-sweep is nearly gone (334 files to 8). It also deleted
  `GraphitronFactCapture` with the registry decode, and `FactWrites`. Its staleness came, as in the
  2026-11-25 window, from delivering a filed item's goal by another route (R872) and from changing how a
  stored relation is refreshed under every plan that promises one "a `touched_at` mark and a sweep"
  (observation 15). **The 2026-12-03 window finished the staging** (`fb8172b`: no relation carries
  `touched_at`) and deleted the `sdl` gatherer with `SdlFactCapture` and `FactSink` (`2749d1a`) and
  the classification domain, `intent_type_domain` with `ClassificationDomainCapture` (`4a8a433`), so
  `DerivationStratum` lists no step. Its staleness was deletion under filed bodies (eleven items cite
  a name that went) and, once more, a filed item's subject emptied without a close (R963).
- **R1163 is Done** and its changelog entry states the direction: the strata account is the
  gatherers' capture and anchor phases. Items that cite "stratum" or the `intent_` names as live
  mechanisms are the stale set.

## Status snapshot (394 item files)

[`roadmap/README.md`](../README.md) is the roll-up. By `status:` front-matter: Backlog 336, Spec 32,
Ready 14, In Progress 6, In Review 3, Done 1 (the Done one is a tombstone, §D).

- **In Progress (six):** R876 (`derived-read-cost-is-a-shape-problem`, 16 commits this window:
  `touched_at` gone from every relation, the `sdl` gatherer, `FactSink` and the classification domain
  deleted), **R1228** (`emitters-read-the-store`, 23 commits: S0a, S0c, S1 and S2 done, four new
  refusals or readings), R454 (`routine-write-result-shapes`, slice 1 blocked on the Mutation-root
  `@routine` node, now R1228's; no commit this window), R1119 (`signed-reference-entities-across-subgraphs`,
  slice 8e.3 left; no commit for a sixth window), R1131 (`clean-build-under-five-minutes`, 8 commits,
  steps 40 to 43) and R1160 (`tests-read-shared-fact-stores`, a ninth window without an implementation
  commit, §C.5). R1230 left for In Review.
- **In Review (three), each waiting on a reviewer from a different session than the implementer:**
  **R1113** (`transactional-outbox-directive`), since `fcbceef2` on 2026-11-19, **fifteen days with no
  review commit**; its body still cites the withdrawn join phase (§C.5); **R534**
  (`record-key-decode-null-write-erasure`), since `e140bfa` on 2026-11-23, eleven days (§C.5); and,
  new, **R1230** (`batched-connection-source-restricted-to-parent-keys`), since `4112c5a` on
  2026-12-03, clean. R1169 and R1231 left for Done.
- **Spec (32):** R1232 left for Ready; **R1235** arrived from Backlog (clean; it now owns the
  `CLAUDE.md` "mark and a sweep" edit). R1107 passed through.
- **Ready (14):** R427, R467, R555, R684, R730, R838, R1107 (`fk-ambiguity-resolved-by-node-key-columns`,
  new, clean), R1137, R1167, R1168, R1184 (`database-policy-gatherer`), R1206
  (`declared-dependency-class-nameable`), R1217 (`argmapping-binds-encoded-node-id`, clean) and R1232
  (`construct-builds-a-type-from-the-current-context`, new, blocked by R1228, clean). **Ten of the
  fourteen carry flags** (§B.3, §C.5): R427, R555, R684, R730, R838, R1137, R1167, R1168, R1184
  (sharpened again: the `touched_at` mark its plan gives each child is now on no relation in the store)
  and R1206. Three should go back to Spec before anyone picks them up: R555, R730 and R1168; R1137 needs
  its plan read against Alf's 2026-12-01 ruling on a second defect for one mistake first. No flagged
  Ready item was touched this window.

## A. Obsolete: should leave the active roadmap

| Item | Status | Why obsolete | Recommended action |
|---|---|---|---|
| **R209** field-registry-typed-rejection-trace | Backlog | **Carried, seventh audit running.** Entire deliverable (remove the `RejectionKind.AUTHOR_ERROR` default arm, emit `RejectionKind.of(rejection)`) shipped by R585; nothing remains. | **Discard**, recording R585 as the delivery vehicle. |
| **R899** read-budget-with-nothing-materialized | Spec | The item's own demotion note says it "may no longer have a subject" if R876 empties the register. R955 did: `meta_materialize` is `grep`=0 and no registration exists to price. | **Discard**, recording R955. |
| **R761** materialize-dependency-derived-before-stamp | Backlog | Subject is the `meta_materialize_dependency` relation and its stamping order; both gone with the register. | **Discard**, recording R955. |
| **R830** meta-relation-reference-inlined-key-projection | Backlog | Costs and names `meta_materialize` / `meta_materialize_dependency` / `MaterializeDependencies`, all gone. | **Re-measure `meta_relation_reference` on the current store; discard if the 153 ms figure does not reproduce**, else re-spec without the register vocabulary. |
| **R941** owner-read-gate-skips-registered-rule-bodies | Spec | Premise is "registering a relation changes which gates read its rule"; registration and `_live` names are gone. `MetaDeclarationGateTest` may survive, the registration seam does not. **Sharpened 2026-12-02:** `04ec85c` made the gates read each stage's folder rather than a register of rule views, and `7374640` plans every rule file; the body-reading blind spot it describes was a property of rule views, of which none is left. | **Discard**, recording `04ec85c`; if an owner-read gap survives for rule files, refile it as one sentence against the stage folders. |
| **R942** per-row-view-naming-fails-the-build | Spec | Goal defined entirely in terms of registrations and `_live` names; 46 of 60 cited names are gone. **Sharpened 2026-11-30:** the rule views it polices are leaving the schema. Since Alf's 2026-11-27 ruling (`1ca0bdc0b`) a stage's rule is a SQL file its stage runs, no store creates a view of a rule outside an opt-in debugging store, and 35 rules have moved (`380b4ea4e`); what stays a view is the few that are model, and `ViewComplexityTest` now reads rule files beside views for width and union depth (`7dd0cb5d4`). The per-driving-row hazard itself is documented in `fact-model.adoc` and is a shape a rule file can have as well as a view. **Sharpened 2026-12-02: its subject is gone.** `04ec85c` deleted `meta_stage_rule` and the last rule views ("no stage's rule is a view"); the model holds 41 views and none is a `_rule` view, so there is no per-row rule view left to name. A rule file can still join an expression per driving row, which `ViewComplexityTest` and the rule plan gate (`7374640`: every rule file planned, bound by its own parameters) are the place to catch. | **Discard**, recording the rule-file ruling; if the per-row expression join is still wanted as a gate, refile it as one sentence against rule files and views alike, as a `ViewComplexityTest` scan. |
| **R1034** lsp-nodeid-typename-accepts-every-decode-target | Backlog | **Carried from 2026-11-16, unchanged.** Goal: the LSP stops flagging a `@nodeId(typeName: T)` the build accepts, reading the build's node set instead of `graphitron_node_entry` (the authored-`@node` family, now `grep`=0). R876's `d2192619` (2026-11-13) did exactly that: `DiagnosticFacts` reads `graphitron_node` (authored and inferred nodes) and the containers, and `Diagnostics.judgeNodeTypeName`'s message no longer says the type must carry `@node`; it names a `@node` type, an `implements Node` type over node metadata, or an interface or union over nodes. The one population left over, a `@table` type without `Node` over catalog node metadata, is the shape R876 now refuses (`NODE_ID_TYPE_NAME_UNDECLARED_STUB`, see R1033 in §B.2), so the LSP flagging it agrees with the build. `5e847269` refreshed one relation name in the body but not the Goal. | **Discard, recording `d2192619`**, together with R1033. |
| **R660** routine-write-key-capture-unordered | Backlog | **Carried from 2026-11-19: delivered by R876.** The item's claim is that a list-returning `@routine` write "produces rows in no defined order, with no directive the author can write to fix it and no diagnostic saying so". All three are now false. The key capture reads the routine's function table `WITH ORDINALITY` and orders by it (`c80ca8159`), and a write returning its records directly is lifted along its path in the delivered order (`cf9b82795`), so the visible order is the routine's and no longer the unordered `IN` re-read's. The directive is `@defaultOrder(fields:)` on the mutation field naming columns of the routine's own result, and the diagnostic is `ROUTINE_WRITE_PLURAL_UNORDERED` (and `ROUTINE_WRITE_PLURAL_ORDER_NOT_A_COLUMN`) where a plural identifying mutation is backed by a table-returning routine with no stated order (`fc065a143`, `feat!`, Alf 2026-11-18; `graphitron_occurrence_input_order` states which producers owe it). Both of its open Spec questions (which seat carries the order; whether to narrow `requiresReFetch()`) were about the walk's `validateListRequiresOrdering`, which the store's verdict now precedes. **Sharpened 2026-11-24:** `bb949ea` deleted `validateListRequiresOrdering` and `validatePaginationRequiresOrdering` outright, stores `LIST_ORDER_UNDETERMINED` for every list wherever it is read, and says the walk's re-fetch exemption "has no store counterpart"; it also discarded R677, which this body still names as the owner of the invariant. Last edited 2026-08-13. | **Discard now, recording `c80ca8159`, `cf9b82795`, `fc065a143` and `bb949ea`.** The one-line check the prior audits asked for is answered by `bb949ea`: the walk's exemption it would have probed is gone. |
| **R695** javabean-unbound-input-field-lint | Backlog | **Carried from 2026-11-20.** Wants a *warning* where an SDL input field binds no member of a JavaBean a `@service` takes, on the premise that `InputBeanResolver.bindJavaBean` is "partial by design" and "a hard reject would break beans that are deliberately partial". The store decided the other way and as an **error**: `MEMBER_UNKNOWN` refuses "an input field nothing takes, under the class its input object is built into: it fills no member under the name it matches on ... so its value would reach nothing", and it excuses a field only where something else takes it (a filter column, a call's parameter or tenant, its own `@condition`). Since the service flip (`6af820d`) the store's verdict is the only one a service's input gets, so `bindJavaBean`'s partiality no longer decides anything. **Sharpened this window:** `a5b3134` deleted `InputBeanResolver.enrich` "and everything only it reached", and `BindingAxis` "collapses to the condition reading", so `bindJavaBean` (still present) is reached only for a `@condition`'s bean and the `@service` path the item's `LintRule` arm and `SourceLocation` threading were planned into is gone. Its record-side twin, a component no field fills, became `MEMBER_UNFILLED` on an Alf ruling to refuse. Last edited 2026-08-17. | **Discard, recording `MEMBER_UNKNOWN`**, after a one-line check with a fact document that a bean setter typo draws it. If consumers do need deliberately partial beans, that is a request to relax a stored error (demote it or excuse a shape), a different item stated against the store. |
| **R655** service-phase-split-residue | Backlog | **Moved from §B.3: the trigger the prior audit named has fired.** Three polish tasks on the walk's `@service` classification, and all three subjects were deleted this window. `ServiceDirectiveResolver` and its `classifySourcesCoordinate` went with the service leaves (`93f8329`); `ServiceCatalog.DecodedParam`, `decodeServiceMethod`, `bindServiceMethod`, `reduceClaims` and "the `ServiceSignature` form of `inferBindingsByType`" went with the walk's service decode (`a5b3134`); `ServiceCatalogTest` has no `reflectServiceMethod_` method left to rename, and `ServiceCoordinatePrecedenceTest` is gone. The one case worth keeping, a record-parent `@service` with no batch parameter returning a scalar, is the kind `f05dca2` ("the store's answer is pinned for the shapes the walk's service tests held") and `0b4afac` moved into fact documents. | **Discard now, recording `93f8329` and `a5b3134`.** If the scalar case is not among the documents `f05dca2` wrote, add it there under R876. |
| **R536** always-empty-service-channel-slots | Backlog | **Moved from §C.2, same trigger.** Wants the four `*Service*Field` variants and `FieldBuilder.buildServiceField` reshaped so an always-empty channel slot cannot be constructed. `93f8329` deleted all ten service leaves, the `ServiceField` interface, `buildServiceField` and `resolveServiceOutcomeChannel`; nine of the names its body cites are `grep`=0. The dead slot went with the variants. | **Discard, recording `93f8329`.** |
| **R665** service-batch-key-residue-pins | Backlog | **New.** Two residues from R648's Done gate: a fires-assertion for the `requireNonNull` pins on `ChildField.ServiceTableField` and `ChildField.ServiceRecordField`, and a wording nit in `FieldBuilder.resolveServiceKeySource`. Both records and the method were deleted by `93f8329` ("the batch-key source" among `FieldBuilder`'s removed builders). A child service's keys are now the store's (`SERVICE_SOURCES_NOT_KEYS`, `fe93802`; `6f86663`). Last edited 2026-08-14. | **Discard, recording `93f8329`.** Nothing of either residue has a home left. |
| **R274** outcometype-carry-success-projection | Backlog | **New.** Wants `OutcomeType` to carry its `successProjection` so the nullable-success invariant lives on the carrier, where today `FieldBuilder.resolveServiceOutcomeChannel` constructs it with `List.of()`. `OutcomeType`, `successProjection` and `resolveServiceOutcomeChannel` were all deleted by `93f8329` ("the service outcome channel"); the invariant's rejection (`NonNullableSuccessProjectionField`) survives without the carrier the item wanted to move it onto. Last edited 2026-10-22. | **Discard, recording `93f8329`**, after a one-line check that a non-null success field beside `errors` is still refused for a `@service` payload by a stored defect. If it is not, that is a refusal for R876 to state, not a carrier to reshape. |
| **R402** retire-bean-helper-queue-valueshape-roundtrip | Backlog | **New.** Wants the `ValueShape` to synthetic `CallSiteExtraction.InputBean` round trip in the bean-helper queue retired. `a5b3134` retired it by deleting both ends: `ServiceMethodCall`, its emitter and walker, "and the model only they read: `MappingEntry`, `ValueShape`, `ArgPath`", and `TypeFetcherGenerator`'s "`MethodBackedField` collectors and their bean, list-decode and polymorphic-decode plumbing" (`registerBeanHelper`, `collectBeanHelpersFromCarrier`, `convertNestedFieldBindings` and `leafForFieldBinding` are all `grep`=0). `CallSiteExtraction.InputBean` survives for the condition reading. Last edited 2026-06-30. | **Discard, recording `a5b3134`.** |
| **R707** jooq-record-param-pipeline-body-string-assertions | Backlog | **New.** Wants `JooqRecordServiceParamPipelineTest` to stop asserting on rendered method-body strings (`methodBody`, `singularHelperBodies`, three `contended...` cases). The test class was deleted by `4df4e92` with the rest of the walk's service tests (`InputBeanGroupingPipelineTest` too), the helpers it asserted on are no longer emitted by the walk, and the principle the item argues from is now stated for every emitter: "every emitted unit is compiled and called at the unit tier" (`42c979d`). Last edited 2026-08-18. | **Discard, recording `4df4e92` and `42c979d`.** |
| **R901** trailing-segments-is-a-boolean | Done | Structural: see §D. | **Finish the Done transition**: record the changelog entry and delete the file (or hold deliberately and say why). |

R520 (`table-on-input-removal-housekeeping`) stays a coherent deliberately-deferred docs tail. R846
(`authored-connection-type-scope-silence`) is a self-declared tombstone scheduled for deletion when R682
reaches Done; **R682 was discarded, so the trigger it names no longer exists.** Recommend: **delete R846
now** (its fifth site shipped as R850) or rewrite its trigger to R876.

## B. Outdated: needs re-spec (premise or targets materially changed)

### B.1 Long-carried flags (still true; recommended actions unchanged)

| Item | Status | What changed | Recommended action |
|---|---|---|---|
| **R762** census-stores-members-it-reads-by-name | Backlog | Still cites `intent_class_assignable`, `intent_type_backing(_seed)`, `jvm_declared_type_ref`: gone or reshaped by R876. **Sharpened this window:** its finding that `jvm_class_supertype` "is written every capture and read by nothing", and its open question "whether `jvm_class_supertype` is captured at all", are both overtaken: that relation is `grep`=0, and `6f772af` captures a class's declared supertypes afresh as `code_class_declared_supertype`, at a new grain, with a reader (the graph-classes stage deciding `code_graph_class.is_jooq_record`). **Sharpened 2026-11-25:** the item's thesis, members read for a class whose name is already written rather than for every class, now has a ruling and a Ready instance. Alf ruled that another corpus may decide which things a capture reads, never what a row says (`f68eef2`, `fact-model.adoc`), and that members stay source-keyed in the `code_` family with only their population following the schema; R1206 (Ready) applies that to declared jars, measuring the blanket alternative at 62% more store on opptak. In the other direction, R454's `0bc0c08` widened member reading to the generated jOOQ catalog wherever it sits (`code_method` on opptak from 4,081 to 16,821 rows), because a holder method is a fact a rule reads. The item's last measurements are from 2026-09-08. **2026-12-04:** its proposed writer exclusion list ("FactSink, StoreRefresh, CatalogFactCapture") names `FactSink`, deleted by `2749d1a`. | **Re-spec against the current `code_` and `graphitron_` families as a widening of R1206's demand step** (from declared jars to reactor classes, under the `f68eef2` ruling), striking the supertype section and re-measuring the store's size after `0bc0c08`; or **discard** if R876's owners rule that reactor members stay read whole, since every directive arm and completion enumerates them. |
| **R193** service-param-classification-sealed-hierarchy | Backlog | **R649 shipped it**; `looksLikeSourcesShape`, `UnresolvedParam` `grep`=0. **Sharpened this window:** the residue check the earlier audits asked for is moot, since `a5b3134` deleted the walk's whole service parameter classification (`decodeServiceMethod`, `DecodedParam`, `ParamRole`, `ClaimedParams`, `dtoSourcesRejectionReason`, `unambiguousReachablePath`); a service's parameters are rows of `graphitron_occurrence_call_parameter`. Twelfth audit overdue. | **Discard, recording R649 and `a5b3134`.** No residue check is needed any more. |
| **R213** input-field-rejection-attribution | Backlog | R585 + R589 shipped the attribution split; `TableInputType` `grep`=0. Overdue. | **Close as subsumed** after a residue check. |
| **R72** slim-servicecatalog-to-lookup | Backlog | Premise dissolved by R649; `BatchKeyLifterDirectiveResolver` also gone. **Sharpened this window:** the largest of the three resolver-sized routines it wants moved out, `reflectServiceMethod` (~170 lines), is gone, as is `ServiceDirectiveResolver`, the other half of the duplicated message it quotes (`a5b3134`, `93f8329`). `ServiceCatalog` is still 1,755 lines, holding `reflectTableMethod`, `reflectExternalField` and the condition reflection, and the condition flip will take more of it. **2026-11-24:** the condition flip landed (`f34cef0`) as a flip of emission only; `ServiceCatalog` is unchanged at 1,755 lines and its condition reflection is still read by the walk's `ConditionResolver`. | **Hold until the walk's condition classification goes (the flip did not take it), then re-derive**: if what is left is a lookup plus `@tableMethod`, discard; otherwise re-spec against that remainder with no `ServiceCatalog.java:NNN` cites. |
| **R66** rejection-string-carrier-widening | Backlog | Phase A2 delivered by R585; A1/A3/B1/B2 survive. | **Re-spec**: strike A2, re-baseline. |
| **R34** nodeid-migration-quickfix | Backlog | Driver void (R473); `SkipMismatchedElement` gone; re-anchor target `intent_node_id_instruction` is itself now reshaped by R876 (R876 has per-depth node-id bindings). | **Re-spec onto the current node-id relations**; retitle off "shim facts". |
| **R122** compound-entity-mutations | Backlog | Leans on R222's discarded `InputUsage`; `BackingClass` `grep`=0. | **Re-spec** against R876's occurrence/write model. |
| **R85** helper-emission-non-fetcher-hosts | Backlog | `QueryConditionsGenerator`, `TypeClassGenerator`, `InlineLookupTableFieldEmitter`, `EmissionContext` `grep`=0; `ArgCallEmitter.buildArgExtraction` went in the 2026-11-23 window (`93f8329`). **Sharpened 2026-11-24: likely delivered.** Its bug is a `@condition(contextArguments:)` whose generated `<Root>Conditions` method calls a `graphitronContext` helper the host class never declares. The condition flip (`f34cef0`) renders every conditions class from the store, and `aa923ad` states per method whether it takes the request context (`graphitron_occurrence_condition_signature.takes_context`), pinned by `facts/scenarios/condition-signature` with a `contextArguments` condition; under the ruling that every emitted unit is compiled at the unit tier (`42c979d`) the context is a parameter, not a helper lookup. The inline `$fields` half (`InlineTableFieldEmitter`) is the walk's projection, which still exists. | **Re-derive with one compile-tier case** (a `contextArguments` condition at the root and one inline): if both compile, **discard, recording `f34cef0` and `aa923ad`**; otherwise narrow to the inline projection seat. |
| **R71** recordn-key-parity-lifter-and-non-jooq-record-parents | Backlog | `@sourceRow`, `LifterRef`, `LifterRowKeyed`, `SourceRowsCall` all removed by R876. | **Re-spec or discard**: the lifter surface it extends no longer exists. |
| **R76** participant-fieldsjoin-helpers | Backlog | R650 subselect conversion removed the cross-table `$fieldsJoin` framing. | **Re-spec** onto the joined-detail join, or discard. |
| **R430** lsp-compile-diagnostics-publish | Backlog | LSP diagnostics moved onto the capture cadence (R638). | **Re-derive** against the fact-store LSP. |

R462, R333, R116 and now R545 (carried flags) are resolved by discard. R122/R71/R72 now additionally depend on a
removed directive (`@sourceRow`).

### B.2 Items whose premise is the retired `intent_` / register / strata model (R876, R955, R1163)

All cite relations or classes that are `grep`=0 in the tree and defined the item's motivating claim, not
an incidental reference. Recommended default: **re-spec against the `graphitron_` family**, using R876's
body and `graphitron-model.sql` as the source of current names; several may then close.

| Item | Status | Stale premise | Recommended action |
|---|---|---|---|
| **R857** refresh-what-the-edit-touched | Spec | 33 hits on the register; `MaterializationOrderTest`, `RegistrationStarted`, `MaterializeDependencies` gone. R922 (Done) delivered change observation, the first half of the goal. **Sharpened 2026-11-30:** R876's `aead40ea8` dropped `store_source.last_seen`, and the window's edit restated two of its paragraphs (the race watermark now reads `store_graph.last_captured`), but four other passages still treat the column as present ("`store_source` already carries `stamp` and `last_seen`", and the currency discussion around them). **Sharpened 2026-12-03:** its line 865 seat, `GraphitronFactCapture.decodingInto` handing a decoder to `SdlFactCapture`, was deleted with the whole registry decode (`f3a62169d`), and the `depends-on` edge to R872 now points at an item whose goal R876's staging pass mostly delivered (§B.3). Re-derive against staged per-source refresh, where "refresh what the edit touched" may already be what an unchanged reading writing nothing gives. **2026-12-04:** its account of how the schema files are read ("the schema files through `SdlFactCapture`", and `SdlFactCapture` driving the decoder) names the `sdl` gatherer `2749d1a` deleted; the `graphql-source` and `graphql-ast` gatherers read the `sdl` corpus now. Its `depends-on` edge to R872 should go when R872 is discarded. | **Re-spec** to the work R922 left (partition-grain rewrite and re-derive); drop the registration half, and restate the `last_seen` passages against `store_graph.last_captured` or drop them. |
| **R938** view-count-is-paid-at-every-store-open | Backlog | Counts 120 views and `deriveDependencies`; registration derivation is gone, and the view count has moved the other way: **161 six audits ago, then 250, 256, 264, 268, 274, 280 and 282 now** (the 2026-11-14/15 split of `graphitron_entry_defect_rule` into per-stage rule views, the 2026-11-16 refusal views, the 2026-11-20 window's service, filter and routine-write rule views, and this window's tenant, context-key and generated-scalar rules; tables 317 to 376 to 382 to 384 to 392 to 396 to 405 to 411 to 413). **2026-11-25:** `a0dc9fa` records a measured finding (Alf agreed) that a large union rule view's cost is the plan a session keeps, about 4 to 8 MB for the two rules above 20 arms, and that splitting per arm saves no planning; that is a per-session memory figure this item's per-open framing does not have. The cost question is sharper, not dissolved, and R1131's C1 now owns a view-on-view node ordered by execution cost. **Sharpened 2026-11-20:** R1131 now reports, from the DDL alone, how hard each view is for H2 to plan (`fcb92dd`, `c6b1f57`), bisected the three widest entry-defect rules cold (`241bc01`) and wrote the research up in `2026-11-19-what-h2-spends-a-capture-on.md`, which is the measurement this item asks for, taken per view. **Sharpened 2026-11-26:** the cost question was ruled. `e12c5b4` (Alf, 2026-11-25) replaced the `a0dc9fa` finding with a ban: H2 parses a union left-deep and keeps every level's tokens, so no view may nest a union deeper than seven, gated by `ViewComplexityTest` (`ea755c1`). The eighteen deep views were split into their natural families or bracketed (`c611545` to `ea755c1`), taking the model from 282 to 311 views on purpose, and R1131 recorded the fork's live heap falling from a 3,388 MB to a 2,354 MB mean and a split-versus-balanced trial (`d14ce10`). The board's answer to "what does a view cost" is now per-session plan memory, measured, with view count traded away deliberately; this item's per-open framing has no reader left.  **Sharpened 2026-11-30, and the reverse of the last sharpening:** the per-open cost has a reader again, and it is not this item. R876 filed the node "A store's fixed cost is its parsed views" (`d414d8722`: an empty booted store holds about 60 MB live, mostly H2's parse tokens for its views and rules), R1131's step 25 measured rule views at 40 of an empty store's 62 MB (`dece5ebd4`), and Alf's 2026-11-27 ruling moves every rule out of the schema into a file its stage runs (`1ca0bdc0b`, 35 rules moved in `380b4ea4e`), so the model's views fell from 315 to 283. This item's thesis, that a store pays for its view count before it reads a row, is now being delivered by that node, without naming the item. **Sharpened 2026-12-01:** R1131's step 30 (`5a6f500e`) measured what complex views cost the build and found planning is no longer the cost (preparing and re-planning about 4 to 5% of the critical chain, 6 to 10% with contention), executing inside view bodies 22.5% and the serial population warm 54%; and the views fell again, 283 to 253, as the occurrence-bindings rules moved into files (`41c4bc70`). The node has not been claimed and still does not name this item. **Sharpened 2026-12-02, close to delivered:** `04ec85c` took the last rule out of the schema (no stage's rule is a view), so a booted store now parses 41 views where it parsed 334 views and rules when R876's node measured 60 MB. The node is still `open` and still quotes the 334, and still does not name this item. | **Discard into R876's node "A store's fixed cost is its parsed views"** (not into R1131), with a changelog line naming `d414d8722`, `1ca0bdc0b` and `04ec85c`; the node should re-run `PopulationHeapProbe` at 0 documents against the 41-view schema and close if the parse cost is gone, citing this item's 2026-09-08 measurement as its baseline. |
| **R801** view-read-census-and-bridge-closure | Backlog | `meta_materialize_dependency`, `intent_bound_table`, `intent_spelled_table` gone. **Sharpened 2026-11-30:** its first layer exists in another shape. R876's `748902023` built a census of which views a test run reads (`ViewCensusReport`, `StatementCensusExtension`, opt-in by system property), which closes over the views a read view names and gives each a verdict; over a verification build it found 3 of 318 views read only by tests, none dead. And the views it would census are shrinking to the model views as the rules move into stage files, while `StageRosterGateTest` now refuses a stage reading a relation nobody declared (`d51779f41`), which is the crossing discipline its second layer wanted, stated per stage. `meta_family_bridge` still exists. **Sharpened 2026-12-01:** the census grew again: R1131's `bd0894cf` makes the statement census time what each statement costs to prepare and to run, cold and warm, which step 30 used to price every rule. **Sharpened 2026-12-02:** the views it would census are now 41, none a rule (`04ec85c`), and the rule plan gate plans every rule file under its own parameters (`7374640`). | **Re-spec to the bridge-closure half alone, or discard**: the census is built as a test tool and the undeclared-read gate covers stage rules; what is left is whether the remaining model views' family crossings need a register. |
| **R820** graphql-field-named-type-index | Backlog | Targets `intent_mutation_routine_seat`, `intent_carrier_routine_hop`, gone. | **Re-spec** onto the `graphitron_` field coordinate relation, or discard if indexed. |
| **R957** key-prefix-index-folding-at-consumer-scale | Backlog | Names `intent_spelled_table` and the registry gate. | **Re-spec** (re-measure on `sis` against current relations). |
| **R861** producer-registration-after-duplication-removal | Backlog | "Does the carrier producer still want a registration": no registrations exist. | **Discard**, recording R955. |
| **R924** stale-rows-follow-the-declared-keys | Backlog | Cites `meta_materialize_dependency`. **Sharpened 2026-12-03: likely delivered.** Its seat, `StoreRefresh.childrenFirst` and the children-before-parents ordering, is `grep`=0, and R876's staging pass (`acd160fc6`, `cb07a66f8` and the per-stage commits) prunes each family leaf to root per source with every in-family foreign key `ON DELETE CASCADE`: stale rows now follow the declared keys. **Discard, recording the staging pass**, after a one-line check that no relation still carries a hand-ordered delete. **Firmed 2026-12-04:** the one-line check is answered. `fb8172b` removed the last `touched_at` (no relation carries it), and its body's other Java seat, `FactSink.parentsFirst`, went with `FactSink` (`2749d1a`); no hand-ordered delete is left to make follow the keys. | **Discard, recording the staging pass** (`acd160fc6`, `cb07a66f8`, `fb8172b`). The currency question R922 answered is not this item's. |
| **R758** fact-model-page-learns-the-registry | Backlog | The registry it wants documented is gone. | **Discard**, recording R955. |
| **R751** meta-family-relations-as-constrained-tables | Backlog | Premise is the `meta_` family stated as VALUES views; `meta_materialize` gone, family shrank. | **Re-derive** against current `meta_` relations. |
| **R827** target-index-exemptions-in-the-model | Backlog | Registered-targets exemptions lived beside `MaterializeRegistryGateTest`; many `intent_*` names gone. | **Re-spec** onto the current exemption set. |
| **R836** fact-schema-prose-plain-language | Spec | Prose sweep names `meta_materialize`, `meta_glossary`, `intent_*` relations; overlaps R1163's prose edge. | **Re-spec against the vocabulary R1163 shipped** (Done 2026-11-12; the direction now lives in the architecture pages under `docs/architecture/`), striking the relation names that are gone. |
| **R877** graphitron-model-house-cleaning | Spec | Cleanup list names `intent_condition_membership`, `intent_field_scope_table`, `jvm_declared_type_ref`, `meta_materialize`; since then also `graphitron_routine_entry` (`d275306`). **2026-12-04:** its proposed roster check "that points at `SdlFactCapture`" names a class `2749d1a` deleted, and the `sdl` gatherer's `meta_gatherer` rows went with it. | **Re-spec**: strike items R876/R955 delivered. |
| **R733** build-wall-clock-guardrail | Backlog | The four `*ShadowTest` classes and `deriveDependencies` it measures are gone; R1131 (In Progress) owns build time. **2026-12-04:** its profile's `FactSink.flush` 2.5% names a class `2749d1a` deleted; the measurement is history, which reinforces the close. | **Re-derive against R1131, likely close.** |
| **R697** name-matching-stratum | Spec | Retired "stratum" vocabulary in the slug and body; `intent_column_match_claim`, `intent_bound_table` gone. **Sharpened 2026-12-03:** the dependency it names as required, "R876's node retiring `FactSink` and `FactWrites` landing", is half met: `FactWrites` is gone (`acd160fc6`); `FactSink` remains. **Sharpened 2026-12-04: the dependency has landed in full.** `2749d1a` deleted `FactSink` with the `sdl` gatherer and edited this body to say so ("R876 retiring `FactSink` and `FactWrites`, which has landed"), so writers name their columns and a generated column costs no writer change. Nothing it waits on is open; only the stratum framing and the dead `intent_` names keep it from Ready. | **Re-spec** and retitle off "stratum": R1163 is Done and the strata account is now the capture and anchor phases. |
| **R851** corpus-directives-to-expect-equals | Spec | `intent_authored_field_claim`, `LauncherSource`, `LauncherResult` gone. | **Re-spec** against current corpus renderer. |
| **R963** one-resolution-tail-for-the-graphitron-gatherer | Backlog | Lists `FieldEndpoints`, `MacroCapture`, `AuthoredClaimRejectionRows`, `intent_*` tail relations (20 of 30 names gone). **Sharpened 2026-12-03:** its one stated boundary ("does not move the decode or touch `GraphitronFactCapture`") names a class `f3a62169d` deleted with the registry decode; no decode is left to resolve a tail for. Firms toward **discard**. **Firmed 2026-12-04:** `4a8a433` deleted `ClassificationDomainCapture` and `intent_type_domain`, and edited this body with a dated note that "the second tail this item would fold holds nothing"; `DerivationStratum` lists no step. With the decode gone (`f3a62169d`) and the classification tail empty, neither of the two tails it would fold into one exists. The deleting commit left the item open (observation 8). | **Discard, recording `f3a62169d` and `4a8a433`.** |
| **R898** candidate-tree-reaches-the-key-column | Backlog | `intent_resolved_node_key_column` and `intent_resolved_type_binding` gone. `431e604` (2026-11-10) states the key column an argMapping path projects out of a node id at its landing (`graphitron_argmapping_landing_key_column`, `LandingKeyColumns`) and refuses a projection that resolves to no column, which is this item's goal; the `trailing_segments = 1` hand-off it describes no longer exists. | **Close as absorbed by R876** (Discard, recording `431e604`) once the owner confirms no reader still re-derives the projection; drop its `depends-on` edge with it. |
| **R902** node-default-key-columns-are-a-grain | Backlog | Same `intent_resolved_node_key_column` premise; a stored `graphitron_node_keycolumn` table now exists. | **Re-derive**: check whether that table holds the primary-key default rows; if so close as absorbed by R876. |
| **R812** key-column-read-per-refused-row | Backlog | `AuthoredClaimConflicts`, `intent_resolved_*` gone. | **Re-derive.** |
| **R718** column-scope-admits-the-chain-terminus | Backlog | Seven of seven cited names gone (`intent_field_path_terminus`, `intent_field_column_scope`, ...); the `PATH_TERMINAL` arm it wants guarded left the tree in an earlier window, with `PARENT_BINDING` (R915, R852). | **Re-derive against R876's per-depth table bindings; likely subsumed.** |
| **R915** producer-result-is-a-field-grain-fact | Backlog | Ten of eleven names gone. | **Re-derive; likely subsumed.** |
| **R929** store-reads-no-referencefor-step | Backlog | Names `intent_*_reference_step_target`, `intent_node_id_decode_*`; reference-step relations reshaped. | **Re-derive.** |
| **R717** / **R719** / **R660** / **R816** / **R979** routine-write and carrier items | Backlog / Spec | Cite `intent_carrier_routine_hop`, `intent_mutation_routine_seat`, `RoutineWriteFacts`, `UnlowerableOrderings`; R876 retired the routine seat model (R876 body: routine call is a row of `graphitron_occurrence_call`). | **Re-spec each against the call-supertype model**; R979 (`mikado-graph-replaces-the-phase-plan`) also names `RoutineWriteFacts`. For R816, the test its plan says "already" pins the behaviour, `MutationRoutineSeatTest.anAuthoredConditionOnTheFirstHopLeavesTheReReadUnanchored`, was deleted by `e446f4c`; name the fact document that replaced it. |
| **R852** field-walk-declared-target-condition-rung | Backlog | `intent_condition_method_route`, `intent_field_column_scope` gone; R876 states "a `@condition` is a call per table its occurrence binds", and R876 stored it on 2026-11-10 (`ff123e8`, `3227e55`: `graphitron_occurrence_condition`, parameters filled per depth). | **Re-derive against `graphitron_occurrence_condition`; likely subsumed.** |
| **R813** derive-package-names-three-jobs | Backlog | `TypeBackingClasses`, `InputOccurrencePaths`, `DemandResidue` gone. | **Re-spec.** |
| **R917** store-too-large-to-service | Backlog | `intent_column_match_claim`, `intent_resolved_field_claim` gone. | **Re-measure on the `graphitron_` family.** |
| **R698** views-carry-keys-not-payloads | Backlog | Cites `intent_resolved_field_claim`; the claim relations were reshaped. | **Re-derive.** |
| **R912** model-owns-every-gatherer | Backlog | `RewriteContext` gone. | **Re-spec.** |
| **R1099** input-navigation-through-output-fields | Spec | Depends on R876; cites `intent_input_occurrence_path(_step)`, `intent_field_path_node`, `columnMapping`, and `graphitron_field_scope_table`, which `4362525` removed on 2026-11-12 with the whole scope-table chain. R876 owns input occurrence paths. **Sharpened this window:** its scope note "`$context`, replacing `contextArguments`, is a later item" is half overtaken: a `$context` pair fills a `@service` parameter (`ebee5e9`) and the `@condition` case is a named R876 node blocked on the condition flip (`7f47d21`). | **Re-spec against R876 landed work**, keep depends-on, and restate the `$context` sentence against `ebee5e9`. |
| **R1096** request-language-column-selection | Spec | Depends on R876; `LocalizedField`, `LocalizedError` are proposals, not stale, but the premise relations should be rechecked. | **Light re-check on R876 landing.** |
| **R1033** nodeid-census-of-table-only-targets | Backlog | **Carried from 2026-11-12, reinforced.** Goal is build-time guarantees for a `@nodeId(typeName: T)` whose `T` is a `@table` type without `@node`, decoded from catalog metadata. R876 made that shape a refusal: `288e993` and `9600dc4` remove the walk's catalog decode and `GraphitronSchema.catalogNodeDecodes`, and the store refuses the target as `NODE_ID_TYPE_NAME_UNDECLARED_STUB`; a declared stub is the supported form and gets its encode and decode from `graphitron_node`. `graphitron_node_id_instruction_rule` and `resolved_type_kind`, which its scope notes build on, are also `grep`=0. The walk's stub path itself has since gone (`a0d52c2`: a node this subgraph does not resolve is a `NodeType` carrying `resolvable`) and every `@node` implements `Node` (`51f5901`); `NODE_ID_TYPE_NAME_UNDECLARED_STUB` is still the refusal. The 2026-11-16 window's `5e847269` refreshed its `graphitron_node_type` cite to `graphitron_node` without touching the Goal, and its LSP sibling R1034 was delivered by `d2192619` (§A). | **Discard, recording `288e993` and `9600dc4`**, in the same commit as R1034, unless the owner wants the undeclared-stub refusal relaxed, which would be a new item stated against `graphitron_node`. |
| **R562** synthesised-connection-fields-as-coordinates | Backlog | **Carried, sharpened.** Premise is that a synthesised connection's `totalCount` and `facets` "exist only as emit" with nothing in the fact base. R876 then stored the connection (`graphitron_connection`, `graphitron_edge`, `6be2bbb`, `f91a76d`) and registered every connection, `PageInfo` and facets field (`f3f6285`, `a52cbf8`, `9ebdc2f`); `ExemptionRegistry.OPERATION_KNOWN_GAPS`, the gap it measures by, is `grep`=0. Next the positions a connection's fields fill, `TOTAL_COUNT` and `FACETS` among them, became stored and read (`7cfa62c`), `ConnectionsQuery.byField` reads them, and every connection is a class `ConnectionsEmitter` renders from the store (`238f6ac`); the `ConnectionResult` carrier its body names is gone. **2026-12-02:** the `@asFacet` node ("the former R606") moved with R876's emitter branches into R1228, so a discard line should name R1228's node. | **Close as absorbed by R876** (Discard, recording `7cfa62c` and `238f6ac`) after a one-line check that no reader still treats `totalCount`/`facets` as emit-only. **Sharpened 2026-11-19:** what fills a connection's `totalCount` and facets is now stored per producing occurrence (`47b273a77`), the facets records and the producers' closures read the store (`06d2583b0`), and R606, which the prior audit named as holding the remainder, was itself discarded into R876's `@asFacet` node (`6a7b9ef82`). Nothing of this item is left outside R876. |

### B.3 Recent windows: work landed against a filed item, or its mechanism moved under it

| Item | Status | What changed | Recommended action |
|---|---|---|---|
| **R872** warm-capture-empties-unpartitioned-catalog-relations | Spec | **New, and missed by prior audits.** Goal: the store states what a source owns in its foreign keys (`ON DELETE CASCADE` inside a family, `ON DELETE SET NULL` from a family root into the registry) and stops deciding how each gatherer refreshes, removing `StoreRefresh`'s `PARTITIONED` list and the twenty-one hand deletes (seven in `StoreRefresh.clear`, fourteen in `CatalogFactCapture.clearSchemaSources`). `PARTITIONED` and `clearSchemaSources` were already `grep`=0 at `7ecd551`. This window R876's staging pass delivered most of the rest by another route: `acd160fc6` stages, prunes and merges the catalog family per source with "every foreign key inside the family delet[ing] downstream (twenty-two gained `ON DELETE CASCADE`)" and the hand deletes gone; `cb07a66f8` does the same for the code family per classpath entry; `touched_at` is in 8 files where it was in 334. Its design also rests on `GraphitronFactCapture.decodingInto`/`capture` (deleted, `f3a62169d`) and `StoreRefresh.childrenFirst` (gone). Last edited 2026-09-25, 2,100+ lines. **Firmed 2026-12-04:** `fb8172b` dissolved the last `touched_at` and the reading-instant refusal; `2749d1a` deleted `SdlFactCapture` and `StoredRecipe`, two more of its seats. Nothing in its plan is left that the staged store does not already do, bar the root-into-registry `SET NULL` edge. | **Discard, recording `acd160fc6`, `cb07a66f8` and `fb8172b`.** If the root-into-registry `ON DELETE SET NULL` edge (each owner reaping on its own cadence) is still wanted, refile that as one short item; drop R857's `depends-on` edge in the same commit. |
| **R931** synthesised-type-exact-name-collision | Backlog | Goal: an exact name collision between a type `@asConnection` mints and another registered type is a typed rejection, not last-registration-wins in `ConnectionPromoter.registerSynthesised` (schema-transform side) and "a silently misrouted mint" (capture side). R876's `29a3082fc` delivered the capture side: a name minted more than one way is `MINTED_NAME_CONTESTED` at each carrier, stored as `graphitron_minted_conflict` and never withheld silently, and a declared type that falls short of what would be minted is `MINTED_TYPE_DECLARED_SHORT` (a conforming declared type is accepted by design). `ConnectionPromoter.registerSynthesised` still exists on the walk's side, which R876 is dissolving; last edited 2026-09-07. | **Re-derive against `29a3082fc`**: if the walk-side last-wins cannot be reached once the store refuses the schema first, **discard, recording `29a3082fc`**; otherwise narrow the Goal to the walk side. |
| **R1188** column-coercion-cost-is-bounded | Backlog | **Carried.** Filed 2026-11-16 with two halves. The first, a digit and magnitude bound before any arithmetic in `ColumnValues`, **landed** as `9e78856a2` (`ColumnValues.inRange`, gates waived by the user) and the body's progress note says so. The second, a configurable limit on how many representations or ids `_entities` and `Query.nodes` take, is open with Spec-level questions recorded (where the limit is configured, one limit or two, a finite default refusing requests that succeed today). The Goal still states both halves, and the status says no work has started. The 2026-11-19 window's `d319968ea` extended the landed half to every client value bound at a column (`ColumnValues.fromWire`), which the body does not record either. **Sharpened 2026-11-24:** `b1f7d9c` (`feat(scalars)`, no item) bounds a document's numeric literals and any number handed to a `@scalarType` scalar at a thousand digits (`BoundedCoercing`; the document side moved onto graphql-java's own lexer in `c58f386`), the request-side twin of the landed half, also unrecorded here. **Sharpened 2026-11-25:** the progress note was refreshed (`7fb62a7`: the bound is a private precondition of every `ColumnValues` entry point, `2aad5ed`, stated once in the federation reference, `699fb94`) but the Goal and status were not. Meanwhile R1199 settled the configuration question the remaining half leaves open, by precedent: a cap on a lookup's vouched-for values is a runtime hook shaped like `BatchSizeLimit`, `VouchedValueLimit`, default 1000, failing closed below 1 (Filip, 2026-11-24, `5d12118`), and `BatchSizeLimit` already chunks `_entities`, `node` and `nodes` (`batching-model.adoc`). The architect's lean recorded in the body, a build-time parameter in a `store_graph_*` relation, now runs against that precedent. | **Narrow the Goal to the representation limit** (move the landed bound to a "Delivered" note, or record it as its own changelog line) and **move to Spec**, since the open questions are already Spec questions; in Spec, weigh a runtime limit beside `BatchSizeLimit` and `VouchedValueLimit` against the build-time parameter, and say why the two lookups would differ if they do. Every tree name it cites resolves. |
| **R730** capture-api-residue-after-nodehood-move | **Ready** | **Carried from 2026-11-18.** The item is two things: fix the dangling `{@link}`s in test sources, then extend "the gate" to test sources. Its whole account of the gate ("the `check-link-references` execution of `maven-javadoc-plugin`", the `pom.xml:349` `sourcepath` trap, the `show` level trap, the eleven-reference measurement) describes a mechanism that **no longer exists**: R1131's `1a4c16923` (2026-10-31) moved the gate into javac as `-Xdoclint:reference/protected` on `default-compile`, and the pom comment now says "Main compile only ... The gate never covered test sources". Its motivating seventh site, `WarmStartRefreshTest.aWarmRefreshOverAMultiPackageCatalogCompletes`, was **deleted** on 2026-11-17 (`c7c5ecbe1`), and the six dead `NodeDeclaration` imports it lists are at old paths (`graphitron/.../capture/SdlFactCapture.java` now lives in `graphitron-model`). The goal survives and is now cheaper: one `default-testCompile` execution taking `${graphitron.doclint}`, plus whatever that surfaces. **2026-12-04:** one of its listed dangling-link sites, `SdlFactCapture.java:25`, is a file `2749d1a` deleted; the re-measure the action asks for will drop it. | **Move back to Spec and re-spec against the javac gate**: re-measure the test-source backlog with `-Xdoclint:reference` on `testCompile`, drop the javadoc-plugin traps section, drop the deleted seventh site, and decide the `/protected` scope question for package-private JUnit classes (the pom comment calls widening "a separate decision"). |
| **R234** jooq-embedded-and-udt-input-backings | Backlog | **Carried from 2026-11-18.** Wants jOOQ embedded and UDT records admitted as non-table input backings. R876 took the embeddable half into its plan in the 2026-11-18 window: an embeddable is now an `EMBEDDABLE` field of `sql_table_field` with `sql_embeddable_column` (`cc15da5bc`), `COLUMN_UNRESOLVED` under an input named like an embeddable names it (`d7515b749`), and the node "A nested input under a jOOQ record binds to the embeddable it names" is open on Alf rulings of 2026-11-17 and 2026-11-18. Its cited code, `TypeBuilder.buildNonTableInputType` (`TypeBuilder.java:1688`), is `grep`=0; last edited 2026-07-13. | **Narrow to UDT records** (or discard if UDTs have no consumer), recording that embeddable binding is R876's node; restate the "today" paragraph against the store's `sql_table_field`. |
| **R1108** manual-catches-up-with-owned-connection-engine | Backlog | **Carried from 2026-11-18.** A docs audit taken on 2026-10-27 against the mount-era runtime: `Graphitron.runtime(dataSource, dialect)`, "identity mounting", `SessionMountException`, "A throwing `mount` evicts the connection". R1119 slices 8c.2 and 8c.3 (`e3a3ecf68`, `abe204f25`) replaced that runtime with a `ConnectionSource` the request is given, retired `<mount>`/`<unmount>` (`SessionStateBinding` keeps them only to refuse them), deleted `SessionMountException` and `GraphitronSessionHook`, and rewrote `runtime-api.adoc` and `mojo-configuration.adoc` in passing (both now document `ConnectionSource` and `ConnectionSources.mounting`). Several findings are therefore fixed and several describe code that is gone. | **Re-audit the manual against trunk after R1119's slice 8c** and rewrite the findings list; likely much smaller. Consider folding the remainder into R1119's before-Done documentation bullets. |
| **R468** oracle-ras-session-hook-execution-coverage | Backlog | **Carried from 2026-11-18.** States that session identity "mounts through the `<sessionState>` method hooks (a static `<mount>` method ... passed to `<unmount>`)". Those plugin hooks are retired (R1119 `e3a3ecf68`); mounting is now the consumer's `ConnectionSources.mounting`, so the code an Oracle execution test would cover is consumer-side wiring around a generated source. | **Re-spec** against `ConnectionSources.mounting`, or **discard** if Oracle RAS coverage is now a consumer concern rather than generated code. |
| **R1159** evicted-connection-returns-to-pool-dead | Backlog | **Carried from 2026-11-18.** Title and premise are "a rejected mount poisons the pool" through `PinnedConnection.evict`. The mount is now the consumer source's (`ConnectionSources.mounting`) and Graphitron "owns each lease's lifecycle" through `release()`/`abort()` (`ConnectionRuntimeClassGenerator`); `abort()` is still how a lease that cannot be settled is discarded, so the Agroal hazard it found may well survive on the settle path. | **Re-derive**: reproduce on the current lease (`abort()` after a failed settle) and retitle off "rejected mount"; discard if the lease path no longer reaches `Connection.abort` on a pooled wrapper. |
| **R1139** field-condition-override-over-unbound-argument | Backlog | **Carried, sharpened: now very likely delivered.** Goal: under a field-level `@condition(override: true)`, an argument matching no column is accepted when a parameter of the condition method reads it and rejected when none does. The store has stated both halves since the 2026-11-19 window: a filter argument naming no column is `COLUMN_UNRESOLVED` only where "no override reads it" (`95259039f`), and a slot an overriding condition leaves unread is `ARGUMENT_UNBOUND` (`9134c3673`), both read off `graphitron_occurrence_taken`. The prior audit's one open doubt was whether the walk still refused kreg's `spraakkoder` shape first. **The 2026-11-20 window's `540f078` deleted both walk refusals** (`mintCascadeVerdict`'s use-keyed verdict and `projectFilters`' refusal of an `UnboundArg`), keeping only the case of an argument with its own `@condition(override: false)`, which is not this item's. `defects/filter-column-unresolved` pins the shape: `filmsByBogusKeyAndPrefix` has a field-level override whose method reads `titlePrefix`, an argument naming no column, and only the unread `bogusKey` is refused. The check its Direction says to reuse (`SuppressedSlot`, `ReadSet`) is deleted, and the argument-level item it depends on has shipped. | **Discard, recording `9134c3673`, `95259039f` and `540f078`**, after running the item's own minimal case (`@splitQuery` with a `@reference` condition path, which the pinned fact document does not combine) as a fact document. If that combination is still refused, the refusal is a walk leftover and a node of R876, not this item's Direction. **2026-11-24:** R1205 was filed for the `@nodeId` sibling of this shape without naming R1139. **2026-11-25:** R1205 (now Spec) names R1139 and agrees it is delivered; when R1139 is discarded its changelog line should point at R1205 as the case that remains. |
| **R509** bulk-dml-payload-input-order | Backlog | **Carried from 2026-11-19.** Its product stance is that bulk mutation payloads match input order "wherever we can make that true by construction", with a lint wherever not, worked per verb (UPDATE by a threaded `idx`, INSERT by pinned engine behaviour, DELETE undecided). Alf ruled on 2026-11-18 where input order is **owed**: only on a plural identifying field, declared by `@lookupKey` on a root field or taken by an insert, a delete or a routine write with one list argument answering a list (`docs/architecture/reference/code-generation-triggers.adoc`; `graphitron_occurrence_input_order`, `fc065a143`). That settles the scope question the item leaves to Spec, makes the obligation a stored fact a refusal can read instead of a walk-side lint, and does not name bulk UPDATE among the shapes that owe it. Its mechanism cites (`TypeFetcherGenerator.emitKeysTransaction`, the `rows<Name>` companion) are walk-side. Last edited 2026-07-21. | **Re-spec against the ruling**: state each verb as "owes input order per `graphitron_occurrence_input_order`, or does not", decide whether bulk UPDATE is in, and replace the proposed lint with the store's refusal where one applies. Check the same ruling against **R242** (Spec, §C.4), whose positional-`null` contract it now partly states ("a row gone by the time it is read leaves a `null` in its slot"). |
| **R1110** single-field-over-to-many-path-returns-arbitrary-row | Backlog | **Carried from 2026-11-19, light.** The defect is live for reads (`OrderByResolver`, `ProjectionUnitRenderer` and `SplitRowsMethodEmitter` all still exist). Two things moved under it: the "target-side columns cover a candidate key" primitive it says both it and a sibling item need is now a stored fact, `graphitron_join_path_step_to_one` (`b346c4f03`), and for the routine-write case Alf ruled the second of its two "Which fix" options, a single-record field over a path that fans out is a defect, refused as `ROUTINE_WRITE_PATH_FANS_OUT` (`578eab1e7`). | **Keep; restate "Open for Spec"** to name `graphitron_join_path_step_to_one` as the to-many test and record the routine-write ruling as precedent for the read side (or say why reads differ). A good candidate to move to Spec now that the primitive exists. |
| **R592** lint-rule-reference-page | Backlog | **Carried from 2026-11-20, sharpened.** Wants a manual page for "a closed set of fifteen rules" in `LintRule`, on the grounds that `diagnostics-glossary.adoc` is error-only, "a warning has no glossary-shaped home", and a consumer configuring `<lint>` must name ids documented nowhere. `LintRule` held 22 ids at the prior audit and holds **21** now, because a second lint drained into the store this window (`validation-column-unchecked` is the stored warning `VALIDATION_COLUMN_UNCHECKED`, `8fffe9c`). More to the point, the store answered the question for its own warnings in the 2026-11-20 window: every defect code, warnings included, has a guidance fragment and an anchored entry on a reference page rendered from the store (`b489997`, with severity per entry), the editor links to it (`5684aa4`), `<disabledRules>` takes a stored warning's code beside a lint id (`5e2ab52`), and the first walk lint, `splitquery-redundant-on-record-parent`, was retired into the stored warning `SPLIT_QUERY_REDUNDANT` (`e38c49c`), with the commit saying the service-child and discriminated-interface-child lints "join it when they move". So the page it plans would document a set that is draining into one that documents itself, and the coverage meta-test it proposes (`DiagnosticsDocCoverageTest`-shaped) has a store-side equivalent already (the store refuses to create itself while a deferral has no guidance). Last edited 2026-08-04. | **Re-spec, smaller**: decide with R876's owners which `LintRule` ids are staying in Java (the nine `ENGINE` naming rules and the version-lag advisories look like they are) and document only those, on or beside the rendered defects page, so `<disabledRules>` has one place to look ids up. Discard if the ruling is that every lint becomes a stored warning. |
| **R654** resolver-coordinate-verdict-precedence-sweep | Backlog | **Carried from 2026-11-20, sharpened.** It lists four seats where a reflection or binding rejection masks a coordinate-level verdict. Two are gone, and this window removed the code under them, not only the reporting: the `@sourceRow` seat went with the directive, and the "root `@service` residue" seat went with `ServiceDirectiveResolver` and `FieldBuilder`'s four service classify branches (`93f8329`), after `f67e17b` had taken the `$source` sigil rules. A stored verdict has no reflection step ahead of it to be masked by. `@externalField` (`validateComputedField`, `ServiceCatalog.reflectExternalField`) and `@condition` with `@lookupKey` (`FieldBuilder.projectForFilter`) still resolve, though R555 folds `@externalField` into `@service` and the condition flip is R876's next. Last edited 2026-08-13. | **Re-derive the two surviving seats against the store**: for each, write the masking case as a fact document and see which message the build gives now. Narrow the item to whatever still masks, drop the `@sourceRow` and root-`@service` bullets, and discard if neither does. With the condition flip pending, the cheaper course is to **discard and hand the `@condition` with `@lookupKey` case to that flip as a document**. |
| **R555** deprecate-externalfield-fold-into-service | **Ready** | **Moved from §C.5: its plan is written into a class that no longer exists.** The item folds `@externalField` into `@service` by a "classifier fold": a `ServiceCatalog` dispatch entry returning a sealed contract classification, a `Computed` arm on `ServiceDirectiveResolver.Resolved` "placed at all four `FieldBuilder` call sites", a narrow `switch ((ServiceDirectiveResolver.Resolved.Success) resolved)`, and a fix for a non-batched child that "classifies to `ServiceRecordField` today" under `validateServiceRecordField`. `93f8329` deleted `ServiceDirectiveResolver`, `FieldBuilder`'s four service classify branches, `ServiceRecordField` and the service arms of `GraphitronSchemaValidator`; `4df4e92` made the store the only judge of a `@service` field. Nine names in its body went this window, on top of `CompletionData`, `ClasspathScanner`, `PkLessParent` and `AuthoredClaimConflicts` from earlier ones. The goal stands (one directive, a deprecation warning, the `ComputedField` path kept), and `@externalField`'s own seat (`validateComputedField`, `reflectExternalField`) is still in the walk. **Sharpened 2026-11-25: its direction now conflicts with R876's plan.** R876's Mikado node "`@externalField` is `@routine`" makes an `@externalField` method a value form bound to the parent's table, its readers moved to the form, "and the directive is deprecated later as an alias" of `@routine`, not of `@service`. The node went from `blocked` to `open` this window when R454's `a81ed52` made every method state the jOOQ call form its signature offers (execute, value, table, aggregate), which is how a `Field`-returning method is recognised. The two items now plan opposite folds of the same directive. | **Move back to Spec and re-spec against the store**: say what a `@service` whose method returns a jOOQ `Field` is in `graphitron_occurrence_producer_service` terms (a new producer kind, or a refusal that points at `@externalField` until it is one), where the deprecation is raised (`no-deprecated-directive-usage` is an `ENGINE` rule and can stay), and consult the principles-architect. A session that picks this up as written will go looking for four call sites that are gone. **Before any of that, get a ruling from Alf or Filip on the target**: if R876's node stands, **discard R555 into it** with a changelog line naming the node; if `@service` is the target, R876's node line changes instead. The board should not carry a Ready plan and an open node for opposite folds of one directive. |
| **R837** table-less-jooq-record-input | Spec | **New.** Goal: a `@service` parameter that is a jOOQ record with no table behind it generates instead of classifying fine and then failing with the wrong message. Every stage of that sentence was the walk's. Its emitter plan is "a sibling to `JooqRecordInstantiationEmitter`" (deleted, `93f8329`) fed by `ServiceMethodCallEmitter` and `MappingEntry` (deleted, `a5b3134`), with `collectJooqBindings` and `needsDslLocal` also `grep`=0. A service's record is now built by the store's `BuildEmitter.recordHelper`, and what a class is, jOOQ record or not, is decided per graph over captured supertypes (`code_graph_class.is_jooq_record`, `6f772af`). Last edited 2026-08-26. | **Re-derive, then re-spec**: write the table-less record as a fact document and see what the store says today (a build, a stored defect, or a generator bug). The Goal survives only as whatever that shows; the emitter section is rewritten against `BuildEmitter` either way. |
| **R92** catalog-check-constraint-validation | Spec | **Moved from §C.4.** Beyond the long-dead `ConstraintMapping` and `ConstraintSet`, its one integration point is gone: it adds "one additional" step at "the seam call at `TypeFetcherGenerator.java:2069`, calling `validatorPreStep` at `:2201`", and `93f8329` deleted `TypeFetcherGenerator`'s "validation pre-step" with the service fetchers. Whether a service validates is now stated once in the store and read by the emitter (`graphitron_occurrence_producer_service.validates`, `63a0a83`), and a column the validation cannot check is the stored warning `VALIDATION_COLUMN_UNCHECKED` (`8fffe9c`). R1204 also drew a line that bears on its scope: string value validation "is graphql-java-extended-validation's, under R98" (`32a1414`). Last edited 2026-08-06. | **Re-spec against the store-fed validation**: CHECK constraints as captured catalog facts joined to the columns a validating producer writes, not a second pre-step in a generator. Read it beside R98 and R170 so the three validation items share one seat. |
| **R249** nested-argmapping-syntax | Backlog | **New.** Proposes a nested `{ fieldName: <path>, ... }` right-hand side for `argMapping`, resting on "R238's carrier model already accommodates this: paths live on `ValueShape` leaves, not on `MappingEntry` entries". `a5b3134` deleted `MappingEntry`, `ValueShape`, `ArgPath` and the method-call walker; an `argMapping` is now parsed and judged in the store (`graphitron_argmapping_landing`, `ARGMAPPING_UNPARSEABLE`, `a10b7f9`). Two newer items own the neighbouring grammar: R1204 (Done) lets an entry name a generated scalar's component, and R1201 proposes Apollo's `JSONSelection` for `@outbox`'s `construct`, which already has a nested-object form. Last edited 2026-05-27. | **Re-spec or fold into R1201's grammar decision**: if `JSONSelection` is adopted for `construct`, nested `argMapping` should be the same grammar at another site, not a second mini-DSL. Discard if no consumer has asked since May. |
| **R694** service-bean-helper-dedup-by-binding-shape | Backlog | **New.** Says the `create<Bean>` helpers on a `<Type>Fetchers` class are deduplicated by bean class alone, at `InputBeanInstantiationEmitter.collectTransitively` and `TypeFetcherGenerator.registerBeanHelper`, so one bean class backing two SDL input types at two `@service` fields gets one helper. `registerBeanHelper` and `JooqRecordHelperNames` (the record-axis twin it cites as precedent) were deleted by `a5b3134`; `InputBeanInstantiationEmitter.collectTransitively` survives but no `@service` field reaches it, since a service's inputs are built by the store-fed emitter (`BuildEmitter`). Last edited 2026-08-17. | **Re-derive with one fact document** (one bean class, two input types, two services): if the store-fed build keys the helper by occurrence or shape, **discard, recording `a5b3134`**; if it collides, restate against `BuildEmitter`. |
| **R319** warn-on-pruned-unreachable-types | Backlog | **Carried from 2026-11-20, light: unblocked, not stale.** Wants a build warning naming each output type no field reaches. Its 2026-08-06 fact-base note says the deliverable "survives as a detection query over" a derived reachability relation. Both halves now exist: `graphitron_type_schema_reach` states which object, interface and union types the schema leads to (`e459c34`, Alf 2026-11-19, with reach defined as what the schema leads to, not what a result reaches), and a warning-severity defect is logged by the build and suppressible by `<disabledRules>` or `<excludedTypes>` (`8d41905`, `5e2ab52`). Its body still speaks of R279's reachability-pruned classification and R317's single-pass walk. | **Keep; restate as one stored warning** (an anti-join of captured types against `graphitron_type_schema_reach`, with a guidance fragment) and drop the R279/R317 framing. Cheap enough to move to Spec, or to hand to R876 as a node beside `SPLIT_QUERY_REDUNDANT`. |
| **R588** node-without-metadata-diagnostics | Backlog | **Carried from 2026-11-20, light.** The trap is live, but both messages it quotes are the walk's. The first, `column 'id' could not be resolved in the jOOQ table; did you mean: ...`, is now the store's `COLUMN_UNRESOLVED`, whose hint is ranked in `graphitron_entry_defect_hint` (`33d0bcf`) and so still offers the "actively harmful" candidate list; the second is now `NODE_ID_CONTAINING_TYPE_NOT_NODE`. Its plan, "a targeted rejection at the classifier", names the side that no longer reports. | **Restate against the store**: a rule that pre-empts `COLUMN_UNRESOLVED` and its hint where the type implements `Node` over a table with no node metadata, with its own guidance fragment naming `@node`. Check first whether `NODE_WITHOUT_KEY` or `NODE_METADATA_UNREADABLE` already fires there. |
| **R881** write-carriers-never-read-column-nullability | Spec | **Light, not a flag on the plan.** Promoted and rewritten on 2026-11-19 (`e0d6284`, `cdeffbb`); names resolve. Its open question 3 asks for a ruling on whether the unrouted advisory is "a sibling id, a widened `dml-write-length-unrouted`, or none", arguing that retiring a lint id breaks every consumer configuration that disables it. The same day R876 retired a lint id as a breaking change with Alf's agreement (`e38c49c`: "No consumer configures `<lint>` in FS main or this repository") and made stored warning codes suppressible through `<disabledRules>` (`5e2ab52`), which adds a fourth option the question does not list: a warning-severity defect in the store. A second lint id went the same way this window (`validation-column-unchecked`, `8fffe9c`, `feat!` with a `BREAKING-CHANGE` footer), so the precedent is now a practice. | **Add the stored-warning option and the `e38c49c` and `8fffe9c` precedents to question 3** before the Spec review; no other change. |
| **R862** preserve-enum-extraction-through-condition-rewrap | Backlog | **New.** The body already says its defect was fixed under R874 and that the item is now only coverage: "a fixture that proves a jOOQ enum column reaches an input-field `@condition` method as the enum", with the renderer arm that carried the fix named as `ConditionGlueRenderer.nestedExtraction`. That renderer was deleted by the condition flip (`f34cef0`), so the fix it would cover is no longer the code that runs; the store's `ConditionUnitRenderer` renders the call now. The coverage question is more pressing, not less: the enum case may or may not have been carried across. | **Re-target to the store's emitter**: write the enum-to-input-field-condition case as an execution-tier test against the flipped conditions class (or a fact document plus compile), and discard if R876's condition tests already include it. Strike the `ConditionGlueRenderer` paragraph either way. |
| **R776** store-query-mcp-tool | Spec | **New.** Goal: an agent can run its own SQL against the fact store through a `store.query` MCP tool, read-only by the engine rather than by parsing. Its design rests on two claims the tree no longer bears out. It adds "the rights-limited user" to `StoreReader`'s shape; the store already has one, `GraphitronModelStore.READER_USER` (`GRAPHITRON_READER`, "`SELECT` on the schema and nothing else", spelled in the DDL), which the store's reader connects as. And it says the enforcement "is available here but not on the psql door", because H2's wire server needs admin at connect; `32985a3` (`fix(dev)`, landed this window) made the console's client "a rights-limited user holding SELECT on the linked relations and nothing else", with links that "reach the store as its own select-only reader" and a per-session password file, so the psql door now holds the read-only contract structurally too. The MCP `store.console` tool's answer also changed under it (`passwordFile` in place of `password`). Last edited 2026-08-21. | **Re-spec against `READER_USER` and `32985a3`**: the tool's remaining deliverable is the statement surface (SQL from outside, the row ceiling, the answer shape), not the user. Drop the "not on the psql door" contrast and say why an agent needs the tool now that the console is select-only; if the answer is only that MCP is the agent's door, keep it small. |
| **R1179** inline-routine-child-read-surface-crashes | Backlog | **Carried from 2026-11-26.** Goal: a filter or an `@orderBy` argument on an unsplit `@routine` child list is answered with a located error or generated code instead of the `ChildField.TableField` constructor's internal throw (still present, `ChildField.java:445`). Two things in it moved this window. Its order half is already answered: the store refuses an `@orderBy` on a list read inside its parent's query as the deferral `ORDER_CHOICE_ON_INLINE_LIST`, before the walk throws, and R1169's plan says so ("R1179 is left with the filter"). And its notes wait on R1169 ("only once R1169 lands; R1169 rewrites that passage"): R1169 shipped its code (`46c62be`, In Review) and rewrote `routine.adoc`, which now says that on the inline list form "a `@defaultOrder` is the whole read surface". The Goal and the sample schema still present both halves as crashing. Last edited 2026-11-12. | **Narrow to the filter**: strike the `@orderBy` half as answered by `ORDER_CHOICE_ON_INLINE_LIST`, replace the "until R1169 lands" notes with what `routine.adoc` now says, and decide whether the filter case is a stored deferral (the same shape as the order one, and cheap) or a render. Priority 4 bug; still a crash for the filter. |
| **R1114** lsp-field-sort-path-landing-table | Backlog | **Carried from 2026-11-26.** Goal: the editor completes and checks a `FieldSort.name` beside a `path:` against the table the path lands on, instead of going silent. Its plan is mostly a store relation: "a stored `FieldSort` path relation ... its landing table derived in the anchoring phase from the captured foreign keys". R876 landed that this window at its own grain: `graphitron_occurrence_sort_key_hop` states each hop of a `PATH` sort key, forward or backward and whether it reaches one row (`45f753d`), the landing column is a row of `graphitron_occurrence_sort_key_column` (`52a611a`), the path is captured in the one path grammar (`d33dd52`), and a name off the path is the stored `SORT_KEY_COLUMN_OFF_PATH`. Last edited 2026-10-28. | **Re-spec as the editor reader only**: read the landing table from the sort-key relations (keyed by occurrence, so say how the language server maps a `FieldSort` element to it), drop the proposed relation, and let `SORT_KEY_COLUMN_OFF_PATH` be the unknown-column diagnostic rather than a second check. |
| **R935** inline-child-list-orderby-argument-not-lowered | Backlog | **Carried from 2026-11-26, missed by earlier audits.** "Lower a client-supplied ordering onto an inline child list, or refuse the shape", with "which of the two ships" as its question and the plan-tier throw `LauncherCommands.requireResolvedOrderingsAreLowered` as today's answer. The refusal shipped: the store states the choice and refuses the shape with the deferral `ORDER_CHOICE_ON_INLINE_LIST` (category `UNSUPPORTED`, guidance naming `@splitQuery` and `@defaultOrder`), pinned by `defects/inline-list-choice`. The lowering is an open R876 node, "An inline list is emitted from the store in its stated or chosen order, claimed by E", which renders a `NESTED` list's `CHOICE` rows as a run-time switch and deletes the throw and the deferral together. Nothing of the item is outside that node. Last edited 2026-09-08 before this window's one-line edit. **2026-12-02:** the lowering node moved verbatim into **R1228** (`9333d10`), where it is on the critical path under "A child read inline is emitted from the store"; R876 no longer carries it. | **Discard into R1228's node "An inline list is emitted from the store in its stated or chosen order"**, recording `ORDER_CHOICE_ON_INLINE_LIST` as the refusal half; the node should name `LauncherOrderingClosureTest.anInlineChildListCarryingAnOrderByArgumentIsRefusedAtProduction` as the case to rewrite. Best done while R1228 revises its graph for review round 1. |
| **R626** lsp-argmapping-routine-coordinate | Backlog | **Moved from §C.1 on 2026-11-26: R876 filed its subject as a node.** Goal: `@routine(argMapping:)` gets the editor's completions and diagnostics, left side the routine's IN parameters. R876's `2d6bd49` (2026-11-25) filed "The editor completes `argMapping` at a `@routine`" (`open`, off the critical path) with the same design (left side from `sql_routine_parameter` for the routine `name:` resolves to, right side the field's arguments and the departing table's columns after `$source.`) without naming R626. The diagnostics half has a stored answer since `13632ce`: `ARGMAPPING_PARAMETER_UNKNOWN` now judges a root `@routine`'s mapping names against its IN parameters, and the editor shows stored defects. Its cites were already stale (`ArgMappingSupport.resolveMethod`, `intent_resolved_node_key_column`). | **Discard into R876's node**, with a changelog line, carrying over the two things the node lacks: the node-id dot arm (now `graphitron_node_keycolumn`, not the `intent_` name) and the `$session` right-hand literal. Otherwise two sessions will build the same completions. |
| **R411** reject-wire-coercion-nonservice-sites | Backlog | **New, missed by earlier audits; found by this window's `WireCoercionError` subject.** R261's deferred Slice 2: extend the wire-coercion cast guard from the three `@service` sites (A, B, E) to a `@condition` nested input field (site C, through `ConditionResolver.rewrapForNested` and `ArgCallEmitter`'s emitted `(Long) _m.get(...)` cast) and an `@externalField` accessor argument (site D, `FetcherEmitter`). Its premise that it should "consume the Slice 1 predicate unchanged" at "whatever classification site holds them" no longer has a Slice 1 to consume: the walk's `@service` path (sites A, B and E) was deleted by `93f8329`/`a5b3134`, a service parameter's fit is the store's `PARAMETER_MISMATCH`, and since `f34cef0` every conditions class is emitted from the store, so the cast site C names is no longer what the generated condition runs. This window `a806df9` deleted `WireCoercionError.NodeIdDecodedType` (the walk's node-id arm), and R876 filed a node making "whether what arrives fits a call parameter" one stored fact read by the service, routine and condition parameter rules (`9b7a87e`), which is this item's site C stated once in the store. `WireCoercionResolver.checkScalar`, `rewrapForNested` and `legacyArgExtraction` still resolve, as walk code. Last edited 2026-08-06. | **Re-derive against the store**: probe a `@condition` nested `ID`/enum input field typed wrong at its method and an `@externalField` argument typed wrong. If the store refuses both (or R876's new node will), **discard, recording that node**; if `@externalField` (site D) is still walk-emitted and unguarded, re-spec to that one site as a stored refusal. |
| **R181** validate-order-directive-args | Backlog | **New, missed by earlier audits; found by this window's order subject sweep.** Last edited 2026-07-13, it names three problems behind a user's `NullPointerException` in `OrderByResolver.resolveOrderEntries`. Two are store refusals since R876's `bb949ea96` (2026-11-23): an `@order` or `@defaultOrder` writing other than exactly one surface is `ORDER_SURFACES`, whose generated `surfaces_written` column counts `primaryKey: false` as none, which is exactly the "restate the rule" option its Problem 2 offered, and an empty `fields:` list is `ORDER_FIELDS_EMPTY` (Problem 3). Problem 1, an enum value carrying both `@order` and the deprecated `@index`, has no refusal of its own that this audit found in the store's order rules: `graphitron_sort_enum_rule` reads either directive, and `surfaces_written` reads only the `@order` application. Its line cites (`OrderByResolver.java:184-203`, `:244`, `:269-271`, `directives.graphqls:259`, `:288`) are all stale. | **Re-scope to Problem 1** (refuse `@order` beside `@index` on one enum value, in the store, with the fix-it toward `@order(index:)`), recording `bb949ea96` for the other two; or **discard** if `@index` is to be retired outright, which would make the coexistence unwritable. |
| **R798** vocabulary-load-blocks-the-build-watcher-thread | Backlog | **New, light: the thread it worries about now holds a lock.** Its cost is a vocabulary read on the dev loop's watcher thread, bounded only by `DevMojo.SESSION_READ_BUDGET` (30 s, still present), and its sharper half is that the read sits outside every trace span. R1214's `a878c8e9d` (2026-11-29) put every watcher round under one reentrant lock and gave the MCP server a reader of its own, so the rounds no longer share one transaction. If `Workspace.markAllForRecalculation`'s `loadVocabulary` runs inside a round, a slow read now delays every other round too, not only the next swap; if it runs outside, its "contend on one connection" paragraph no longer describes the readers. | **Re-read against R1214's `DevMojo`** and restate which reader and which lock the vocabulary read takes; the span-coverage half is unaffected. |
| **R1137** rejected-type-cascades-into-secondary-diagnostics | **Ready** | **New: a ruling now speaks to its design.** Goal: a type the classifier rejects is reported once and nothing whose only cause is it, by threading a typed cascade rejection through the walk's classifier (`ParticipantListResult` and three callers) and skipping cascaded entries in `GraphitronSchemaValidator.validateUnclassifiedType` / `validateUnclassifiedField`. Every name still resolves, but two things moved. Alf ruled on 2026-12-01 (`182fe42`) that "one mistake may draw more than one defect, but only where the second finding is worth something to the author or keeping it out would cost substantial complexity", naming "a skip list threaded through several rules" as that cost; R1137's plan is a skip list threaded through the walk. And its example, an `@error` handler naming a class the module does not declare, is judged by the store (`graphitron_code_reference_entry_defect_rule`, `graphitron_error_handler_source_rule`), which reports before or beside the walk, so the three-error "Before" may no longer be what a build prints. Last edited 2026-10-31. | **Re-derive before pickup**: run the item's own schema and record what the build prints now. If the store's defect stands first and the walk's cascades are the misleading second and third, weigh them against the ruling (the "not table-bound" suggestion on a stable `Error` interface is worth nothing to the author, so the item may survive narrowed); **move back to Spec** if the plan changes, **discard** if the store already reports the one fault alone. |

## C. Outdated: update references only (work valid, refs stale)

Substance intact; names and line cites drifted. Clusters, with the items each hits:

**C.1 R876-retired names in otherwise-valid items (refresh the cite, keep the plan).**
R846 (see §A), R900 (`argmapping-relation-names-standardise`, `intent_argmapping_binding_leaf`), R934
(`roadmap-bodies-cite-unchecked-store-names`: **its own subject is this very drift**; it should be
Done-or-superseded once the sweep below is run), R961 (`converted-relations-prose-still-calls-them-views`,
`UnregisteredRelationTest`), R854 (`jvm_method_parameter`), R729, R973, R984
(`intent_record_slot_assignable`; the 2026-11-16 window's `744376c8` made the store-fed emitter decode an id of several
node types into the one record slot of whichever member it names, at a `@service` parameter or bean member,
so R984's premise that such a schema "is refused" is partly gone; the per-member overload dispatch it asks
for is still not built, and `BuildContext.admitPolymorphicSlotType` survives only on the walk's side, so
restate the "today" paragraph against `744376c8`), R736 (which since `4a8a433` also cites `intent_type_domain` as what the classification reaches; the schema's reach, `graphitron_type_schema_reach`, is its replacement), R807, R632 (`intent_authored_claim_conflict`). **R534** (`record-key-decode-null-write-erasure`) is In Review and has a row in §C.5. **R1000** (`upsert-names-its-conflict-target`): cites `EmittedAnchor.arguments` as a twin site R998 converts; `EmittedAnchor` was removed (`dbf5acf`, `graphitron_type` is written by macro expansion) and `graphitron_field_path` was already gone. Action: **re-count the upsert sites** (34 files still call `onDuplicateKeyUpdate`) and drop the two dead names; the guard it proposes is unaffected. **R476** (`connection-helper-totalcount-redaction`): the gap is still real, since `ConnectionsEmitter` routes only the `FACETS` member through `ErrorRouter` and the `TOTAL_COUNT` member is still a bare `totalCount(env)` call, but the template it points at, `ConnectionFetcherClassGenerator.facetsDelegate`, was deleted with the per-type connection fetchers (`238f6ac`). Action: **repoint the template to `ConnectionsEmitter`'s facets arm**; the fix is now one arm in one emitter. **R521** (`generated-output-hygiene-sweep`): three bullets describe `ConnectionResult` (its 11-argument constructor, the unread `beforeCursor`, its multitenant variant); the class is gone and connections are store-rendered classes. Action: **strike those bullets or restate them against the generated connection classes**; the rest of the sweep is unaffected. **Note, not a flag: R606** (`facets-container-derives-from-the-store`) is named by `a52cbf8` as the item that retires the new `Facets` command row, so it is live; its opening claim that the facets shapes "exist only in the assembled-schema synthesis" is one paragraph out of date and should mention that row when next edited.

**From the 2026-11-23 window, all from the deletion of the walk's `@service` path (`93f8329`, `a5b3134`); each keeps its plan and needs one cite fixed or one count redone.** **R778** (`screaming-snake-transform-single-spelling`, Backlog): counts "four verbatim copies" of the CamelCase to `SCREAMING_SNAKE` transform and names `ErrorChannelWalker.toScreamingSnake` as one; that class is gone and `toScreamingSnake` is `grep`=0 across the tree, with the transform now named in `GeneratedUnits` and `ErrorMappingsClassGenerator`. Action: **re-count; discard if one spelling is left**, which looks likely. **R518** (`argmapping-grouping-fanout`, Backlog): its resolver change is placed "in the `argMapping` consumers (`ServiceDirectiveResolver` / ...)"; for a service the consumer is now the store's landing (`graphitron_argmapping_landing`). Action: **repoint that bullet**; check the grouping it wants against R1204's component bindings, which added a second kind of dotted entry. **R725** (`carrier-recognizer-conflates-three-scan-verdicts`, Backlog): the three scans (`scanStructuralDmlPayload`, `scanStructuralRoutineCarrierPayload`, `scanStructuralServiceCarrierPayload`) and `TypeBuilder.carrierBinding` still resolve, but the consumer it says needs one family's verdict, "`FieldBuilder`'s `@service` mutation arm (the guard behind `orphanServiceCarrierReason`)", was deleted. Action: **re-derive who still asks**; with the service consumer gone the conflation may have no reader left, in which case discard. **R334** (`readable-condition-arg-extraction`, Backlog): locates the unreadable nested ternaries in `ArgCallEmitter.buildArgExtraction`, deleted when `ArgCallEmitter` was cut "down to `nestedMapValueExpr`". **Sharpened 2026-11-24:** the condition flip (`f34cef0`) renders every conditions class from the store, so the item's condition half, which its own 2026-07-28 note already handed to R552, is gone with `ConditionGlueRenderer`. What remains is its expanded scope (mutation insert-value ternaries, the polymorphic discriminator rebuilt inline, deep input-path extraction in fetchers and `$fields` mappers), much of which sits in emitters R876 is flipping a root family at a time (`5fc05bd`). Action: **re-audit the generated sakila tree at trunk** and restate the remaining sites against whichever emitter produces each; drop the `buildArgExtraction` and condition paragraphs. R85 (§B.1) cites the same method. **R971** (`accessof-leaf-switch-exhaustive`, Backlog): lists `JooqRecord` among the `CallSiteExtraction` arms "minted only by `InputBeanResolver`"; `CallSiteExtraction.JooqRecord` went with `ColumnBinding` and `RecordKeyDecode`, and `TenantDslEmitter`'s service helpers with them. Action: **re-list the arms** before judging whether the switch is still non-exhaustive. R626 (`lsp-argmapping-routine-coordinate`), carried in this cluster, moved to §B.3 this window.

**From the 2026-11-24 window, the condition flip (`f34cef0`).** **R1022** (`multitable-condition-bean-parameter`, Backlog): wants a bean-typed `@condition` parameter on an interface or union field built rather than refused; the refusal it names, `FieldBuilder.isBranchSafeExtraction`, still resolves, but the emit seat it would extend, `InputBeanHelperRegistry` and the walk's glue methods, was deleted, and a participant's condition is now one `ConditionUnitRenderer` method per field and table (with `PARTICIPANTS_SHARE_A_TABLE`, `1c1ac0a`, guaranteeing at most one participant per field and table). Action: **restate the emit half against the store's conditions class**; the refusal half is unchanged until the walk's classification goes. **R1191** (`float-argument-on-numeric-column-cast`, Backlog): the `(BigDecimal) args.get(...)` cast it reports was the walk's condition glue, now deleted; the store's emitter binds a raw value through `ColumnValues.fromWire` by convention (`9922995`). `RequestNumberBoundsTest` still steps around it with `@skip(if: true)`. Action: **drop the `@skip` on one case and run it**; if the query executes, discard, recording `f34cef0`; if not, restate against the store's emitter. Spec's question (accept a `Float` on an exact `NUMERIC` at all) stands either way.

**Carried from 2026-11-19: R1129** (`mutation-transaction-hook`, Backlog, last edited 2026-10-29): its carried-over design registers the hook on `Graphitron.runtime(dataSource, SQLDialect.POSTGRES)`, the mount-era signature; the runtime is now `Graphitron.runtime(dialect)` with a `ConnectionSource` given per request (R1119, `e3a3ecf68`; the prior audit's mount-era sweep missed it). It also promises the hook "at the start of every top-level mutation field's transaction ... `@service` mutations included", which predates `@service(transactionControl: SERVICE)` (`3dfc0ed57`): a service that owns its transactions has no Graphitron transaction for the hook to run in. Action: **refresh the registration example and add the service-owned case to its open question** before it moves to Spec; the item says the design is a draft to be reviewed then, so this is a cite refresh, not a re-spec. **R1125** (`defects-without-an-sdl-position-need-a-home`, Backlog): names `DefaultPageSizeDefects` "and its siblings" as the defect readers a supertype would migrate (`grep`=0 since the defect rules moved to the store), and its first waiting consumer, R1120, has shipped. **R1200** (filed 2026-11-18) is a third consumer: its Open question ("the store has no defect at the grain of a graph's configuration", a new problem relation keyed by graph) is this item's Goal restated, filed without naming it. Action: **add R1200 to "Consumers waiting on it", give R1200 a `depends-on` edge or a sentence pointing here, and drop the dead reader name.** With three consumers the item is worth moving to Spec.


**Found 2026-11-26 by the child-`@routine` subject sweep, carried.** **R447** (`routine-chain-fetch-form-breadth`, Backlog, last edited 2026-07-08): says its four fetch-form extensions "were left as typed `Deferred` landings whose `planSlug` points here". No code names the slug any more (only `roadmap/README.md` does); the shapes are refused in the store, `ROUTINE_LOOKUP_DEFERRED` for the `@lookupKey` composition among them, and `d423f29` this window extended that deferral to a split child `@routine`, which is now a path routine rather than a `ROUTINE` producer. Its closing line hands the child connection to R1169, now In Review. Action: **restate each bullet against the stored deferral that refuses it** (or say none does) and drop the `planSlug` sentence; the four extensions themselves stand. **Note, not a flag: R1074** (`multi-table-child-connection-truncates-composite-key`) offers "a validate-time rejection of composite participant keys on child connections" as the interim. `5048a67` moved the participant key refusals to the store (`PARTICIPANT_WITHOUT_PRIMARY_KEY`, `PARTICIPANT_KEYS_DIFFER_IN_ARITY`, arms of `graphitron_occurrence_participant_entry_defect_rule`), so that interim, if wanted, is a third arm there rather than a walk validator; the truncation itself is untouched.

**C.1b Two items for one defect, its input-side twin fixed in the 2026-11-18 window.** **R688**
(`nested-backing-class-binary-name-in-emit`, Backlog, 2026-08-17) and **R1109**
(`nested-record-class-renders-binary-name`, Backlog, 2026-10-27) describe the same bug: a nested result
class reaches an emit site as its binary `Outer$Inner` name through `ClassName.bestGuess`, so generated
fetchers do not compile. R1109 was filed without naming R688. R876's `6d2a5f786` (2026-11-17) fixed the
same mistake on the input side (`InputBeanResolver` now spells a nested bean with `ClassName.get`) and
`6daf7aebb` made the capture build nested record beans, but neither touched the output emit seats
(`FetcherEmitter` still exists; `bestGuess` is still called in 10 `emit/` and `plan/` classes). Action:
**discard R1109 into R688** (keeping R1109's MutationScopeService reproduction), and restate R688's
"today" against the store-rendered emitters and the `6d2a5f786` precedent.

**C.2 `CompletionData` / `CatalogBuilder` / `LspSchemaSnapshot` / `CatalogFacts` (dissolved by R876 / R638).**
**R427 (Ready), R555 (Ready, now §B.3), R684 (Ready), R730 (Ready)**, R152, R381, R594, R397, R528, R557. R536 moved to §A.
**R397** (`error-directive-on-query-fields`), sharpened: its opening says the error channel "already works" for query fields because `WithErrorChannel` is implemented by `QueryServiceTableField`, `QueryServiceRecordField` and `QueryServicePolymorphicField`; all three were deleted (`93f8329`) and a service's channel is the store's. `WithErrorChannel` survives on the walk's remaining leaves. **Restate the "today" paragraph against the store-fed service fetcher** before judging what `@error` on a query field still lacks.
**R557** (`split-query-marker-sweep`), carried: beyond `CatalogBuilder.projectFieldClassification`, its model enforcer `TenantBindingIndex.sweepUnreachedMarkers` is described as covering `@globalData`, a directive removed by `a45a9f590`, and one of the inert positions it wants a verdict for, `@splitQuery` beside a child `@service`, is now an engine lint read off the store (`splitquery-redundant-on-service-child`, `936808ba9`), which is the shape a store-side sweep would take. **Sharpened 2026-11-20:** the "record-parent implicit split" it lists as an inert position is now the stored warning `SPLIT_QUERY_REDUNDANT` (`e38c49c`), raised on a table-bound field under a class-backed parent and on every payload data field, with the service-child and discriminated-interface-child lints named to join it. Two of its inert positions therefore have a stored verdict and the code is already named for the rule; **re-spec it as the remaining arms of `SPLIT_QUERY_REDUNDANT` plus a refusal for positions that are neither consumed nor redundant**, and drop the `CatalogBuilder` seam. **Sharpened 2026-11-26:** a third position now has a verdict. R1169's `46c62be` (Alf, 2026-11-25, `7545b38`) makes every child connection split whatever it carries, so `@splitQuery` on a child connection is inferred, and written there it is redundant and warns (`SPLIT_QUERY_REDUNDANT`, pinned by `defects/split-query-redundant`'s `Actor.filmsSplit`). The positions left for the sweep are fewer each window; re-count them before re-specifying. **Sharpened 2026-12-02:** `7d74cc9` (Alf, 2026-12-01) moved `SPLIT_QUERY_REDUNDANT` to the occurrence-depth stage and has it read a source's new `SELECTED`/`HANDED` basis, so a `@splitQuery` on a field nested at any depth under a handed record is now ignored with the warning too. That is a fourth position with a stored verdict, and the basis column is the fact a store-side sweep would read for the rest.
These four Ready items are the highest-value refresh before pickup: each names `CompletionData` (and R555
also `ClasspathScanner`, `PkLessParent`, `intent_authored_field_claim`; R684 also `CatalogFacts` and
`LspSchemaSnapshot`).

**C.3 `@sourceRow` / lifter / `SourceRowDirectiveResolver` removal.** R180
(`record-parent-column-read-helper`, `SourceRowDirectiveResolver`, `backingClassOf`), R654 (now §B.3), R412
(`buildLifterRowKey`; since 2026-11-23 also `checkServiceReturnMatchesPayload` and `computeServiceRecordReturnType`, two of the emit sites in its title's list, so **re-count its sites**), R135 (`validateLift`, still carried). `@sourceRow` was removed by R876.

**C.4 Carried long-standing drift, still `grep`=0:** `TableInputType` (R337, R257, R213), `looksLikeSourcesShape`
(R220), `ConstraintMapping` / `ConstraintSet` (R98, R170; R92 moved to §B.3), `LookupValuesJoinEmitter` /
`SingleRecordTableFieldFromReturning` (R242), `MutationUpsertTableField` /
`MutationUpdateTableField` / `additionalConditions` (R245, R145), `TypeClassGenerator` /
`TypeConditionsGenerator` (R35), `DescriptionNoteApplier` / `TagApplier` / `RewriteSchemaLoader` (R252,
R298), `JavaTypeKey` (R219), `PayloadAccessor` (R537, R304), `FkHop` (R485), `CatalogRefreshTest`
(R764, R822: R832 reworked it), `SchemaDirectiveRegistry` (R599: R494 deleted it, so R599 may be
subsumed), `RootLauncherSqlBaselineTest` / `DmlSqlBaselineTest` / `BatchedChildSqlBaselineTest` (R774, R669
(sharpened 2026-11-30, §C.6), R720, R829), `IdReferenceShimClassificationTest` (R615),
`FetcherBodies` (R280), `walkerDiagnostics` (R601), `descendUnknownArgs` (R578), `PojoInput` (R337),
`MutationCompoundInsertField` (R122), `ServiceMethodCallWalker` (R257, since 2026-11-23), `ErrorUnionType` / `TableUnionType` (R278).

**C.5 Ready and In Progress items with stale cites (the cheapest-to-fix, highest-impact set):**

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R838** declarative-comment-style | Ready | Cites `RewriteSchemaLoaderTest` as one of three tree hits; the class no longer exists. | Update the count to two hits. |
| **R1168** shadowed-error-handler-is-reported | Ready | **Carried, sharpened a fourth time.** Four of its plan sections are now out of step with the tree. (1) "Platform throwables" plans a capture R876's `8cd9d91a6` (2026-11-16) **delivered** (the classpath gatherer reads `jrt:/` as a source of kind `PLATFORM`). (2) The generated `GraphitronClientException` section rests on `graphitron_runtime_class` (`grep`=0) and is an open R876 node since `edac463f9` (Alf, 2026-11-17), with `scenarios/error-handler-client-exception` pinning current behaviour. (3) **From 2026-11-20:** "Warnings in the build log" **landed under R876** (`8d41905`), which the body now says in one sentence while keeping the full plan below it; and its "Demotion" section plans "a list parameter naming codes to report as warnings" beside decision 1's claim that the lint channel's `<disabledRules>` seat "has no path" to defects, where `5e2ab52` made `<disabledRules>` and `<excludedTypes>` suppress a stored warning by code and deleted the `LintConfig.validated` a review round compares against. Demotion (error to warning) and suppression (warning to nothing) are different acts, but they now share a configuration seat the plan does not mention. (4) **New this window:** "Rule 8 goes" lists what to delete: `ChannelRuleChecks.checkDuplicateMatchCriteria`, "its call in `ErrorChannelWalker`", the `FieldBuilder` copy, and `ErrorChannelWalkerTest`'s rule 8 arm. `ErrorChannelWalker` and its test were deleted with the walk's service path (`93f8329`), so half that list is done and the rest needs re-counting (`checkDuplicateMatchCriteria` is in three files now). `8187c8f` also fixed the generated client exception's contract, the subject of section (2). **2026-12-04:** the `touched_at` its new relation was to carry is now on no relation (`fb8172b`). | **Move back to Spec**: strike the platform-capture and build-log sections as delivered (`8cd9d91a6`, `8d41905`), replace the client-exception section with a dependency on R876's node, restate Demotion against `<disabledRules>` and `graphitron_entry_defect_site.suppressed`, and consult the principles-architect. The shadowing rule itself stands, and with three sections delivered or moved the item is now mostly that rule. |
| **R427** relevance-ranked-search | Ready | `CompletionData`, `SearchBacking`, ... (19 of 59 names gone two audits ago). **One more since 2026-11-23:** it points at `QueryServiceTableField` as a leaf carrying a precedent for its own, deleted by `93f8329`. | **Re-spec the Current state section** before pickup. |
| **R555** deprecate-externalfield-fold-into-service | Ready | Its classifier fold is written into `ServiceDirectiveResolver`, deleted on 2026-11-22 (`93f8329`); since 2026-11-24 R876's open node folds `@externalField` into `@routine` instead. | See §B.3: **a ruling on the target, then back to Spec or discard**. |
| **R684** consumers-share-relations-not-queries | Ready | `CatalogFacts`, `LspSchemaSnapshot`, `CompletionData`. | Refresh cites; part of its premise (CatalogFacts retirement) shipped. |
| **R730** capture-api-residue-after-nodehood-move | Ready | `CompletionData` retired by R876; more importantly the gate it extends moved into javac and its seventh site was deleted. | See §B.3: **back to Spec**. |
| **R427** (addendum) | Ready | **Carried, still undecided:** `28c66dd` (2026-11-12) added an open question raised from R876's connection thread, "Does a hit being an edge reopen decision 1?", marked not decided. | A Ready item carrying an undecided question that may reopen a spec decision should **go back to Spec until it is answered**, or the question be ruled out of scope in the body. |
| **R1113** transactional-outbox-directive | **In Review** | **Carried, twelve days at the gate with no review commit** (none in the 2026-11-27 to 2026-11-30 window or the 2026-11-30 to 2026-12-01 window either). Moved In Progress -> In Review on 2026-11-19 (`fcbceef2`) with phase 4's shipped commits and a handover. The three stale cites the prior audit listed were not touched and now sit in a body a reviewer reads as the record of what shipped: the Rejections bullet cites the `DefaultPageSizeDefects` precedent (`grep`=0 since the defect rules moved to the store); Phase 4, marked shipped, places the classification "in the emitted runtime, beside `isMountFailure`", renamed `isAcquisitionFailure` by R1119's `e3a3ecf68`; and the same section says "`acquire` calls the `DataSource`", where a request's connections come from the `ConnectionSource` it is given. Phase 1b's "mounted handle" describes the retired plugin `<mount>`. The 2026-11-20 window's `edb8b21` also made the outbox's JSON helper take any `Iterable`, and R1201 was filed against this item's `event` default and flat payload. This window R876 added two refusals on its surface: a pom `<outbox>` payload mapping that does not parse fails the build as the configuration is read (`3740eb4`), and a `$context` pair at `@outbox` is `CONTEXT_SITE_UNSUPPORTED` (`ebee5e9`), which agrees with its decision 7 ("`$context`. Not offered"). **2026-12-02: thirteen days, and what it delivered is now being changed under it.** Its one edit this window repointed a routine-write node from R876 to R1228 and left the three cites. Meanwhile **R1224** (Ready) was filed, ruled (Filip, `cb2cbfe`, `c229d35`) and promoted to replace the after-the-field success write for a `transactionControl: SERVICE` field, which is R1113's shipped behaviour; R1224 does not name R1113, and R1113's body does not know R1224. **Sharpened 2026-12-03:** R1224 is Done, so the prior conflict is settled in R1224's favour, and R1233's `90a4483d3` edited this body (savepoints, no joined scope). Still stale: line 327 says phase 3 "starts once R1101 phase 2 (nested scopes join the field transaction) is on trunk", a phase Filip's ruling `aadeb3090` withdrew; the body names neither R1224 nor R1233; and line 269's `@outbox` entries "with the same `touched_at` mark and sweep" describe a refresh R876 has since staged. The Done reviewer should read the delivery against R1224's and R1233's changes to the same settle path. **2026-12-04:** fifteen days at the gate; no commit touched it this window, so the withdrawn-join-phase cite and the `touched_at` mark in its shipped `@outbox` description (now on no relation, `fb8172b`) both stand. | **Fix the three cites as part of the In Review -> Done review** (the reviewer should check Phase 4's description against `ConnectionRuntimeClassGenerator` as it is, not as the plan names it), and have the Done entry say that **R1201** replaces the coordinate-default event name and **R1224** the `SERVICE` success timing, so the changelog does not present either as settled. Give R1224 a sentence naming R1113 as the delivery it amends. |
| **R1160** tests-read-shared-fact-stores | In Progress | **Carried, sharpened.** `ServiceEmissionCensusTest` absent; its `@capability` / `@exemplifies` header vocabulary is not in the tree while the body still uses it. Its plan still lists `GraphCountGrowthGateTest` as a store holding chosen graphs; R1131's `64090f7d8` replaced that test with a plan-reading gate on 2026-11-17. **Sharpened 2026-11-27:** R876 filed the node "No test stands a store up through `GraphitronStore`'s factories" (`cfbc5af`), with a `StoreFixtureScanner` guard and a per-class census (`GraphitronStoreTest`, `JooqCatalogBuildsTest`, `FederationKeyDerivationTest`, ...), and moved `CatalogRecaptureTest` onto the thread's shared store (`5f345ae`). That is the inline-store migration R1160's batches and `InlineCaptureGateTest` ceilings own, now planned from a second item while R1160 has had no commit for four windows. **2026-11-30:** a fifth window without a phase commit; its one commit (`8ba44cf78`) notes that `EmissionCensusTest` still reads the sakila example's schemas inline, now `multitenant.graphqls` too, because R876's `23107b1c8` widened that census. R876 keeps adding inline sites on R1160's ground while R1160 stands still, and R1131 is blocked on it by `depends-on`. **Sharpened 2026-12-01:** now R1131 is doing R1160's migration itself. Alf ruled that a test whose subject writes is lent a pool store rather than opening its own (`2b647c45` adds `FactGraphs.Reader.lend`; `f8868024` rewrites `testing.adoc`'s store-of-your-own list to what survives the ruling), and eight R1131 `test` commits moved the writing cases of `DiagnosticFactsTest`, `WarmStartRefreshTest`, `FactSchemaGateTest`, `TypeBackingPartitionTest`, `DocumentStateCaptureTest` and `PersistentStoreTest` onto lent stores or into stepped documents. R1160's body predates the ruling: it does not know the lend arm, and its batch list still counts those sites as its own. A sixth window with no R1160 commit. **Sharpened 2026-12-02:** its graphitron-model batch 1 lists `StageAnswerAgreementTest` and describes how it was converted; R876's `04ec85c` deleted the test outright (497 lines) with the rule views it compared stages against. A seventh window with no R1160 commit. **2026-12-04:** a ninth window without an implementation commit. | Refresh when next edited, and **say in R1160's body which item owns the `GraphitronStore`-factory sites** (or record R876's node as taking that slice), so the two ceilings and guards do not race. **Now also**: write Alf's lent-store ruling into R1160's plan, strike the sites R1131 has moved, and decide whether R1131's `depends-on: [tests-read-shared-fact-stores]` still holds when R1131 is the one doing the work, or whether the remaining batches should move under R1131's step list and R1160 be narrowed or discarded. |
| **R1184** database-policy-gatherer | Ready | **Carried, minor.** Promoted on 2026-11-18; every other unresolved name is a proposal, a PostgreSQL catalog name or an environment variable. One line (setting names checked "against the `SessionState` mount") names the runtime class R1119's slice 8c.2 deleted; session settings are now written by the consumer's `ConnectionSources.mounting`. **Sharpened 2026-12-03:** its family plan (lines 142 and 253) gives each child "a `touched_at` mark" and upserts rows "with the round's `touched_at`"; R876's staging pass retired that form for the store's families (stage, prune per source, merge only what differs; `modeling-discipline.adoc` § sweep). Restate the refresh before implementation. **Sharpened 2026-12-04:** `fb8172b` removed `touched_at` from the last relation that carried it, so the mark its plan gives each child is now a column the store has nowhere. | Repoint the sentence at `<sessionState>`'s handle type and `ConnectionSources.mounting` at pickup. |
| **R534** record-key-decode-null-write-erasure | **In Review** | **Resolved as a flag; now waiting on a reviewer, eight days on 2026-12-01 with no commit.** The prior audit found it finished in substance and stalled in state. This window it took the release run (`47ab77d`, sis green on `10.0.0-RC58`, the first release containing `ad8d21c`), which answers the snapshot-or-release question; narrowed `CustomerRecordService`'s javadoc so it names no deleted helper (`a8086fe`); and moved to In Review (`e140bfa`). Its body now names `JooqRecordInstantiationEmitter` and `ServiceVerdictCoverageGateTest` only as history ("was deleted"). **Note 2026-12-03:** both sis runs record the class's other three cases failing on "A nested transaction in this field failed", a report R1233 (`90a4483d3`) deleted when nested transactions took savepoints. Not a flag on this item's delivery, but the Done reviewer should expect those three to behave differently on a release containing R1233, and the body's description of them is now history. **2026-12-04:** eleven days at the gate, no commit this window. | **In Review -> Done review by a different session**; confirm the mutation check its Tests section asks for (swapping `BuildEmitter.recordHelper`'s two loops turns both cases red) is recorded in a commit. |
| **R1167** error-dispatch-matches-graphitron-9 | Ready | **New, minor; it was clean.** Names `TypeFetcherGenerator.outcomeAsyncWrapTail` twice, as one of two places a batched producer's `.exceptionally` arm receives the wrapper and as one of three callers of `ErrorDispatchFragments.outcomeArm`. The method went with `TypeFetcherGenerator`'s service fetchers (`93f8329`). `FrameEmitter`, `ChannelCatchArmEmitter`, `RoutineWriteEmitter` and `ErrorDispatchFragments` all resolve, so the plan's seats are intact and one fewer. | Drop the two mentions at pickup and re-list `outcomeArm`'s callers; no re-spec. |
| **R1206** declared-dependency-class-nameable | Ready | **New, light: promoted at 08:13, its premise moved at 11:11.** The plan says the code gatherer reads members only of `PROJECT`, `REACTOR` and `SIBLING` entries (`CodeCapture.REACTOR_ORIGINS`), and its new step reads a declared class that no such entry declares. R454's `0bc0c08` then made a second population read with members: the generated jOOQ catalog's classes, found through `sql_schema`, "in whatever entry carries them, a declared jar as much as a reactor module", in `CodeCapture.memberClasses`, and kept out of every directive arm. So a declared jar is already partly read, by another corpus's decision, under the same `f68eef2` ruling this item's own ruling is. Its Cost section's "`code_method` holds 4081 rows, all `REACTOR`" is the pre-`0bc0c08` figure (16,821 after, per R454's body). | **Refresh at pickup, no reopen**: name `memberClasses`' catalog arm as the precedent and the seat the referenced-classes step joins (the three populations should be one union, not two steps), say whether a schema may name a catalog class at all given the arms exclude them, and re-take the opptak figures after `0bc0c08`. |
| **R454** routine-write-result-shapes | In Progress | **Note, not a flag.** Its slice 1 is blocked on R876's new node (`24332cc`), and R876's other new node, a record class belongs to one table (`d402463`), moves the base-table preference R454's plan spells as `sql_table.record_class_fqn` "of a `TABLE`" (and its `SETOF t` guard) onto one stored fact. | The author should repoint those two passages at the node when slice 1 resumes. |
| ~~R1224~~ outbox-per-service-transaction | Done | **Resolved 2026-12-03: Done** (`932ee0641`, Done gate `5eb03549a` from a different session). Its missing `Breaking:` line is in §D. | None; kept one window. |

**C.6 Reference drift from the 2026-11-27 to 2026-11-30 window (carried; none of the four touched), one note from 2026-12-02, three from 2026-12-03 (R609, R923, R1099) and one from 2026-12-04 (R895).** Substance intact in each; one or two lines to fix.

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R669** renderer-test-code-string-sweep | Backlog | Besides the C.4 baseline test, it cites `ScatterLookupByIdxTest` as the reflective-invocation model to follow, deleted with the walk's root lookup chain (`61cd825db`), and quotes `filmByIdInputRows` / `filmByIdInput` assertions as its examples, deleted from `RootLauncherRendererTest` in the same commit. The test still has 33 `contains` calls, and `RootLauncherRenderer` lost 88 lines this window as R876 moves root families to `RootReadEmitter`. | **Re-count against the test as it is, and hold until R876's root flip finishes**: if `RootLauncherRenderer` is deleted, the test goes with it and the item can be discarded into that deletion. |
| **R550** quarkus-arc-removal-flake | Backlog | Says the goal runs in the `build` job "that `docs-build` and `docs-deploy` depend on"; R1131's `d3ee0c5d6` retired `docs-build` (the `build` job renders the site itself). | Drop `docs-build` from the sentence; the flake's blast radius on `docs-deploy` is unchanged. |
| **R944** read-cost-budget-floor-is-a-machine-fact | Backlog | Same cite: "`docs-build` and `docs-deploy`, which are gated on the `build` job, have been *skipped*". | Same fix. |
| **R1121** execution-tests-assert-only-what-they-control | Backlog | Says the missing tiebreaker on a plain list root "is filed as `every-generated-ordering-is-total`"; that item shipped and left the board (changelog: every single-table ordering is completed with the row key), and this window's `19bc24df4` moved the completion to the order's grain. Missed by earlier audits. | Replace the filed-as reference with the changelog line; the item's own subject (tests asserting only what they control) is unaffected. |
| **R1226** frame-emitter-routed-connection-unit-tier | Backlog | **New, a note.** Wants `FrameEmitterTest` to compile and call a root "frame" rendered with `Connection.Routed`. Filed at 11:31; at 21:11 Alf ruled "frame" is not graphitron vocabulary and the generated fetcher is the interface to graphql-java (`d96d1ff`), and R1228's plan renames the frame classes for the fetcher, letting them take the walk's `FetcherEmitter` name (`f14011c`, `38d01f7`). `FrameEmitter` and `FrameEmitterTest` still resolve today. | Retitle off "frame" and name R1228's rename node, so the test lands under whatever name the emitter has by then; the unit-tier goal itself is unaffected. |
| **R609** capture-load-residuals | Backlog | **New, 2026-12-03.** Its first residual ("a declined decode leaves no semantic-stratum record") is about `GraphitronFactCapture`'s decode arms and `graphitron_undecoded_argument_entry`, both gone: the registry decode was deleted whole (`f3a62169d`). 5 of its 12 backticked names are `grep`=0 (`GraphitronFactCapture`, `captureFacts`, `graphitron_undecoded_argument_entry`, `graphql_duplicate_declaration`, `jvm_class`). Last edited 2026-08-10. | **Drop the first residual and re-derive the other three** against the staged store; discard if none survives. |
| **R923** grain-declares-its-corpora | Spec | **New, 2026-12-03.** One plan step reads "`GraphitronFactCapture`'s expansion path" to decide which corpora the expansion grains declare; the class is deleted (`f3a62169d`), and `MetaGrainCorpusTest` (proposed) aside, its other names resolve. Last edited 2026-09-05. | **Update the reference** to the macro-expansion stage that now owns the expansion grains; the rest of the plan stands. |
| **R1099** input-navigation-through-output-fields | Spec | **Note, 2026-12-03** (already in §B.2 for its `intent_` cites): its new relation is "marked and swept by `touched_at`", the form R876's staging pass retired. **2026-12-04:** `touched_at` is now on no relation (`fb8172b`). | Fold into the §B.2 re-spec: state the relation as staged and pruned by its owning stage. |
| **R895** author-surfaces-filter-minted-types | Backlog | **New, 2026-12-04; stale since 2026-10-09 and missed by every prior audit.** Its premise sentence says the minted Connection types "now live in `graphitron_minted_type` and `graphitron_minted_field`, separate from the transcription ... and a union view resolves the two". Both relations went with `102af02` ("the macros are one mint"), and the last comment naming one with `4a8a433`. The point it rests on still holds in a different shape: the provenance is a row, now the `origin` column (`AUTHORED`, `MINTED`, `FEDERATION`) on the graphitron element anchors that macro expansion owns. The four LSP classes it names (`ArgNameCompletions`, `SdlTypeUsages`, `SdlDescriptions`, `DiagnosticFacts`) all resolve. Last edited 2026-08-31. | Repoint the premise sentence at the `origin` column; the four per-surface decisions it owes are unaffected. |

**R1167** (`error-dispatch-matches-graphitron-9`, Ready) is no longer wholly clean: see the row above. The
`graphitron_ast_error_database_handler_entry` relation its sentence names is still present, and its scope
(dispatch order) was not touched by the 2026-11-23 window's `@error` change (`9dfb522`, the store refusing an `@error`
field's `@nodeId` accessor that does not return the node's key), which judges how a field is read, not which
handler claims a throw.

R467 (`upgrade-graphql-java-26`), R1119 and R1131 are clean (R1131's 8 commits in the 2026-12-04 window
updated only its own body; R1119 had no commit for a sixth window;
its `graphitron_element_authored` cite, a view `05da36add` staged away, is in a design note recording
what stood). **A note on R1119, 2026-12-04:** three passages cite `ClassificationDomainCapture`, which
`4a8a433` deleted; two are slice history, but one ("`FactCapture.derive`, through
`ClassificationDomainCapture`, reads the ...") describes a live read path in slice 8e's account. Repoint it
at `graphitron_type_schema_reach` when slice 8e.3 is next edited. **The 2026-12-04 window's newly promoted items are clean:** **R1107** (Ready), **R1232** (Ready) and **R1235** (Spec); **R1230** (In Review) is clean. **The 2026-12-03 window's new items were clean:** **R1230** and **R1231** (Done since), the
two halves of GitHub issue 592; **R1232** (then Spec, its wait on R1228 stated in its own plan; its line
naming "the separately filed R1234" as discarded has no changelog line to point at, §D); and **R1235**
(Backlog). R1228 (In Progress) is under its own review history and is not audited as a staleness
subject. R1137,
clean until now, moved to §B.3 on Alf's second-defect ruling. The 2026-12-02 window's new items are
clean: **R1223** (Backlog, `tenant-slot-names-its-node-id-row`: `graphitron_occurrence_tenant_slot_node_id_key`
and `graphitron_occurrence_binding_tenant` resolve, and its open question is stated for Spec), **R1225**
(Backlog, `accept-onto-node-id-key-refused`: `EntityKeyQuery.keySources` and the message it quotes
resolve), **R1227** (Backlog, `titletitlecase-test-races-concurrent-film-writes`: the test case it names
resolves); R1226 has a note in §C.6. The prior window's
**R1219**, **R1221** and **R1222** are still clean, as is **R1217** (Ready). R1207 and R1208 (`vouched-fields-guarded-by-requires`, `vouched-for-row-built-in-shape-order`)
are still clean. The earlier windows' **R1203** (`regenerate-after-edit-participant-merge-duplicate`) is
still clean, as are the carried Backlog items R1186,
R1192 (its "one lease per distinct connection key, released when the operation ends" is exactly what
R1119's `e3a3ecf68` shipped, so the premise is confirmed by code) and R1193 (`OutboxFailureSettleTest`
and `timedOutTenants` resolve), R1196 (`GlobalRead`, `DefaultSource`, `dslDefault` and
`GraphitronConnectionInstrumentationGenerator` all still resolve; the `@globalData` removal,
`a45a9f590`, deleted the marker ladder that fed the split but kept the split itself, so the fold it asks
for is still owed and now has one fewer reader), R1198 (no tree names), **R1200** (clean; see R1125 in
§C.1 for the item its open question belongs to), and **R1201** (`outbox-events-are-schema-types`: its
`depends-on` edge to R1113 is live, and its unresolved names are Apollo grammar terms and proposals).
R1099, R1201 and the routine items that write `$source.<column>` in an `argMapping` are untouched by the
retirement of the `$source` *field* sigil (`f67e17b`), which was `@field(name: "$source")` on a payload's
data field. R505 (`tenant-index-parent-row-routing`) is current. R1181
(`infinity-in-a-date-or-timestamp-order-column`) names `ColumnValues.writtenByDatabase` and
`ConnectionHelper.cursorTexts`, both present. R1119 cites `TenantId`, `SessionState`, `mountCauseFinder`,
`rejectedIdentity`, `@defaultTenant`, the rest of its slice 8c removals and the field-level voucher marker
(`issuing_field`, `VOUCHER_FIELD_REPEATED`, `VOUCHER_ISSUE_ABSORBS_NOTHING`) only in its rulings, slice
table and retired-vocabulary list; R1131 and R876 cite `GraphCountGrowthGateTest` only in progress notes
recording its replacement; that is history, not drift.

## D. Structural

- **R901 `trailing-segments-is-a-boolean` is `status: Done` in `roadmap/*.md`** with a `depends-on:
  [derived-read-cost-is-a-shape-problem]` edge, last updated 2026-09-03, and has **no changelog entry**.
  The workflow deletes the file on Done and records it in `changelog.md`. Its body says "Resolved by R876: it
  was a count of nothing, and it is a name now". Recommended action: finish the transition (changelog
  entry, delete the file) or, if it is intentionally parked behind R876, say so in its body and move it
  back to a non-Done status.
- **Carried, still the one to fix first: `next-id` names an id that is already on the board.** The counter reads
  `R1235`, and `roadmap/fact-model-page-explains-the-store.md` is `id: R1235`. `600d5e0` (`chore(roadmap):
  R1235 files ...`) added the file and regenerated the README but did not touch `changelog.md`, so the
  item was hand-allocated rather than filed through `roadmap-tool create`. The next `create` will hand out
  **R1235 a second time**, and no build step caught it (trunk is green at `d2a35d7`). **Still unfixed at
  `1cd4fe0`**, and riskier: R1235 is now a Spec item with four commits that cite it by id, and 69 commits
  passed without anyone running `create`, which is luck, not a guard. Recommended action:
  **bump `next-id` to `R1236`** in the next roadmap commit, before anyone files an item; consider a
  validator check that every board id is below `next-id` (R488's concept-page bound already reads the
  counter, so the parse exists).
- **Carried: R1234 left the board with no changelog line.** `6a6ba8f` (R1232's Ready -> Spec) filed R1234
  (`nesting-field-presence`, "Settle when a nullable nesting field is null") and advanced `next-id` to
  R1235; `b96dbc7` deleted it the same evening, the absence rule settled by Alf (`45d1c20`) and taken by
  R1228, with no "Discarded" line. R1232's body says "the separately filed R1234 is discarded", which is
  the only record. Compare R1183 this window, absorbed by R1233 with a proper line. Recommended action:
  **add a Discarded line for R1234** naming `45d1c20` and R1228. Still missing at `1cd4fe0`; R1232 was
  promoted this window with the sentence unchanged.
- **Carried: R1224's breaking change has no `Breaking:` line** (still missing at `1cd4fe0`). `932ee06` (`feat(R1224)!`) carries a
  `BREAKING-CHANGE:` footer (`$result` on a `SERVICE` field's `@outbox` refused as
  `ARGMAPPING_SOURCE_MISFIT`; a write outside a transaction gets no message), and its Done entry was
  written, but no top-of-changelog `Breaking:` line was, unlike R1233's `90a4483` in the same window.
  Recommended action: add the line with its consumer check.
- **New, a note: R1228 is shipping refusals and a changed reading with no changelog line.** Four
  `feat(R1228)` commits this window change what an author or consumer sees, none with `!`, a
  `BREAKING-CHANGE:` footer or a changelog line: `ac81ab0` refuses an order the model cannot state
  (`ORDER_INPUT_SHAPE` for a nullable sort field, `ORDER_SORT_FIELD_DEFAULT`, `ORDER_DEFAULTS_DISAGREE`);
  `f2cc0a6` refuses a second `@orderBy` argument (`ORDER_ARGUMENT_REPEATED`); `a6afd86` widens
  `READ_SURFACE_ON_WRITE` to an `@orderBy` on a `@mutation` write; and `ade5101` changes the runtime
  order a request's `DESC` gives any choice with a key written `DESC` (it used to be ignored). Each
  newly refuses or changes a schema that built and ran before, which is the shape R876 and R1169 record
  as a `Breaking:` line with an FS-plattform count when it ships. R1228 may mean to record them at its
  Done entry, as R1119 does; its body does not say so. Recommended action: **R1228 states which
  practice it follows, and if lines are owed now, writes them with an FS-plattform count**, the `DESC`
  change above all, since it moves rows a consumer already reads without a build error to warn them.
- **Ids.** Above the collision, the board is consistent: every id from R1223 to R1235 except R1229,
  R1231, R1233 and R1234 has a file; R1229, R1231 and R1233 left as Done with changelog lines (R1169
  too, this window), R1183 as Discarded with one. The earlier recorded gaps (R1215, R1216, R1218, R1214, R1209, R1178, R1202, R1194, R1195, R1197,
  R1182) are unchanged and harmless.
- **Carried: two items left the board with no changelog line, still unwritten.** The workflow records
  every Done and every discard in `changelog.md`, and the changelog is the only place a removed item's
  outcome survives. The 2026-12-04 window wrote five lines (two Done, two `Breaking:`, one R1169 inference note);
  the 2026-12-03 window five and R1224's detailed entry; the 2026-12-02 window six; none backfilled
  these two:
  - **R1189** (`condition-directive-reading-consolidation`): `1b7287117` (`chore(R1189): Backlog -> Done`)
    deleted the file and regenerated the README, and nothing else. The delivery is `30600d073` (`feat!`: a
    `@condition` naming no class or no method fails the build at the directive). Compare R1190 and
    R1187, which also skipped the gates at the user's direction and do carry their lines.
  - **R1185** (`connection-hook-takes-the-key`): `a1d9bb43a` (`chore(R1119): the plan absorbs R1185 ...`)
    deleted the file and recorded the absorption in R1119's body, but wrote no "Discarded" line, unlike
    R1050, R1194 and R1195, each absorbed with one.

  Recommended action: **add the two missing changelog lines** in the next roadmap commit (a Done line for
  R1189 naming `30600d073` and noting the waived gates; a Discarded line for R1185 naming R1119).
- **Carried, a note: one of R876's breaking changes has no changelog line.** R876 records each breaking change
  as a `Breaking:` line when it ships (`bb949ea`, `f34cef0` and this window `b55da26` did), but `5fc05bd` (`feat!`: a
  root single read is `null` only where it finds no row, so a matched row of nulls now answers an
  object with null fields) carries a `BREAKING-CHANGE:` footer and no line. Recommended action: add the
  line with its migration in the next R876 roadmap commit. (R1119's `0c5ed78`, which deletes the
  generated `VouchedValueLimitExceededException`, follows R1119's own practice of recording breaking
  changes at its Done entry; that is consistent, not a gap.) Still missing at `1cd4fe0`. **A second is also missing (since the 2026-11-30 audit):** `19bc24df4`
  (`feat!`, 2026-11-28: an order's tiebreak is decided once per order and table; a node key no longer
  completes an order) carries a `BREAKING-CHANGE:` footer and no `Breaking:` line, though the footer
  says no FS order changes, so the line is short. The window's other two `feat!`s, `4279daaaf`
  (`ORDER_INPUT_LIST`) and `e938efdfd` (`SORT_KEY_METHOD`), have theirs with FS-plattform migrations, as
  does the 2026-11-27 audit window's `b55da26`.
- **Carried, closed as a note: seven `wip(R876)` subjects reached trunk on 2026-11-18** (`37749f040` and
  six siblings). Trunk is fast-forward only, so they stay; each is a `feat` by content, which whoever
  writes R876's changelog entry should know. **No `wip`, `draft` or `spike` subject reached trunk in
  the 2026-12-04 window**: all 69 subjects are Conventional Commits with a type, and all but one unscoped
  `docs` ruling carry a scope. The window has no `!` and no `BREAKING-CHANGE:` footer (but see R1228's
  four `feat`s above). The 2026-12-03 window's two `!`s were R1233's `90a4483` (with its `Breaking:`
  line) and R1224's `932ee06` (without one, above).
- **Carried, a note: one breaking change shipped with its consumer check open.** The changelog line for
  `RESULT_SHAPES_CONFLICT` (`753df28`) says "FS-plattform impact is pending the six FS captures in the
  build slot". Its sibling `CLASS_SUPERTYPE_NOT_READ` names its impact (15 sites in one module).
  Still "pending" at `1cd4fe0`. Recommended action: whoever runs the captures amends the line with the
  count, so the changelog does not carry "pending" into a release note. **A second refusal with its FS
  count pending landed in the 2026-11-30 audit's window, still without a line:** `1f167fb8a` (a `@condition` parameter or built member the value
  does not fit is refused) says "FS count pending the capture on !7098's tip", and as a plain `feat` it
  has no changelog line yet; whoever writes it should carry the count.
- Sixteen items carry a non-empty `depends-on:` (unchanged this window; R1232 depends on R1228; R1228 itself declares no edge to R876 in its front-matter although its review round 2 settled that "the dependency runs from this item to R876 only", a one-line fix when it is next edited), all resolving to existing files (R1201 has an edge to
  R1113, an item In Review; the edge stays valid until R1113's file is deleted on Done,
  when it should be dropped in the same commit).
  Six of them depend on R876 (`derived-read-cost-is-a-shape-problem`), which means **R876 is a
  single point of staleness**: any design change there cascades across R898, R851, R1099, R697, R1096,
  R901 and the §B.2 set. R857 depends on R872 (`warm-capture-empties-unpartitioned-catalog-relations`),
  which exists but is now a likely discard (§B.3); the edge goes with that decision. R1192 depends on R1119, R1168 and R1171 on R1167, R98 on R92 and R170 on R98, R298 on R480
  (`oneof-augment-defeated-by-descriptions`), and R1131 on R1160 (an edge R1131's own lent-store migration now strains, §C.5). One edge is **missing**: R1200's
  open question is R1125's subject (§C.1).
- Four legacy items still lack a `bucket:` key: R242, R109, R252, R180 (unchanged from the prior audit,
  harmless; fold in when next edited).
- Numbering gaps are harmless; numbers are never reused.

## Cross-cutting observations

1. **R876 is still the root cause of most of the board's staleness and is still In Progress.** It has
   dissolved the `intent_` family, the register, `CompletionData`, `@sourceRow`, the shadow tests, the
   monolithic entry-defect rule, `graphitron_node_type`, `SlotParse` and the argMapping call relations.
   Items filed Sep to Nov (R899 to R979 especially) were written against the `intent_`/register model
   that R876 then retired inside weeks; roughly forty items name relations that do not exist. Six items
   depend on it, and the staleness is concentrated, not diffuse. **It stales in three ways**: by removal
   (`@globalData`, the `$source` field sigil, the walk's `@service` path, and this window the walk's condition glue), by absorption into its own plan (R606 and
   R722, closed as it went; R234 and R1168's client exception still are not), and by plain delivery
   (R660, and now very likely R1139). **The 2026-11-20 window added a fourth, condemnation,
   and the 2026-11-23 window carried the sentence out.** The service flip (`6af820d`) had deleted almost nothing,
   so no cited name went dark while the walk's service classes became code a named node deletes. Three
   commits then deleted them (`4df4e92`, `93f8329`, `a5b3134`: over 7,000 main lines), and thirty-two
   item bodies cite a name that went. The lesson for the next flip is in the order of events: the
   prior audit could name four condemned items from the flip's commit message, and the deletion found
   another fifteen that only a name sweep could. **The condition flip came this window** (`f34cef0`),
   and the prior audit's forecast for it was half right. It named ten items standing on
   `ConditionResolver`, `ServiceCatalog`, `ArgmappingProjectionDefects` and `InputBeanResolver`; the
   flip was one of emission, all four classes survive, and of the ten only R1202 and R334 were hit, by
   way of `ConditionGlueRenderer`, which the forecast did not name. The name sweep found R862 and R1022
   besides. What went right is the other half: R876's sessions discarded the two items the flip emptied
   (R561, R903) **in the flip's own commit, with changelog lines**, and R677 the same way with
   `bb949ea`. That is the practice observation 8 has asked for since the 2026-11-18 window. The next
   boundary is the walk's condition *classification* (`ConditionResolver`, `FieldBuilder`'s condition
   arms, `ServiceCatalog`'s reflection), and the items standing on it are still R72, R654, R971, R1022,
   R1205 and R218 to R220. **The 2026-11-24 window staled by a fifth way, direction:** R454's slice 0
   unblocked R876's node folding `@externalField` into `@routine`, which a Ready item (R555) plans to fold
   into `@service`. No name went dark; two plans now disagree, and only a ruling settles it. **The
   2026-11-25 window staled by a sixth way, duplication:** R876's node list filed "The editor completes
   `argMapping` at a `@routine`" with R626's design and without its id, and already carried R935's
   lowering as "An inline list is emitted from the store in its stated or chosen order". When R876 files
   a node, a grep of Backlog for its subject (here `argMapping` and `@routine`, `@orderBy` and inline)
   is the cheap check; the node should name the item, and the item be discarded into it. **The
   2026-11-26 window staled by a seventh way, a race:** R1211 was filed into Spec from the sis RC58 port
   at 13:26 and R876's `2602e4e` fixed its subject at 16:54 the same day, in a commit that names neither
   the item nor the sis reproduction. Neither side read the other: the item names the R876 node it
   expected to coordinate with ("whichever lands second rebases"), and the fix landed without a grep of
   Spec for `decodeColumns` or tenant slot. The same port's other item, R1210, was not touched. When a
   consumer port files several items at once, an R876 session about to commit in the same seat should
   grep the new Spec items for its subject and close any it delivers in the same commit. **The
   2026-11-27 to 2026-11-30 window staled by duplication again and by a new way, method:** R876 filed
   "A store's fixed cost is its parsed views" without naming R938, whose title is that claim, and its
   rulings changed *how* a rule is written (a stage's file, not a schema view), which reaches every
   filed item that plans a new `_rule` view without any name going dark. R1212, filed hours before
   `19bc24df4` settled the fallback order for the store-emitted reads, is the race of 2026-11-26 that
   did not happen: the fix covers root and single-table reads, the item's walk-emitted multi-table child
   list is neither, so the item stays open and clean. **The 2026-12-01 window staled nothing new.** R876 worked on capture
   integrity (parse first, an unfinished or failed capture answered, a reused instant refused) and its
   own node list, deleted only `_rule` views whose rules live on as files of the same name, and the one
   bug it filed and fixed (R1215) it folded the same day with a changelog line. It is the first window in
   which R876 neither delivered nor emptied a filed item. **The 2026-12-02 window staled by finishing a
   method change and by a split.** Deleting the last rule views (`04ec85c`) took the subject from R942
   and R941 and most of R938's, with every rule name a filed item cites surviving as a file; and moving
   R876's emitter half into R1228 re-routed two of this audit's discard targets (R935, R562) without any
   name going dark. Its other staleness came from a ruling (R1137) and from two items filed on one
   subject from different ends (R1224 amending R1113's delivery without naming it).

2. **R1119 is now the second source of staleness, and it is the runtime's.** Its slice 8c retired the
   plugin `<mount>`/`<unmount>`, `SessionMountException`, `GraphitronSessionHook`, the default tenant and
   `@defaultTenant`, and its slice 8d replaced the entity decode path. R1119 itself handled this well: it
   declares retired vocabulary, it updated R505 in the same window, and it folded R1194, R1195 and R1197
   back with changelog lines. But five items written against the mount-era runtime were not swept (R1108,
   R468, R1159 in §B.3; R1113 and R1184 in §C.5), and one Spec item lost its emit seat (R1146). **R1119's
   retirement sweep at its Done gate should grep for `mount`, `SessionMountException`, `DataSource`,
   `Graphitron.runtime(` and `default tenant` across active bodies**, which would catch all five and
   R1129, a sixth this audit found by its `runtime(dataSource, ...)` example.

3. **R934 (`roadmap-bodies-cite-unchecked-store-names`) is the board diagnosing itself.** The cheapest fix
   to this audit's biggest cluster is mechanical: a gate (or a `check-` step in the roadmap-tool) that fails
   when an item body backticks an `intent_`/`graphitron_`/`meta_` relation name that
   `graphitron-model.sql` does not define. Run as part of the build it would have prevented most of §B.2
   from drifting silently. Recommend promoting R934 to Spec. Its limit is still visible: R730, R1108 and R1159
   are stale on build mechanisms and runtime classes, and R660, R1139, R509 and now R695 and R655 are stale on
   *behaviour* (a delivered goal, a ruling), with every name they cite still resolving. A name gate
   catches none of those; only a read of what landed against what is filed does.

4. **A discard-and-absorb pattern keeps leaving stale `depends-on`/trigger text behind.** R846 still
   schedules itself for deletion when R682 reaches Done; R682 was discarded into R876, and eight active
   bodies still name R682. A sweep for `R682`, `R333`, `R222`, `R462`, `R972`, `R1174`, `R1050`, `R1185`
   and now `R722` in active item bodies would find them (today `R722` is named by no active body, and
   R1194, R1195 and R1197 only by their absorbing items, which is correct).

5. **The overdue mechanical closes keep surviving.** R193 and R213 (subsumed by R649; R585 and R589) have
   now survived twelve audits, and R193's residue check is no longer needed (§B.1); R209 (§A) is the third. Together with R1189 and R1185's missing changelog
   lines this is perhaps ten minutes of bookkeeping that would remove five recurring lines from this report.

6. **The Ready set is where stale prose bites soonest, and a new Ready item went stale on arrival again.**
   Of the eleven Ready items, **R427, R555, R684, R730, R838, R1167, R1168, R1184 and R1206 carry stale
   cites**, and R427 also carries an undecided question; only R467 and R1137 are clean. Three should go
   back to Spec rather than be refreshed in place: **R555** (its classifier fold is written into
   `ServiceDirectiveResolver`, and R876 now plans the opposite fold), **R1168** (two plan sections
   delivered, a third an R876 node, a fourth half done by deletion) and **R730** (the gate it extends
   moved into javac). **R1206** repeats last window's R1202 pattern at a smaller scale: promoted at 08:13
   on a "today" that R454's slice 0 changed at 11:11, by a sibling session working the same gatherer. The
   lesson stands and widens: a Spec -> Ready review should ask the In Progress items that touch the same
   seat (here `CodeCapture`) what they are about to land. **The gates moved well again:** R1199 went
   Spec -> Done inside a day with its splits filed (R1207, R1208), R454 reached In Progress, and R1202
   reached In Review on a plan edit that made Filip's call explicit in the body rather than silently
   working around a stale plan. **The 2026-11-25 window touched no Ready item, and the 2026-11-26 window
   only carried R1209 through Ready to Done inside a day**, a small item with a ruling (Filip's
   `630a668`) written in before review, which is the gates working as intended. The In Review queue is
   three again: R1113 (eight days at 2026-11-27, three dead cites, still no review commit), R534 (four
   days) and R1169 (no commit in the 2026-11-26 window), whose path through the gates (round-1 Spec revisions, a Done-gate round that sent it back to
   Ready, a third round answered by a test commit) is the gates doing their job on a large item.
   **2026-11-30:** the Ready set is twelve; its one newcomer, R1217, went from filing to Ready in
   sixteen minutes with a review round and a revision in between, the review and the promotion from a
   session other than the author's, which is fast and within the rule. R1214 shows the waiver path
   working: Alf waived the Spec review for a critical regression, the changelog says so, and the
   Done gate still sent it back once. None of the three Ready items this audit sends back to Spec moved,
   and the In Review queue is unchanged at three, R1113 now eleven days old. **2026-12-01:** the gates
   moved fast and by the rule again. R1213 went Spec (round 2) -> Ready -> In Progress -> In Review in
   one day, each gate from a session other than the previous step's author, and landed in the rule-file
   form its last audit note asked for; R1220 went from filing to Ready in eight minutes over one review
   round. But the In Review queue grew to four and none of the older three moved: R1113 (twelve days),
   R534 (eight) and R1169 (five, its second attempt). The Done gate is now the board's slowest step. **2026-12-02:** the gates cleared four items in a
   day (R1210, R1211, R1213, R1220), each approved by a session other than the implementer's, and
   R1213's first Done attempt was sent back and fixed by a test commit, the gate doing its job. R1212 and
   R1224 each crossed Spec -> Ready through three sessions. But the four new Done entries were all filed
   in the last five days; the three oldest In Review items (R1113 thirteen days, R534 nine, R1169 six)
   again did not move, and R1212 joined them. The Done gate is picking the newest work first. **2026-12-04:** the gate cleared R1169 (eight days at it) and R1231 (one day); R1113
   (fifteen days) and R534 (eleven) again did not move, and R1230 joined them. Two Ready promotions
   (R1107, R1232) each went through a second session the same day they were revised, and both arrived
   in the store's current form (staged relations, rule files), so the Ready set's stale prose is the
   older ten, untouched for another window.

7. **A reachable baseline makes the audit cheap, and the two sweeps take turns.** Each run diffs
   against the prior audit's commit; this run had to deepen a shallow clone to reach it (below). In the 2026-11-20 window the removed-names test found one nit and the `feat`/`fix` subject
   sweep found the rest; the 2026-11-23 window it was the reverse. The removed-names test found all fourteen new flags and both moves into §A, because the
   window's main event was a deletion, while the subject sweep found only sharpenings (R762 through
   the supertype capture, R1099 through the `$context` pair, R592 and R881 through the second drained
   lint, R92 through the stored `validates`). Two cautions from doing it. The removed set was 1,694
   names and most are test methods and prose words, so the hits need reading, not counting. And a
   cited class can vanish while a same-named mention survives elsewhere: `JooqRecordServiceParamPipelineTest`
   still `grep`s in two test javadocs although the class R707 is about was deleted. Runs should keep
   doing both sweeps, occasionally read Ready bodies end to end, and when a new defect code lands,
   grep Backlog for the item that asked for it as a lint. **This window the two sweeps split the yield**:
   the removed-names test found R1202, R862 and R1022 (all through `ConditionGlueRenderer` and its
   registries), the subject sweep found R85 (a `contextArguments` condition now stored), R1188 and R1191
   (number bounds and the `fromWire` convention) and R1205's stale premise, none of which cite a
   removed name. **The 2026-11-24 window was all subject sweep**: 32 removed names, none cited outside a
   retired-vocabulary section, while the `feat`/`fix` and docs subjects found R776 (a `fix(dev)` with no
   item), R1206 and R762 (a `feat` reading more classes), R555 (a refactor unblocking a node) and R1188 (a
   ruling on a sibling's cap). Two of those five came from commits with no item or another item's scope,
   which a name gate would never see. **The 2026-11-25 window was subject sweep again** (14 removed
   names, none cited), and two of its four new flags came from reading R876's *open nodes* rather than
   its commits (R626, R935), and one from a store relation landing ahead of the item that proposed it
   (R1114). One procedural caution: this session's clone was shallow, cut at `29c56d5`, so the prior
   audit's baseline `c514f01` and every hash it cites looked unresolvable until the run deepened the
   clone (`git fetch --deepen`). A run that finds a cited hash missing should check
   `git rev-parse --is-shallow-repository` before concluding history was rewritten. **The 2026-11-26
   window was subject sweep a fourth time** (34 removed names, none cited by an active item): the `fix`
   subjects found R1211 (`2602e4e`) and R1205 (`f50625c`), the `feat!` and the deleted
   `NodeIdDecodedType` found R1205 again and R411, and R876's new nodes found R1160 and R411's site C.
   R411 had been stale since the 2026-11-23 deletion of the walk's service path and no name sweep could
   find it, since every class it names still exists; only its subject did. **The 2026-11-30 window
   was subject sweep a fifth time**, on the largest removed set yet (164 names, a whole relation family
   and the walk's root lookup chain among them): the name test found one new stale cite outside R876's
   own body (R669) and two half-edited ones (R857, R872), while the subject sweep found R938 and R801
   (an R876 node and a test tool on their subjects), R181 (the order subject reaching an item last
   edited in July), R798 (R1214's lock), R550 and R944 (a retired CI job) and the rule-form note. Two of
   those, R181 and R1121, had been stale for weeks and were found only because this window's commits
   happened to touch their subject. **The 2026-12-01 window found no new flag by either sweep**: the 80
   removed names were `_rule` view constants whose rules survive as files (so a cited rule name is only
   stale if neither a view nor a rule file of that name exists: check both), test methods and two test
   classes; the subject sweep sharpened R938, R801 and R1160 and cleared R757 and R766 on a read. The
   clone was shallow again (50 commits); `git fetch --deepen=300` reached `f737c8f`. **The 2026-12-02
   window: the subject sweep found everything again.** The removed-names test (296 names, 71 after
   setting aside the generated constants of rule views whose rules survive as files) found one stale cite
   outside R876 and R1131 (R1160's batch list); the subject sweep found R1137 through a docs ruling, R1226
   through another, R557 through a `feat`, R1113 through a new item on its subject, and R938/R942/R941/R801
   through a `refactor` whose removed names no item cites. The clone was shallow at `bd0eda0`, which makes
   the prior baseline look unrelated to trunk; `git fetch --unshallow` reached it. **2026-12-04:** the removed-names
   sweep found eleven bodies citing a name that went, and, because the live-name set is now measured
   with binary files excluded (a first pass that read the store's binary resources produced over a
   thousand false "gone" names), one item stale since October that every prior pass missed (R895). The
   subject sweep found nothing new: the window's refusals (R1228) and `EXPLAIN` ruling touch no filed
   item.

8. **R876 delivers or overturns Backlog items without closing them.** R898 was the clear case four audits
   ago (`431e604`); R852, R902, R1033, R562, R1034 and R931 followed. The 2026-11-18 window added **R234**
   (embeddable input binding, now an R876 node) and the second half of **R1168** (the client exception,
   now an R876 node); the 2026-11-19 window added **R660** (delivered) and **R1139**, which the next window's
   `540f078` all but closed; the 2026-11-20 window added **R695** (the store refuses what it wanted linted); the 2026-11-23 window added six by deletion (R655, R536, R665, R274, R402, R707). The
   contrast is **R722** and **R606**, each discarded with a changelog line as R876 took its subject:
   that is the pattern that keeps the board honest, and it is the practice for absorptions by ruling
   but not yet for deliveries by commit. **This window it became the practice for deliveries too**:
   R677, R561 and R903 were discarded in the commits that delivered or deleted their subjects. The
   older backlog of delivered-but-open items did not move. **This window R1178 was discarded the
   day the ruling answered it, in its own commit with a changelog line**, which is the practice working
   for a question item too. The discard set this audit recommends (R209, R899, R761, R861,
   R758, R1033, R1034, R562, R898, R1109, R660, R193, R213 after a residue check, R931, R1139 and R695
   after a one-case check, R655, R536, R665, R274, R402 and R707, and now possibly R85 and R1191 after
   one compile or execution case each) is **twenty-two items, twenty-four with the conditional pair**,
   that each need one changelog line and a file deletion; with this window's two discards into R876
   nodes (R935, R626) it is **twenty-four, twenty-six with the pair**. The six new ones can share one roadmap commit that
   names `93f8329`, `a5b3134` and `4df4e92`, and that commit is best written by R876's own sessions,
   who know which fact document now pins each case. **The 2026-11-26 window adds R1211** (delivered by
   `2602e4e`), so the discard set stands at **twenty-five, twenty-seven with the pair**, and actioned
   none of it. **The 2026-11-30 window adds R938** (retargeted from R1131 to R876's parsed-views node)
   **and R942** (its rule views leaving the schema), with R181 and R801 as conditional discards: **twenty-seven,
   thirty-one with the conditionals**, none actioned. The cheapest moment for R938 is the commit that
   claims R876's parsed-views node. **2026-12-01:** unchanged at twenty-seven, thirty-one with the
   conditionals, none actioned; the window's three in-window withdrawals (R1215, R1216, R1218) show the
   practice working for new items while the older set waits. **2026-12-02:** R1211 left the set by being
   finished as a test-only item (the audit's second option), so it stands at **twenty-six, thirty with
   the conditionals**; R941 firms from a conditional discard to a plain one now that no rule is a view,
   and R935's target moved to R1228. None of the older set was actioned. **2026-12-04:** the pattern
   repeated in its mildest form: `4a8a433` emptied R963's last subject and **wrote a dated note into
   R963 saying so**, but left it on the board; `2749d1a` did the same for R697's dependency, which is the
   right edit for an item that stays. R924 and R872 firm to plain discards, and R963 joins the set; none
   of it was actioned.

9. **Gate-waived work is now recording itself properly.** The 2026-11-17 audit found R1189 and R1188 half
   recorded. R1187 (gate-waived, 2026-11-17) carries its changelog line and says the gates were
   waived, and the same-day filing-and-folding episodes (R1194, R1195, R1197) left changelog lines. The
   two older gaps (R1189's line, R1188's narrowed Goal) are still owed.

10. **Rulings are landing as docs and store facts the same day, and filed items are not being read against
    them.** The 2026-11-19 window's docs diff added fifteen dated Alf rulings (input order, fan-out,
    `@globalData`); the 2026-11-20 window added more dated 2026-11-19 (a field nothing reaches has no fetcher; a
    redundant `@splitQuery` is admitted with a warning; a record component no field fills is refused,
    not defaulted; a `@service` may hand back any `Iterable`; the node fetcher's argument is ruled by
    name; a store refusal keeps the fix its walk message suggested). R509, R1110 and R242 are still
    Backlog and Spec items whose open questions the earlier rulings answer in part, and R319, R557,
    R695 and R881's question 3 stand in the same relation to those. The 2026-11-30 audit's window had five, listed in that audit; R1146 and R1202 were each rewritten against theirs the day it was given, which is
    the practice working, and observation 12 names the one that filed items have yet to meet. A ruling's author is
    best placed to grep active bodies for its subject when writing the docs commit; this audit is the
    backstop. The 2026-11-24 window's docs commits and rulings reached three filed items they do not
    name: `f68eef2` (another corpus decides what a capture reads) is R762's thesis, Filip's
    `VouchedValueLimit` ruling is R1188's open configuration question, and `bd232ad` replaced the
    one-row-routine ruling the prior audit recorded, which only R454 (its author's own item) cites. The
    2026-11-25 window's rulings reached two filed items they do not name: the deep-union ban
    (`e12c5b4`) settles R938's cost question by trading view count for union depth on purpose, and the
    child-connection ruling (`7545b38`) gives R557 a third `@splitQuery` position with a stored verdict.
    Both rulings were also written into the items that asked for them (R1131, R1169, R1178) the same
    day. The 2026-11-30 window's rulings (Alf, 2026-11-27 to 2026-11-29: the list-typed `@orderBy` and
    `method:` refusals, an order's tiebreak per order and table, a condition parameter judged as a
    service's, and the rule-file shape of observation 13) reached R935 (edited the same day, the practice
    working), and R181, R938, R942, R1210 and R1213, which nobody edited. The 2026-12-01 window's
    rulings (Alf: an input's comparison and its own condition hold on one row, `0ef32153`, written into
    R1213 the same day; a reader never reads a graph mid-capture and a broken capture stores a failure
    state; a writing test is lent a pool store) reached one filed item they do not name, R1160 (§C.5). The 2026-12-02 window's seven rulings reached
    R1137 (a second defect for one mistake, `182fe42`) and R1226 ("frame" is not graphitron vocabulary,
    `d96d1ff`), neither named, and R1113 by way of R1224, whose own rulings (`cb2cbfe`, `c229d35`) were
    written into R1224 the same day, the practice working on the item that asked.

11. **The lint channel is draining into the store, and four items still plan around `LintRule`.**
    `e38c49c` moved the first walk lint to a stored warning and named two more to follow; `5e2ab52`
    made stored warnings suppressible from the lint configuration; `8d41905` logs them in the build.
    This window a second went, `validation-column-unchecked` to `VALIDATION_COLUMN_UNCHECKED`
    (`8fffe9c`), again as a breaking change with a footer, leaving 21 ids in `LintRule`.
    R695 (a new `LintRule` arm), R509 (a `BuildWarning.LintFinding` slug in the `LintRule` registry),
    R592 (a page for the `LintRule` set) and R881 (question 3) were all written when a warning could
    only be a lint. Each should say "warning-severity defect" where it says "lint rule" unless there
    is a reason it must be computed in Java. R555 renders its deprecation through
    `no-deprecated-directive-usage`, an `ENGINE` rule read off the AST, which is the kind that looks
    set to stay; confirm that when it is re-specified.

12. **The plain-join ruling now has its second half.** `db54d97` ruled that a fact that is a plain
    join and filter over stored relations is stated in the query that asks it, not stored; this window
    `9786bbf` (Alf, 2026-11-23) added that a join several rules and readers each build on is stored
    once, so its readers cannot drift apart, and `aa923ad` and `83034e2` are the first relations
    stored under it. The test for a proposed relation is therefore "how many readers build on it", not
    "is it a plain join". R319's reach anti-join and R588's pre-empting rule each have one reader and
    stay queries; R1125's graph-grain problem relation, which several defects would build on (R1200 is the
    latest consumer), is the kind the second half stores. R1146 shipped its served-by-id
    predicate before the refinement, so there is nothing to revisit there.

13. **A rule is now a file.** Dropped as the 2026-12-02 audit asked: the change finished at `04ec85c`, and
    a filed item that says "rule view" now means a rule file.

14. **R876 is now two items, and recommendations that route into it must say which.** Alf
    (2026-12-01) moved R876's emission destination, critical path and emitter branches verbatim into
    R1228 (`emitters-read-the-store`, Spec); R876 keeps the store facts the emitters wait on. Of this
    audit's recommendations, two named a node that moved (R935's inline-list lowering, R562's `@asFacet`
    note) and are re-pointed; those naming R876's store-side nodes (R938's parsed views, R555's
    "`@externalField` is `@routine`", R626's `argMapping` completion, R234's embeddable, R1168's client
    exception, R1160's store-factory sites) stay with R876. The emit-side items carried in §C (R85, R334,
    R476, R521, R669, R688/R1109, R862, R1022) asked to hold for or hand to "R876's root flip" or its
    emitters; read that as R1228 from now on. R1228 stripped its own session claims at review round 1;
    references into R876's titles keep R876's spelling, claims included, so a discard line that quotes an
    R876 node title should quote it without the claim. **2026-12-03:** R1228 is In Progress, and R1232
    is the first item with a `depends-on` edge to it. The pending fetcher rename (`f14011c`, `38d01f7`: the
    store's fetcher classes may take the walk's `FetcherEmitter` name) will make thirteen item bodies
    that cite `FetcherEmitter` or `FrameEmitter` ambiguous on the day it lands; the renaming commit is the
    cheap place to grep for them. **2026-12-04:** R1228's plan adds a second planned rename (`24436c0`:
    the child producer's lift is called **Load**, a Fetcher calls a Load, then a Service call or a Query
    from the Load's batch). Item bodies that say "lift" for the walk's source lift are not wrong today;
    the grep belongs in the same renaming commit.

15. **The store is staged, and no relation carries `touched_at`.** R876's staging pass (2026-12-02,
    22 `perf` commits ending at `acd160fc6` and `cb07a66f8`) has each owning stage compute its rows into
    a stage table, prune its own slice per source and merge only what differs, with in-family foreign
    keys `ON DELETE CASCADE`. On 2026-12-03 `fb8172b` dissolved the last relation stamped by a reading's
    instant (`graphql_ast_touched_coordinate`) and the refusal that guarded it: **no relation carries
    `touched_at`**, and the column survives in one test comment. Consequences for the board. **R872's
    goal was delivered by another route, and R924's with it**: both are now plain discards (§B.2,
    §B.3), the close that R876 did not make (observation 8). **Every filed plan that promises a new
    relation "a `touched_at` mark and a sweep"** (R1184, Ready; R1099, Spec; R1168, Ready, already
    headed back to Spec; R1113's shipped `@outbox` description, In Review) now names a column the store
    has nowhere; a re-spec or implementation should state the relation as staged and pruned by its
    owner, as R1107 and R1232 did this window. **The `CLAUDE.md` sentence now has an owner:** R1235
    (Spec) lists the "Adding a relation" paragraph's "a mark and a sweep" among the edits its clean makes
    ("becomes a prune of the owner's own slice"), with `modeling-discipline.adoc` § "What a stored relation
    owes" as the one owning page. The 2026-12-02 window deleted `GraphitronFactCapture` and `FactWrites`
    and the 2026-12-03 window `FactSink`, `SdlFactCapture` and `ClassificationDomainCapture`; between
    them they reach twelve Spec and Backlog bodies (R609, R697, R730, R733, R736, R762, R857, R872, R877,
    R923, R924, R963) and one In Progress plan (R1119), each noted in its row.

---

_Review date: 2026-12-04._
