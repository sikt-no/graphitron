# graphitron-lsp test cleanup, round 3: report

Branch `claude/brave-brown-c1lr8s`, rebased onto trunk `06a1631`. Trunk untouched.

The trunk column was measured at `a3ade5f`. Trunk then moved to `95b4af4` during the branch builds; the move changes no graphitron-lsp main code and edits one LSP test (`BindingReferencesTest`, no case added or removed), so the trunk column stands. The branch was rebased onto `95b4af4` and both full branch builds (the numbers below) ran on that tree, green. Trunk then moved to `06a1631` (projection emitter changes, two fact documents, roadmap); no file overlaps this branch, the one shared surface is the document pool, so after the last rebase FactExpectationTest ran over the two changed documents and this branch's two new ones (83 run, 0 failures), and the build coverage carries forward. Branch builds before the first rebase, on `a3ade5f`, were also green (graphitron-lsp 2:53 and 2:54, 578 tests).

## Commits

| Commit | Subject |
|---|---|
| `66a866b` | fix(R876): a scalar the store gives a producer or a computed binding and no column hovers on no column |
| `38154bc` | test(R876): a fact document's configuration names source roots, and the java_ captures read it |
| `e18fff0` | test(R876): the editor's diagnostics tests read stored defects, and no test writes findings of its own |
| `08d1e7c` | test(R876): BundledVocabulary reads the shipped vocabulary off a fact document |
| (this) | wip(R876): round 3 report |

Each commit body carries its covers (`file:line`), the claims it negative-tested and the ceiling it lowered.

## Trunk vs branch

| | trunk `a3ade5f` | branch |
|---|---|---|
| graphitron-lsp tests (run, skipped) | 589, 3 | 578, 3 |
| line coverage | 5007/5329 (93.96%) | 4970/5340 (93.07%) |
| branch coverage | 1804/2448 (73.69%) | 1802/2450 (73.55%) |
| graphitron-lsp reactor time, run 1 | 2:44 | 3:18 |
| graphitron-lsp reactor time, run 2 | 2:52 | 2:56 |
| full build wall, run 1 / run 2 | 1022 s / 1046 s | 1033 s / 1039 s |
| inline-capture ceiling | 20 | 14 |

The eleven fewer LSP tests: minus the seven `LintQuickFixTest` cases, minus four in `ValidatorDiagnosticsTest` (two gaps, one merge, one deleted with cover), minus the two permit tests that moved to graphitron-model (where they still run), plus the fix commit's two new `HoversTest` cases. The re-anchor and replay cases were converted, not dropped.

Coverage is JaCoCo over `graphitron-lsp/target/classes`, measured with `-Pcoverage` and the per-class dump listener used in rounds 1 and 2. The line totals differ because the fix commit rewrites `FieldColumnTable`; the branch deletes no main code. Reactor time is the `graphitron-lsp` line of each `mvnd install -Plocal-db -T 1C` reactor summary.

Per-line diff, trunk against branch:
- lost 50 lines, all on the lint quick-fix path: `LintQuickFixes` 24, `LintFixes` and its records 25, `CodeActions` 1 (the quick-fix branch of a code action);
- gained 12 in `FieldColumnTable` (the rewritten scalar arm) and 1 in `Diagnostics`.

So the coverage lost is exactly the lint gap below, and nothing else moved.

## Ruling 1: no hand-built rows

Moved:
- `ValidatorDiagnosticsTest` reads stored defects: `defects/producer-outcome` (:62, two old cases merged), `defects/split-query-redundant` (:82), `defects/mutation-upsert` with `layouts/anchor` (:116), and a new `defects/described-declaration-anchor` for the three description re-anchors (:142, :159, :168). The new document claims `graphitron_entry_defect_site` (`@expectEquals`, five rows) and an error-severity `diagnostic` row. Both claims were broken once, and FactExpectationTest failed on each.
- `BuildTriggerPublishesDiagnosticsTest` opens `defects/producer-outcome`'s file.
- `StoreOutOfBudgetTest` drains a schema whose own capture stores a defect (an unresolved `@table`, captured with the catalog). Its existing not-empty precondition is the negative test: it failed while the schema stored none.
- `RejectionSeverityCoverageTest` moved to graphitron-model as `RejectionResidueCoverageTest`. Its subject is the residue writer and the `diagnostic` view, both the model's. It now reads `severity` and `lsp_code` off the view; pointing it at `defect_code` fails it. "Each module tests its own code": there, writing one row per permit is the subject, not a stand-in. The LSP half (a stored code and severity on the wire) is `DefectReplayTest:37` and `:62`.
- Retired: `LentSchema`, `StoreFixture.withValidationErrors`, `StoreFixture.withBuildWarnings`, `LintQuickFixTest`.

Left, and why:
- The direct `CapturedStore.captureInline` calls in `StoreAccessTest` (`withASharedFile`, :50 and :60) and `CompletionStoreWiringTest` (`inTwoModules`, :67 and :79) are still there. They write no findings. They lay out graphs no document can state: two graphs reading one schema file in one store, and two modules with different classpaths in one mixed store. Pool shards are keyed on catalog, classpath and source roots, and a document is one graph, so the harness has no way to say either. Their subject (which graph a session's read resolves to for a shared file; which module's classpath a completion reads) is the LSP's own. Retiring them needs a harness building block (a document naming a sibling graph over the same files, or a mixed-classpath document group) which I did not build without a ruling.

## Ruling 2: a document names its source roots

Built in graphitron-model's harness:
- `@withConfiguration(sourceRoots: [String!])`, each relative to the reactor root (`_prelude.graphqls`, `FactDocuments.sourceRoots`, `StatedConfiguration` refuses a non-directory).
- `FactGraphs.ShardKey` gains `sources`, and the shard's boot runs `FactWriters.refreshJavaSources` once. Graphs share a store only when they name the same roots.
- `scenarios/java-source-declarations` names `graphitron-sakila-service/src/main/java` and the generated jOOQ sources. It claims `java_class_declaration`, `java_field_declaration` and `java_method_declaration` rows, each negative-tested.

Moved onto it: `DeclarationDefinitionStatementCountTest` (all of it), `FieldCompletionsTest` (both held stores), `TextDocumentServiceTest`, `HoversTest`'s three service doc-comment cases, and most of `DefinitionsTest`, `DeclarationDefinitionsTest` and `TableCompletionsTest`. A test-side `JavaSource` reads the real file under a named root for the positions and javadoc it expects. `FilmCatalogService` gained javadoc on three methods for the doc-comment cases to read.

Left on a held store, for testing.adoc's reasons:
- `DefinitionsTest`: the edited-sources case, whose subject is a refresh after an edit, and a `PriceService` stand-in for two arity cases.
- `DeclarationDefinitionsTest`: stand-ins for `LocalDate` (no source on disk), `greet` (not in the census) and a refused coordinate.
- `TableCompletionsTest`: the database comment beating the generated class javadoc.
- `HoversTest`: the table-metadata hover.
- `StaleModuleMessageTest` is unchanged. Its subject is an installed jar and it reads no `java_` rows.

Ceiling: 20 -> 15 in the ruling-2 commit, 15 -> 14 in the BundledVocabulary commit, unchanged by ruling 1 (its sites lent stores, they did not capture inline).

## Point 3: FieldColumnTable

`fix(R876)` `66a866b`. The scalar arm reads `graphitron_occurrence_column` and the local producer check is gone. The deviation from the brief: "a missing row being Silent" broke completion of a name not yet written (`FieldCompletionsTest` and `DefinitionsTest` cases), because a field the author is still typing has no column row either. Silent is therefore "no column row, and the store states a producer (`graphitron_occurrence_producer`) or a computed or unpacked binding (NODE_ID, FOREIGN_NODE_ID, EXPRESSION, RESULT_EXPRESSION, VOUCHER)". Nothing stated still lets the parent answer.

The contested case: `Film.contestedTitle` is a `@service` field, not a producer conflict, and the store states no defect for it. Its hover is pinned on `undecided/field-column-table` as it was (`HoversTest` `aServiceFieldsWrittenColumnHoversSilent`). A real stored conflict of the same reader shape, a column claim beside an `@externalField`, is `CLAIMS_CONFLICT` on `Film.namedAndComputed` in `defects/claims-conflict`, pinned by `aColumnClaimBesideAnExpressionHoversSilent`. Both fail against the old reader.

## Point 4: BundledVocabulary

Done without touching `LintSuppressionDiagnosticsParityTest`. It reads `scenarios/outbox-configuration-none` (no directive of its own) through the caller's reader, once per JVM. A throwaway equality test confirmed that vocabulary equals the old held store's, so the prelude adds nothing to a graph's directive surface. Static initializers became static accessors, because a static field runs before the reader's `beforeAll`.

## Defects-as-facts gaps

- Lint findings (`lint_finding`, `lint_finding_fix`) are written only by the dev goal. No capture stores one, so no document can drive the warning replay at a finding's own range, or any quick fix. `LintQuickFixes` / `LintFixes` are now reached only by `SurfaceScanCountTest:252`, which counts scans and asserts no edit.
- No capture stores a finding without a location, so the "unlocated is not replayed" arm has no example.
- A build that finds nothing after one that found something (the clear on the wire) has no example. No document's file is defective in one store and clean in the next.
- `Film.contestedTitle` (`@service` with `@field(name:)`) states no defect. The editor is now silent there, but the store does not say why.

## Weaker than before

- The `ValidatorDiagnosticsTest` lint-warning case, the unlocated case, all seven `LintQuickFixTest` cases and the "clear" half of `BuildTriggerPublishesDiagnosticsTest` are gone with no cover (gaps above). These account for the whole coverage loss (50 lines on the lint quick-fix path).
- `aDeferredRejectionReplaysAsAnErrorToo` is covered in two halves rather than end to end: the view's severity for a deferred row (`DiagnosticFactsTest:170`) and a stored severity on the wire (`DefectReplayTest:69`).
- A record component shares its source line with its record in `java-source-declarations`, so the two are told apart by column alone.
- The table-hover javadoc a moved case asserts is jOOQ's generated boilerplate, not an authored comment.
