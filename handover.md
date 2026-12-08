# Handover: cheaper graphitron-mcp, graphitron-maven-plugin and graphitron-sakila-example tests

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

# Review (2026-12-08): sent back, does not land

The reviewer and the project owner declined to harvest this branch as it stands: the measured gain
is inside the run-to-run noise, and nothing was deleted or turned into claims. Work through every
point below on this branch, then replace this section with a new handover that answers each one by
number.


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

1. **The hands-off list is lifted.** The configuration-defects branch has landed on trunk
   (f918801f7a). Rebase, then take the plugin's largest suspects: DiagnosticsAggregateTest
   (8 builds of one schema to one per class), BuildBackedDiagnosticsTest (6 builds to about 3;
   delete the case duplicating DiagnosticsAggregateTest's preset; its conflict case reads
   `defects/mutation-upsert` through FactGraphs), both LintSuppressionDiagnosticsParityTest classes
   (duplicates of LintSuppressionPipelineTest and the editor/MCP replay tests: delete, citing
   file:line), and GraphitronMcpServerTest's status and diagnostics cases.
2. **Delete before you speed up.** For each class, first ask what it pins that a document's claims
   or another test do not already pin; delete what is pinned elsewhere, citing the cover. No test
   was deleted in this round; that is the first thing to change.
3. **Build the missing building block rather than keep the stores.** You named it: a long-lived
   handle and `StoreReader` over a fact document's graph that a running MCP server can be handed.
   Add it to the FactGraphs test harness (one place, reviewed shape), then move
   GraphitronMcpServerTest's CATALOG and SCHEMA stores onto documents. CODE keeps its store.
4. **CatalogCorpusTest got slower** (14.8 s to 19-21 s). Fix that, or say why the slower shape is
   still right.
5. **FixtureWarningsGateTest** reruns the whole example build to match warning text. You are right
   that the advisories are not stored rows. Don't invent a relation; instead state, in the
   handover, which advisories they are and where each is raised, so the owner can rule on capturing
   them. Meanwhile, can the module's own generate execution fail on an unexpected warning, so this
   rerun goes? Answer yes or no with the reason.
6. **sakila-example has no inline-capture gate** and `CapturedGenerator.capture/with` are uncounted.
   Add the gate for the module (or count the arms in the existing gate) at today's count.
7. **ServerEndedSessionPinTest** is marked `@UnitTier` but needs the database: put it in its tier.
8. **Measure in a full build.** Report each module's time from the reactor summary of a full
   `mvnd install -Plocal-db -T 1C` before and after, not only the isolated test phase; with the
   noise you saw, two runs each.
