# Handover: graphitron-model test suite cost

Branch: `claude/affectionate-archimedes-6m4pxh`, rebased onto trunk `f918801`.
Nothing was pushed to `claude/graphitron-rewrite` or `main`. This file is a review aid, not
part of the work: drop it when harvesting.

## Commits (oldest first)

| Commit | Subject |
|---|---|
| `ea7ace0` | test(R876): RulePlanGateTest plans every rule once and owns the scaled fixture's no-defect check |
| `4362ae4` | test(R876): tests of several graphs in one store are lent their store from the pool |
| `b08038d` | test(R876): classes whose cases each booted a store share one per class |
| `f14ad42` | test(R876): the name-matched key pairing is claimed by a fact document, and its carrier cases read one |
| `6917ce6` | test(R876): the schema gates read the information schema through one fixture that never joins in SQL |
| `52a75b1` | test(R876): LintSubjectShapeTest captures its schema once for the class |
| `2a31c36` | test(R876): ThreadConfinedStore's boot and the rule planner's key widths read the catalog through SchemaCatalog |

Each commit body states captures before and after, tests deleted with their covering claim or test,
tests added, and net lines.

## Wall clock

The first baseline was taken on trunk `6f57a5f`. Trunk then moved while I worked: 7 more fact
documents and new classes such as ConfigurationDefectVerdictTest, about 350 s of summed class
time. So the before/after comparison below runs **the current trunk and this branch alternately on
the same machine**, in the order trunk, branch, trunk, branch. Command for each:
`mvnd test -pl :graphitron-model -Plocal-db` with this session's own local repository. The test
phase runs from surefire's `T E S T S` banner to its summary line.

| Run | Test phase | Sum of class times | Tests |
|---|---|---|---|
| trunk A | 562 s | 1678 s | 1301 |
| branch A | 475 s | 1213 s | 1295 |
| trunk B | 568 s | 1681 s | 1301 |
| branch B | 502 s | 1312 s | 1295 |

The test phase is about 13 to 15% shorter, and summed class time (CPU work over 4 cores) is 22 to 28%
lower. The test phase does not shrink in step with the summed time because FactExpectationTest
(about 400 to 480 s, the population capture chain) is the critical path on 4 cores, and I did not
touch it. Everything else now finishes inside its shadow, so further wins outside it barely move
the wall clock.

First baseline, for the record: on `6f57a5f`, 450 s test phase and 1324 s summed. On the rebased
branch before the A/B runs, two plain timings gave 9:55 and 9:12 total `mvnd test` wall clock, on a
trunk that had itself grown.

## Per class, touched classes (seconds, trunk A / trunk B | branch A / branch B)

| Class | Trunk | Branch |
|---|---|---|
| RulePlanGateTest | 206.2 / 178.0 | 77.8 / 97.5 |
| ScaledSchemaFixtureTest | 6.8 / 6.1 | deleted, folded into RulePlanGateTest |
| NodeGraphScopeTest | 7.1 / 11.0 | 2.2 / 2.0 |
| FieldGraphScopeTest | 9.9 / 14.5 | 2.8 / 1.8 |
| RecordClassCatalogScopeTest | 7.3 / 9.3 | 10.7 / 11.5 |
| CodeReferenceClasspathScopeTest | 8.2 / 7.0 | 8.5 / 7.3 |
| WriteTimesTest | 11.9 / 10.0 | 11.7 / 17.1 |
| ModelCaptureMembershipTest | 7.5 / 7.3 | 2.1 / 2.1 |
| CatalogMembershipDropTest | 11.4 / 11.9 | 10.6 / 10.5 |
| OccurrenceSourceConstraintTest | 2.9 / 5.3 | 1.1 / 1.7 |
| EnumBindingCaptureTest + NodeMetadataCaptureTest | 13.1 / 12.3 | replaced by CatalogSecondWalkTest 0.9 / 1.3 |
| SourceGraphScopingTest | 19.5 / 19.9 | 1.3 / 1.6 |
| GraphitronStoreTest | 26.7 / 28.1 | 8.5 / 8.7 |
| CommentRenderabilityGateTest | 15.9 / 16.4 | 12.6 / 13.2 |
| CodeRecaptureTest | 43.6 / 51.2 | 13.9 / 16.3 |
| FirstReadingInsertTest | 23.1 / 16.9 | 4.6 / 5.8 |
| NameMatchedKeyPairTest | 22.1 / 23.9 | 6.3 / 6.7 |
| SupertypeSignatureGateTest | 19.8 / 21.6 | 1.6 / 2.4 |
| FactSchemaGateTest | 32.5 / 34.6 | 14.4 / 14.4 |
| DefectStageGateTest | 23.4 / 26.2 | 4.8 / 3.8 |
| LintSubjectShapeTest | 23.0 / 22.0 | 12.0 / 17.0 |
| ThreadConfinedStoreTest | 2.1 / 1.6 | 0.9 / 1.7 |
| FactExpectationTest (untouched; gains two documents) | 482.3 / 484.9 | 403.5 / 418.2 |

FactExpectationTest's drop comes from less contention, not from any change to it.
RecordClassCatalogScopeTest, CodeReferenceClasspathScopeTest and CatalogMembershipDropTest went to
a single mixed lend each, so they hold one cold store, not several. Their time is that one cold
boot, and the summed time across the suite is what fell.

## InlineCaptureGateTest ceiling

82 to 72, lowered in the commit that earned each step: 82 to 81, 81 to 76, 76 to 73, 73 to 72.

Capture routes the gate does not count, and which this branch therefore did not lower in the gate
even where it removed captures:

- `ThreadConfinedStore.run` bodies that drive gatherers by hand
- `CapturedStore.ownStoreOfDocument` and `ownStoreOfCatalog`
- `CapturedStore.captureDocument` and `captureInline`, including through `FactGraphs.LentGraph.document`
- `FactDocuments.capture`
- `SeededStore.withSeededStore` (gated separately by SeedingDissolutionGateTest)
- `FactStores.inMemory` and `perClass` (store boots, no capture)
- a helper that captures on every call counts once, as a single call site, however many cases call it

## Claims and fixtures added

- `facts/scenarios/name-matched-key-pairing.graphqls`: the name-matched key pairing as
  `@assertContains` / `@assertAbsent` claims. It replaces seven Java cases of NameMatchedKeyPairTest.
  Every new claim was negative-tested once. It is a scenario, so the graphitron module generates
  it; the verification build covers that.
- `facts/defects/routine-carrier-hop.graphqls`: the routine-carrier cases, with
  `@expectEquals` on `graphitron_entry_defect_site` (coordinate and code only, because the detail
  value contains a comma, which breaks rows).
- `test/SchemaCatalog.java`: one plain scan of each H2 information-schema table, joined in Java.
  In H2 a join between information-schema tables rebuilds the inner table for every outer row,
  which turns milliseconds into seconds. Users: SupertypeSignatureGateTest,
  FactSchemaGateTest's index gate, DefectStageGateTest, ThreadConfinedStore's boot and
  `RulePlans.keyWidths`.
- `FactGraphs.LentGraph.document(path, name, fixture, classpath)`: captures a document into a lent
  store under a graph of the lend.

## Found during verification

The first verification build after the rebase failed: `CommentRenderabilityGateTest`'s relation
comment sweep counted 847 relations against a census of 529. A thread's confined store that has
run a capture also holds the `stage_*` tables a rule creates on first use, and the sweep reads the
catalog as the DDL boots it. That one case got its own `FactStores.inMemory` back, with a comment
saying why; the other cases stay on the thread's store. The fix was folded into `b08038d`, whose
body says so.

## Left, and why

- **FactExpectationTest** is the wall-clock floor (about 400 s). The levers are in the population
  capture chain and shard count, not in test structure. That is a separate piece of work.
- **WarmStartRefreshTest** (73 s): its mixed keys `graph-class-order` and `staged-recapture` each
  depend on store history, so sharing them would couple cases. Its four file-store cases are a
  legitimate reason for a store of their own.
- **TypeBackingPartitionTest** (30 s): needs its order keys apart. Same reason.
- **PersistentStoreTest** (39 s): file stores by subject, and the compaction loop runs four
  recaptures on purpose.
- **GraphQLSchemaProblemsTest** (16 SeededStore cases): a conversion onto documents is large, and
  SeedingDissolutionGateTest owns that route.
- **GraphitronInputValueEntriesTest**: hand-driven gatherers. Converting it is a change of doctrine,
  not a time win.
- **DocumentStateCaptureTest** and **RulePlanGateTest**'s cross-graph read case (about 25 s alone):
  not attempted.
- **MetaDeclarationGateTest** `primaryKeyShapes` still joins two information-schema tables in SQL.
  The class costs 6 s, so I left it; it could move to `SchemaCatalog`.
- Production `ViewReferences` information-schema queries were not touched (production code, out of
  scope).
- `roadmap/clean-build-under-five-minutes.md` still names EnumBindingCaptureTest and
  NodeMetadataCaptureTest. I left the roadmap alone; the retirement sweep belongs to whoever moves
  that item.
- The protected tests on the do-not-touch list (lint, session-state, tenant column, diagnostics,
  defect verdicts, StaleModuleTest) were not edited.

## Verification

`mvnd install -Plocal-db -T 1C` (with this session's own local repository) on the exact tree
of `2a31c36`: BUILD SUCCESS, 25:23 wall clock, every module green, including the graphitron
module's generation of the new scenario. Trunk had not moved since the rebase.

---

# Review (2026-12-08): sent back, does not land yet

Good work on the gates (SchemaCatalog scanning the information schema once instead of joining in
SQL) and on RulePlanGateTest. It still does not land: the test count barely moved (1301 to 1295),
the claim conversions the survey listed were mostly not done, and coverage was not measured. Work
through point 0 and every numbered point below on this branch, then replace this section with a new
handover that answers each by number.

## 0. The goal, and how it is measured (read before every other point)

The goal is fewer and cheaper tests with the same coverage. Not faster tests that keep every test.

**Each module tests its own code.** docs/architecture/how-to/testing.adoc, "What each module tests":
the model carries the heaviest testing, since most of the business logic is there; the generator
tests the code it generates, not the model; the LSP tests its queries and its editor logic; the MCP
its queries and its MCP logic. A test in graphitron, graphitron-lsp, graphitron-mcp or the plugin
that asserts what the model states (store rows, defects, claims, classification) is testing another
module's code: it is deleted, its behaviour pinned by a fact document in graphitron-model if it is
not already. A test that pins a module's own behaviour stays and is made cheap.

**Coverage is measured, not argued.** The repo has JaCoCo behind `-Pcoverage` (testing.adoc,
"Coverage measurement"; it instruments `no.sikt.*` only, and per-tier runs need
`-Dleaf-coverage.skip`).
1. Baseline, per module you touch: line and branch coverage from `-Pcoverage`, the test count, and
   the module's time in the reactor summary of a full `mvnd install -Plocal-db -T 1C`.
2. Per test class: what it covers that no other test in its module covers (coverage with and without
   the class). A class with no unique coverage is a deletion candidate. Coverage measures what runs,
   not what is asserted: before deleting, check that no assertion in the class is the only one
   pinning a behaviour; if one is, keep that assertion (move it next to the covering test) and delete
   the rest.
3. Delete or merge first. Make what remains cheap second.
4. Acceptance, stated in the handover with the numbers: each module's line and branch coverage is not
   lower than the baseline; the test count and the module's full-build time go down. Report all
   three before and after, two full-build runs each.

No new mechanism that makes an inline capture or a private store cheaper to keep using; inline reads
are deprecated and move to fact documents.

## The points from the review

1. **Measure coverage with JaCoCo**, per point 0: graphitron-model's line and branch coverage before
   and after, with the test count and the module's full-build time (two runs each).
2. **Do the claim conversions.** The model is tested in the model, and its behaviour belongs in fact
   documents: GraphQLSchemaProblemsTest's 16 SeededStore cases (the parse case may keep its own
   store), GraphitronTypeAnchorsTest, GraphitronInputValueEntriesTest (hand-driven gatherers are
   exactly the inline route the doctrine retires; converting it is the doctrine, not a change of it),
   ClaimConflictsTest, FieldSetDecodeTest, ServicePayloadProducerTest, NodeIdExtractionRecaptureTest
   (a defect document with `@tick`), TaggedInputsPipelineTest (a document stating its run
   configuration), DocumentStateCaptureTest's edit and remove cases (`@tick` documents),
   LintViolationScopeTest off SeededStore, SdlCoordinateCensusTest onto a document. Each deletion
   cites its claim; each new claim negative-tested once.
3. **No new capture route.** `FactGraphs.LentGraph.document(...)` captures a document into a lent
   store, which the gate does not count. Say which tests need it and why the population's own graph
   of that document will not do; if none truly does, remove it. If one does, `InlineCaptures` counts
   it.
4. **Count the uncounted routes** you listed (`ownStoreOfDocument`, `ownStoreOfCatalog`,
   `captureDocument`, `captureInline`, `FactDocuments.capture`, gatherers driven by hand inside
   `ThreadConfinedStore.run`) in `InlineCaptures`, at today's count, so the ceiling tells the truth.
   Then lower it as conversions earn it.
5. **Explain the two that got slower**: WriteTimesTest (10-12 s to 12-17 s) and
   RecordClassCatalogScopeTest (7-9 s to 11 s). Fix, or say why the new shape is right.
6. **The comma in `routine-carrier-hop`'s detail.** A defect's details are now rows of
   `graphitron_defect_detail` (trunk f918801f7a): claim the detail there, one row per part, instead
   of leaving it unclaimed.
7. **The critical path is data we need.** FactExpectationTest (about 400 s) is the population's
   capture chain. You are not asked to change it, but report: the capture time of each fact
   document in one run (top 30 and the distribution), the documents per store key (catalog and
   classpath), and the documents whose claims are a subset of another document's. That decides the
   next piece of work.
8. **Roadmap prose**: `roadmap/clean-build-under-five-minutes.md` names the two deleted classes;
   update it in a `chore(R1131)` commit.
