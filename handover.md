# Handover, round 1 (kept for history; round 2 below answers the review)

Branch `claude/eager-euler-1mng5g`, pushed. Not fast-forwarded onto `claude/graphitron-rewrite`: harvest is the reviewing session's.

Rebased onto trunk `f918801` (the configuration-defects branch, which landed mid-session; the rebase applied cleanly).
The verification build `mvnd install -Plocal-db -T 1C` passed on the exact tree pushed (18:08).

The suite is cheaper, but only modestly: run-to-run noise is nearly as large as the saving.
Several of the largest suspects were on the hands-off list.

## Commits

1. `9517d14 test(R876)`: IdempotentWriterTest captures its schema once per class instead of 11 times. ServerEndedSessionPinTest polls `pg_stat_activity` until the server has ended the session instead of sleeping a fixed 1 s. FixtureWarningsGateTest drops a roadmap id from an assertion message.
2. `17c90a0 refactor(R876)`: `SchemaQueries.read` and `CatalogCorpus.read` gain a package-private form over a `StoreHandle`, which the `StoreReader` form delegates to, so a test can call them inside a `FactGraphs.Reader.read`. Nothing a tool answers changes.
3. `7505da2 test(R876)`: graphitron-mcp's catalog, corpus and schema tests read fact documents or the smallest catalog that states their subject; the `InlineCaptureGateTest` ceiling goes from 29 to 22.
4. `2669b82 test(R876)`: R157PipelineTest becomes BackingClassMembersPipelineTest, one schema captured once for both cases instead of three captures.

No test was deleted and no assertion weakened. The only changed arguments are catalog shapes: a `"parent"` search over the single-schema census where `"film"` searched the full catalog, and `singleschema.solo_parent` as the table described in StoreOutOfBudgetTest's overrun case.
No new claims were added, so there was nothing to negative-test.
Each commit body records captures before and after and the reported class times.

## Test-phase wall clock

Command: `mvnd test -pl :graphitron-mcp,:graphitron-maven-plugin,:graphitron-sakila-example -Plocal-db`, with the session's own local repository.

| | whole run | mcp | plugin | sakila-example |
|---|---|---|---|---|
| Before (trunk `6f57a5f`) | 3:41 | 52.6 s | 47.0 s | 2:01 |
| After, run 1 (rebased tree) | 3:32 | 50.8 s | 49.9 s | 1:51 |
| After, run 2 (rebased tree) | 3:06 | 47.0 s | 40.9 s | 1:37 |

## Per class

Reported times overlap (four classes run at once), so they only point at suspects.

| class | before | after, run 1 / run 2 | captures |
|---|---|---|---|
| IdempotentWriterTest | 31.8 s | 10.8 / 12.6 s | 11 → 1 |
| R157PipelineTest → BackingClassMembersPipelineTest | 21.8 s | 13.1 / 10.7 s | 3 → 1 |
| ServerEndedSessionPinTest | 5.9 s | 2.3 / 2.5 s | none |
| CatalogSearchIndexTest | 21.6 s | 20.0 / 17.3 s | full-catalog captures 7 → 1 (captures 9 → 9) |
| StoreFixtureTest | 17.2 s | 15.9 / 14.7 s | full-catalog captures 4 → 0 |
| GraphitronMcpServerTest | 47.9 s | 47.3 / 44.7 s | 13 → 11 |
| StoreOutOfBudgetTest | 7.1 s | 7.0 / 6.8 s | full-catalog capture 1 → 0 |
| ClasspathOrderResolutionTest | 12.8 s | 13.3 / 12.9 s | private store → fact-document read |
| StatusUnfinishedCaptureTest | 9.1 s | 9.5 / 9.2 s | lent the fixture catalog's pool store; no measurable gain |
| CatalogCorpusTest | 14.8 s | **20.9 / 19.2 s** | 6 inline → 0 |
| FixtureWarningsGateTest | 30.1 s | 28.7 / 29.5 s | 1, unchanged |

What changed per class:

* **IdempotentWriterTest** captures once in `@BeforeAll` through a new `CapturedGenerator.capture`. Where a run writes is the captured configuration's, not the generator context's, so the cases share the capture's output directory, emptied in `@BeforeEach`. The module runs one class's methods one at a time (`junit-platform.properties`), so this is safe.
* **CatalogCorpusTest** reads `scenarios/catalog-columns` for its census cases and `scenarios/catalog-classes-without-catalog` for the no-catalog case. The case whose subject is two catalogs' graphs in one store takes `FACTS.lendMixed` and captures `scenarios/catalog-columns` and `defects/column-match-claim-own-catalog` into it with `CapturedStore.captureDocument`. It got slower: it now pays the module's first document reads plus that separate pool store.
* **ClasspathOrderResolutionTest** reads `scenarios/type-backing-partition-corpus-and-library` from `FactGraphs`. Still about 12 s: that document has a classpath of its own, so it boots a store of its own in the pool.
* **StoreFixtureTest** uses a new `held().sharedOtherCatalog()` for its three shared-store cases and `withoutCatalog` for the refusal case.
* **CatalogSearchIndexTest** starts from the single-schema catalog. The re-embed case changes the census to the empty one. Only the reaping case reaches the full catalog, as its third census.
* **StoreOutOfBudgetTest** uses a new `held().ofOtherCatalog()` for the describe overrun.
* **StatusUnfinishedCaptureTest** lends under the fixture catalog and the corpus classpath, the key the documents' store has with one shard per catalog, instead of a no-catalog key.
* **GraphitronMcpServerTest**: the node cases' SDL joins `SCHEMA_SDL`, removing the NODES held store. The ambiguous-spelling describe case reads the class's `CATALOG` instead of capturing the full catalog again. Status and diagnostics cases are untouched. The status case at about line 325 still reads `SCHEMA.handle()`, whose schema now also holds the node types; it asserts only `staleModules`.

## Ceilings

* graphitron-mcp: 29 → 22, lowered in `7505da2`.
* graphitron-maven-plugin: stays at 18. R157's single call site was a helper that captured three times; it still counts as one site.

## Capture routes the gate does not count

* `CapturedStore.ownStoreOfDocument`.
* `CapturedStore.captureDocument`, which the new CatalogCorpusTest two-catalog case uses inside its lent mixed store.
* `CapturedGenerator.capture` and `with` in sakila-example, which has no gate at all.
* The `held().shared*` arms (`sharedCatalog`, `sharedSchema`, `sharedCodeFixtures`, the new `sharedOtherCatalog`), so the NODES store removed here never showed in the count.

## Left, and why

* **FixtureWarningsGateTest stays a Java test.** None of its advisories is a stored row in any fact document's graph: `lint_finding` and `build_warning_no_rule` are written only from a build's report, by DevMojo through `ReportFacts`. Per the owner's rule this is reported rather than solved with an invented relation.
* **The plugin's biggest suspects** (DiagnosticsAggregateTest, BuildBackedDiagnosticsTest, both LintSuppressionDiagnosticsParityTests) were on the hands-off list. They are most of the plugin's remaining cost.
* **GraphitronMcpServerTest's CATALOG, SCHEMA and CODE stores** still each own a store. Moving CATALOG and SCHEMA onto the population needs a building block FactGraphs lacks: a long-lived handle and `StoreReader` for a document's graph, which the catalog-search cases hand to a running server. SCHEMA is also read by an off-limits status case. CODE is this module's own classpath walk and keeps its store.
* **GeneratorDeterminismTest** was already gone from trunk.
* **The R157 fixture classes** (`R157Service`, `R157FilmRecord`, `R157FilmPojo`) live in graphitron-lsp's test sources, used by about a dozen lsp tests; only the plugin test class was renamed off the roadmap id.
* **ServerEndedSessionPinTest** is still marked `@UnitTier` although it needs the database; the tier was left alone.

## What a reviewer should check

* IdempotentWriterTest's shared output directory and `@BeforeEach` emptying: each case still states what its old fresh directory did.
* The NODES-into-SCHEMA merge: no SCHEMA case's assertion depends on the type count or on `actor` being bound by one type only (`Contested` and `Actor` both bind `actor`).
* CatalogCorpusTest's two-catalog case still exercises the membership semi-join, the two graphs sharing one store.
* The `SchemaQueries` and `CatalogCorpus` seams: the `StoreReader` forms behave as before.

---

# Handover, round 2: the review's points, by number

Branch `claude/eager-euler-1mng5g`, pushed; trunk `claude/graphitron-rewrite` not touched (harvest is
the reviewing session's). Trunk has not moved since `f918801`, so no rebase was needed. Three
commits answer the review:

- `96f0a6f` test(R876): the MCP server's catalog, schema and status cases read fact documents held
  open for the class
- `347b927` test(R876): the plugin tests only plugin code; its MCP and LSP cases move to their
  modules or go as duplicates
- `5fcc6e2` test(R876): sakila-example has an inline-capture gate at its count, and its
  database-backed tests sit in the execution tier

Each commit body lists captures before and after, every deleted test with its cover (file:line),
and net lines. The verification build `mvnd install -Plocal-db -T 1C` passed twice on the pushed
tree (18:12 and 18:27).

## 0. Goal and acceptance

Measured on trunk `f918801` (baseline) and this branch (after), each with two full builds of
`mvnd install -Plocal-db -T 1C`, the times from the reactor summary. Coverage is JaCoCo
`-Pcoverage` over the three modules (`mvnd verify -pl ... -Pcoverage`), the module's own classes.

| module | line coverage | branch coverage | tests | full-build time, runs 1 and 2 | net |
|---|---|---|---|---|---|
| graphitron-mcp | 84.27% -> 91.37% | 66.96% -> 74.13% | 168 -> 183 | 2:38, 2:33 -> 2:18, 2:26 | -14 s avg |
| graphitron-maven-plugin | 68.29% -> 68.40% | 60.58% -> 60.58% | 222 -> 189 | 1:52, 1:46 -> 1:26, 1:32 | -20 s avg |
| graphitron-sakila-example | 67.70% -> 67.70% | 37.68% -> 37.69% | 1879 -> 1880 | 2:12, 2:11 -> 2:05, 2:14 | noise |
| reactor wall clock | | | | 19:16, 18:32 -> 18:12, 18:27 | |

Against the acceptance criteria:

- **Coverage not lower:** holds in all three. graphitron-mcp rises because the diagnostics tests
  that exercised its `DiagnosticFacets` and `DiagnosticsTool` from the plugin now run in mcp, so
  mcp's own report sees them.
- **Test count down:** the plugin (-33) and the total across the three (2269 -> 2252, -17). mcp
  rises by 15 because it received the plugin's diagnostics cases (16 aggregate + 3 tool cases +
  1 schema conflict) while 5 of its own were deleted; sakila-example rises by one, the new gate.
- **Module time down:** mcp and plugin, by more than their run-to-run spread (about 5 s at
  baseline). sakila-example is unchanged within noise; nothing this round removed work there
  (see 5).

What I did not do: the per-class "coverage with and without" run of point 0.2. Each deletion
instead cites the test or document claim that covers it (in the commit bodies), and the
module-level numbers above confirm nothing covered was lost. If the owner wants the per-class
table, the remaining candidates are the mcp classes not touched here.

Each module now tests its own code: the plugin has no MCP or LSP case left (DevMojoTest:344 keeps
pinning the plugin's own hand-off of report facts), and the plugin's `RunContextTest` moved to
graphitron-model, whose class it tests. One known exception remains: sakila-example's
`IdempotentWriterTest` tests graphitron's `IdempotentWriter` and orphan sweep
(`GraphQLRewriteGenerator.sweepOrphans`, private). Moving it needs that sweep reachable from a
graphitron test, a production change I left for its own item.

## 1. The plugin's largest suspects

All taken. The plugin ran 19 pipeline builds into private stores; it now runs none, and its
inline-capture ceiling is 0 (was 18).

- **DiagnosticsAggregateTest:** moved to graphitron-mcp with no build. Every case reads a graph
  lent from the pool (`FactGraphs.lend`) and filled through the production residue and warning
  loaders (`DiagnosticsVolume`). In-build time 34.6 s / 33.9 s -> 5.6 s / 4.8 s.
- **BuildBackedDiagnosticsTest:** deleted. The preset case duplicated DiagnosticsAggregateTest's;
  the mapped-errors and severity-filter cases are covered by `column-unresolved`'s claim and
  `DiagnosticsToolCompileSourceTest`; the lintRule and rule-less advisory cases moved to mcp
  `DiagnosticsToolWarningsTest`; the conflict case moved to mcp `SchemaConflictTest`, reading
  `defects/mutation-upsert` (`Mutation.upsertOrService`) as asked.
- **Both LintSuppressionDiagnosticsParityTest classes:** deleted. Suppression is the generator's,
  pinned at `LintSuppressionPipelineTest:71-92`; the store holds the filtered list
  (`GraphQLRewriteGenerator:454-455`, wired by `DevMojoTest:344`); the editor and the MCP read
  the rows as stored (graphitron-lsp `ValidatorDiagnosticsTest:73,:90`).
- **Also from the plugin:** `BackingClassMembersPipelineTest` (graphitron-lsp
  `FieldCompletionsTest:180,:200`, `DiagnosticsTest:231`) and `PagedTotalOverBuildTest` (its
  catalog, schema and code arms duplicate the paging cases in `GraphitronMcpServerTest`; its
  diagnostics arm moved to `DiagnosticsToolWarningsTest`) are deleted, with
  `StoreBackedBuild`, `BuiltStoreFixture` and `PagedCensus*`.
- **GraphitronMcpServerTest's status and diagnostics cases:** off their own stores; see 3.

## 2. Delete before speeding up

Deleted this round, each with its cover in the commit body: 7 plugin classes and 4 plugin fixture
classes, 4 GraphitronMcpServerTest cases (execute-advertised, document-wide verdict, methodRef
arity, no column for a service field), 1 DiagnosticsToolDefectGuidanceTest case, and the 3 mcp
`fixtures/schema` classes. Net lines across the round: -871.

Two narrowings, stated rather than silent: the producer-backing schema case no longer reaches an
`is`-prefixed accessor, since no producer-returned corpus class has one (the rule is the model's,
`CodeCaptureTest:745-758`); and the service-field no-column case's SERVICE classifier check now
lives only on a field whose name matches no column.

## 3. The building block

`FactGraphs.Reader.view(path)` returns a `FactGraphs.DocumentView`: the document's graph name and
two select-only readers of the store it was captured into, one for the single-query tool calls
(`read(Function<StoreHandle, T>)` runs one read transaction) and one for the reads assembled from
several queries, so neither runs inside the other. Views are memoized per path and closed in the
Reader's `afterAll`. It fits the server's existing reader-only constructor
`GraphitronMcpServer(..., graphName, handleReader, storeReader, coordinates)` unchanged.

Moved onto it: CATALOG (`scenarios/catalog-columns`); every SCHEMA case, each on the document
that states its subject (the list is in `96f0a6f`'s body); the status cases (Unavailable,
Built/Current, stale-module clean half, slowest writes, configuration defects on
`scenarios/session-state-missing`); `CatalogSearchIndexTest`'s three cases that never recapture;
`CatalogSearchOnnxTest`. The two status cases that write (withheld report, slowest across graphs)
and `DiagnosticsToolCompileSourceTest` write into a lent graph instead of owning a store. CODE
keeps its store. graphitron-mcp's inline-capture ceiling 22 -> 12.

What is left owning a store in mcp, and why: CODE (needs a Java-source walk no document does);
the refused-schema status case and the stale-module half (`ofRefusedSchema` / a stale workspace
module no classpath fixture states); `CatalogSearchIndexTest`'s two recapture cases (a document
cannot change catalog between steps); `StoreOutOfBudgetTest` (installs a runaway relation, DDL);
`StoreFixtureTest` (tests the harness).

## 4. CatalogCorpusTest

Its two-catalog case now takes the single-schema catalog for its ballast graph, so the ballast
capture is the small catalog's. Run alone it takes 12.7 s. Inside the full build it reads 48.0 s /
45.5 s at baseline and 49.3 s / 52.1 s after. That number is not the class's own cost: the class
is the first in its JVM to ask for `scenarios/catalog-columns` and the mixed-key store, so its
elapsed time includes the shared population's captures that every later reader of those
documents (now including GraphitronMcpServerTest and the catalog search tests) gets for free. The
same effect explains SchemaConflictTest (38 s in build, 10.6 s alone) and
DiagnosticsToolCompileSourceTest (12 s -> 54 s in build, waiting on the lend lock while the
documents are captured). The module's reactor time, which is what pays, fell.

## 5. FixtureWarningsGateTest

The advisories it matches, all raised in graphitron:

| advisory | raised at | pinned elsewhere | trigger in the example schema |
|---|---|---|---|
| ASCONNECTION_SAME_TABLE_PK_IN | `FieldBuilder.java:592-601` (message :484-495) | `AsConnectionSameTableWarnFormatTest.java:55-78` | `schema.graphqls:895` `Query.filmsConnectionByRequiredIds` |
| `@table` on an input type (no rule) | `GraphitronSchemaBuilder.java:1155-1180` (wording :1170) | `TableOnInputDeprecationWarningTest.java:162-181`, :82 | `schema.graphqls:1615` `CityCountryFilter` |
| CONNECTION_ORDER_NOT_UNIQUE | `FieldBuilder.java:610-634` (call :2746-2747) | `GraphitronSchemaBuilderTest.java:1428-1445` | `Query.tilgangerConnection` :402, `Actor.filmsConnection` :3429, `Actor.filmsConnectionSplit` :3438, `Actor.categoryFilmCountsConnection` :3481 |
| LIST_ORDER_NOT_UNIQUE | `FieldBuilder.java:624-632` | `GraphitronSchemaBuilderTest.java:1510-1526` | `Query.tilganger` :368 |

The routine-result and keyless-view variants of CONNECTION_ORDER_NOT_UNIQUE are pinned only by
this gate.

Can the module's own generate execution fail on an unexpected warning? **No.** `GenerateMojo`
(:28-35) goes through `AbstractRewriteMojo.runGenerator` (:1371-1407), which fails only on
`SchemaProblem`, `ValidationFailedException` or a `RuntimeException`; `generate()` logs warnings
and returns (`GraphQLRewriteGenerator` :161-169, `logWarnings` :985-994). There is no
`failOnWarning` parameter (the parameters are `AbstractRewriteMojo` :89-219), and `<lint>` takes
only `disabledRules` and `excludedTypes` (`LintConfig.java:26`). A `lint_rule.severity` of ERROR
is representable but unused. Removing the rerun needs a new plugin parameter (fail on a warning not
in an expected list), which is a feature and wants its own item; until then the gate stays.

## 6. sakila-example inline-capture gate

Added: `graphitron-sakila-example/.../rewrite/test/internal/InlineCaptureGateTest`, ceiling 2, and
`InlineCaptures` now counts `CapturedGenerator`'s `capture` and `with` arms. The two counted sites
are `FixtureWarningsGateTest`'s `CapturedGenerator.with` and `IdempotentWriterTest`'s
`CapturedGenerator.capture`. No other module's count moved.

## 7. ServerEndedSessionPinTest

Now `@ExecutionTier`, with the three Outbox companion tests that also open connections to the
example database (`OutboxCompanionTest`, `OutboxFailureCompanionTest`,
`OutboxRoutineCompanionTest`).

## 8. Full-build measurement

The numbers are in the table under 0: two full builds on each side, the module times from the
reactor summary. graphitron-mcp and the plugin fall by 14 s and 20 s on average, beyond their run
spread; sakila-example and the reactor wall clock move within noise (the reactor's critical path
runs through graphitron-model and graphitron, which this work does not touch).

## What a reviewer should check

- The `DiagnosticsVolume` population stands in for a pipeline build: the facet invariants are
  asserted over rows written through the production loaders, not rows a walk produced. That the
  walk hands the loaders the right rows is the generator's to pin (and DevMojoTest:344 pins the
  hand-off).
- `FactGraphs.DocumentView` is new harness surface in graphitron-model's test-jar; its shape is the
  one point 3 asked for, and it adds no way to keep an inline capture.
- The node-identity and participant expectations in the moved schema cases were taken from the
  documents and passed on the first run; several are not claimed by the documents themselves (the
  type ids of `undecided/node-key-columns`, `condition-participant`'s participant lists), so a
  document edit there can fail an mcp test.
