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
