# Handover: fewer, cheaper `graphitron` module tests

Branch `claude/friendly-gates-g0m9yk`, on trunk `905f298`. Every measurement below was taken
against trunk `f918801`; trunk then moved by 24 commits (lift work in the generator, and other sessions'
test work in the LSP, MCP, plugin and sakila-example modules), the branch was rebased onto it without
conflicts, and the verification build `mvn install -Plocal-db -T 1C` passed on the rebased tree.
Nothing was pushed to `claude/graphitron-rewrite` or `main`. A different session reviews and harvests
it. This replaces the earlier handover and the review appended to it; the answers below go by the
review's numbers.

The branch was rebuilt from trunk: the six pre-review commits without `5239d1b` (point 1), then five
topical commits for the review's points, then one build commit for the coverage measurement. Each
commit body gives captures before and after, every deleted test with the `file:line` or document that
covers it, the tests added, and net lines. Every new claim was negative-tested once: broken, seen to
fail in `FactExpectationTest`, then restored.

| Commit | What is now true | Captures (`InlineCaptureGateTest` ceiling) |
|---|---|---|
| `test` sites walk | fixtures that never read the emitted schema walk rather than capture | 119 -> 92 |
| `test` sakila schema | the sakila example schema is read, walked and captured once for the JVM | 92 -> 90 |
| `test` argMapping claims | an unknown key column at every argMapping site, and two refused ids under one field, are claims | 90 |
| `test` scatter | a scatter case holding a worker past the join waits one second, not five | 90 |
| `test` schema class | what the generated GraphitronSchema builds is pinned by running it | 90 -> 78 |
| `test` routine, scalar | a routine bound through an input object, and a scalar aliasing a bounded constant, are pinned | 78 |
| `test` (A) | the parity and compile-graph tests read documents rather than capturing their schemas inline | 78 -> 74 |
| `test` (B) | what the model decides about argMapping projections, node ids and routine writes is claimed by documents | 74 -> 70 |
| `test` (C) | the reference-path fan-out rule is claimed per field; graphitron keeps the report's wording | 70 |
| `test` (D) | the federation schema a build writes is pinned by the generated schema classes, with no inline capture | 70 -> 67 |
| `test` (E) | the launcher closures read a document's plan; what javac or behaviour pins is no longer tested as text | 67 -> 61 |
| `build` (F) | graphitron's coverage report counts the generator run over every scenario document | 61 |

## 0. The goal and the acceptance numbers

Measured on this machine, one Maven build at a time, each tree with its own local repository.

| Figure | Trunk `f918801` | Branch |
|---|---|---|
| `graphitron` tests | 4179 | 4036 |
| `graphitron` line coverage, `-Pcoverage` with commit F's profile on both trees | 41754/46807 = 89.20% | 41800/46807 = 89.30% |
| `graphitron` branch coverage, same | 13414/17444 = 76.90% | 13423/17444 = 76.95% |
| `graphitron` line / branch coverage, trunk's profile | 84.78% / 73.17% | see below |
| `graphitron-model` tests | 1301 | 1328 |
| `graphitron-model` line / branch coverage, `-Pcoverage` | 42.66% / 44.32% | 42.73% / 44.52% |
| `graphitron` reactor time, full build, run 1 / run 2 | 7:55 / 7:43 | 8:03 / 7:30 |
| `graphitron-model` reactor time, run 1 / run 2 | 9:07 / 8:34 | 8:23 / 9:18 |
| Full build wall clock, run 1 / run 2 | 21:50 / 21:00 | 21:56 / 21:49 |
| `graphitron` isolated test phase (surefire start to summary), run 1 / run 2 | 208 s / 244 s | 162 s / 182 s |

Line and branch coverage are not lower and the test count is lower. **The full-build time is not lower**: the test phase is, but the module's time in the reactor and the build's wall clock are not. Point 7 says why.

**Why the coverage profile changed (commit F), and the number without it.** Under trunk's profile the
branch first read 83.14% / 72.51%, 765 lines below trunk. A line-level diff of the two exec files
(a small JaCoCo tool in the session's scratchpad) put 671 of them in code that `GenerateTestSchemas`
runs over every scenario document: the generator run whose output this module compiles and reads.
That run is a forked JVM the surefire agent never saw, so those lines were covered on trunk only
because an inline test happened to run the same code in-process. Commit F gives the fork an agent of
its own under `-Pcoverage` and merges its data before the report; `testing.adoc`, "Coverage
measurement", says so. Measured that way on both trees the branch was still 94 lines short, nearly all
in the discriminated joined-detail rendering that only the deleted `discriminatedSource_*` renderer
cases reached; `scenarios/discriminated-joined-connection` now generates that shape (and javac
compiles it), which gives the totals above. The 9 lines still covered on trunk and not here are single
lines in `ConnectionsQuery.FieldConnection`, `ProjectionUnitRenderer.termExpression`,
`SchemaShapePlanner.produce`, `RootLauncherRenderer.glueExpression`,
`GraphQLRewriteGenerator.storedRefusals`, `DataLoaderFetcherEmitter.build` and
`GraphitronSchemaClassGenerator.generate`; the branch covers 55 lines trunk does not. If commit F is
not wanted, the coverage acceptance fails under trunk's profile and the deletions in commit E and the
earlier `GraphitronSchemaClassGeneratorTest` deletion are what fail it.

**Per-class unique coverage (point 0.2) was not run.** The tool is written (`covsplit`: a JUnit
listener that dumps the agent's data per top-level test class, and a reader that computes each class's
unique lines), but a serial run of the module did not fit in this session. With the generation run now
counted, many generator-text classes will show no unique coverage; that is the next deletion pass.

## 1. `5239d1b` reverted

The branch was rebuilt without it, so `FactGraphs.readInline` captures per call again and
`FactGraphsTest.anInlineSchemaIsCapturedOnce` never existed. Its beneficiaries moved to documents in
commit A: the parity tests (`RootOrderArgumentParityTest`, `MultiTableConnectionOrderParityTest`,
`MultiTableNodeIdDispatchParityTest`) read `scenarios/root-order-spec`,
`multitable-connection-order` and `multitable-node-id-dispatch`, capturing once per class rather than
once per case; `PlanCompileGraphTest`, `StoreRootRecompileTest` and the compile-graph arm of
`TestSchemaHelper` read `scenarios/compile-dependency-edges` and `multitable-node-roots`;
`CollectionScalarInputRecordPipelineTest` reads one document once per class. Against the dedupe, the
21 repeat captures it saved are gone either way: the documents are captured once by the population.
What it costs instead is generation time, since every new scenario document is also generated and
compiled by this module (point 7). The single inline reads it did not touch, and the sakila example
schema's one shared route, stay as they were.

## 2. JaCoCo before and after

Point 0's table. The earlier "coverage review" by reading assertions was kept: each commit body names
the cover of every deleted test.

## 3. Model tests out of graphitron (commit B)

- `ArgmappingProjectionDefectsTest` (13 cases) is deleted. Its verdict rows were already the
  `intent_argmapping_projection_defect` `@expectEquals` in `defects/argmapping-projection-defect`;
  that document now also claims each verdict's `graphitron_entry_defect_site` code and that a
  resolving binding is refused only for its unfilled parameter. One oddity left as found:
  `Mutation.inferred` (commented "a one-column key is inferred, not reported") is stored as
  `NODE_ID_COLUMN_UNNAMED`; it is not claimed either way and should be looked at by whoever owns the
  node-id rule.
- The rejection cases with no claim got documents: PARAMETER_MISMATCH at a write routine
  (`defects/value-slot-misfit`), NO_ROUTE_FROM_DEPARTURE at an input field judged per use site
  (`defects/node-id-decode-reach-unresolved`), the interface participant case
  (`defects/node-id-lands-on-table`), the ambiguous-table node (`defects/node-shapes`) and the node id
  beside a re-read (`defects/routine-write-unrendered`). The build-run tests are deleted. The
  decode-coverage residual cases stay in `NodeIdDecodeCoveragePipelineTest`: the residual is computed
  in the generator, not stored, so it is this module's code.
- `RoutineWriteAdmissionTest` and `RoutineWriteQueryTest` test `RoutineWriteQuery`, which lives in this
  module (`no.sikt.graphitron.emit`): the generator's own read of the store, which rows it draws and
  whether they agree with the classified chain. They stay, and read documents: admission reads
  `defects/routine-write-unrendered` instead of an inline copy of it.
- `CompileFactsTest` tested the model's compile-fact capture and moved to `graphitron-model`.
- The parity tests stay until their flips.

## 4. Lint (commit C)

`ReferencePathFanoutPipelineTest` keeps one case: each fanning list field reaches the report with its
remedy. The rule's decisions are `lint_violation` claims in `scenarios/field-path-fanout` and
`field-path-fanout-excluded`, and two cases in the model's `ReferencePathFanoutTest`. The
documents for the exclusion and the disabled rule (`field-path-fanout-excluded`,
`lint-excluded-types`, `lint-disabled-rules`, all new here) first had `@withConfiguration` after
`@withFacts`; it applies from the next capture on, so the configuration was silently not applied and
the rows were written to match. That is a trap for the next author; the `fact-documents` skill or
the testing page could say it.

**Needs your confirmation: `LintSuppressionPipelineTest`.** The review says it is unblocked, but it is
on the brief's leave-alone list and the session's classifier refused the rewrite. It is untouched.
The plan, if you confirm: its rule cases become `lint_violation` claims beside
`lint-disabled-rules`, and one suppression wiring case stays.

## 5. What was not reached

- `StoreEmittedFederationSchemaPipelineTest` (commit D) captures nothing inline: 13 cases became 4.
  What each type mints and inherits is claimed by four new `scenarios/minted-tag-*` documents over a
  shared `shapes/federated-film`; the class reads the schema classes `GenerateTestSchemas` already
  compiled for them, and the narrowing finding off `buildOutput().report()` over a document.
- `MethodClosureOracleTest`, `EmittedMethodClosure` and its test are deleted (commit E): every scenario
  document is generated and compiled in this module's build, so a call to a method nobody emitted fails
  javac. `docs/architecture/explanation/fact-model.adoc` now says javac enforces callee resolution.
- `LauncherRelationClosureTest` and `LauncherOrderingClosureTest` plan over
  `scenarios/launcher-relation` and `launcher-ordering` with `TestSchemaHelper.documentPlan`, once per
  class. The two relation cases javac now enforces are deleted. The ordering class keeps
  `anInlineChildListCarryingAnOrderByArgumentIsRefusedAtProduction`, which captures nothing.
- Renderer tests: `ProjectionUnitRendererTest` keeps 1 of 13 cases and `RootLauncherRendererTest` 2 of
  21, the sealed-shape guards, asserted by exception type alone. `DataLoaderFetcherEmitterTest` keeps 1
  of 6: **it still reads rendered text**, and it stays because it is the only pin of the guard that
  routes a synchronous throw out of a key extraction (no execution case throws there). Replace it with
  an execution-tier case in `graphitron-sakila-example` and delete it.
- `CaptureProjectionPipelineTest` is deleted: every `defects/` document is a capture of a rejected
  schema, and `defects/authored-claim-undecoded.graphqls:36` holds the assembly problem row.
- Deferred: `BrokenSourceStillCapturesPipelineTest`.

## 6. Uncounted routes

`TestSchemaHelper.storeBackedCompileGraph` is gone: its three callers read documents (commit A), so
there is nothing left to count. `InlineCaptures`' count is 61, and the ceiling is 61.

`FACTS.lend` / `lendMixed`: no site in `graphitron`. The others, each with its reason (M =
`graphitron-model/src/test/java/no/sikt/graphitron/model`):

| Site | Reason |
|---|---|
| `graphitron-mcp` `StatusUnfinishedCaptureTest:32` | an unfinished then failed capture; no population graph holds that state |
| M `DocumentStateCaptureTest:337`, M `capture/document/GraphitronEntryStageTest:219` | readings of files edited between readings (the subject) |
| M `TypeBackingPartitionTest:93`, `:167` | several graphs in one mixed-key store, and capture order (the subject) |
| M `capture/FactSchemaGateTest:711`, `:870` | writes under its own graph only; the diagnostics preamble write (the subject) |
| M `capture/WarmStartRefreshTest:179`, `:236`, `:279`, `:385`, `:578` | recaptures, configuration changes, jar changes (the subject) |
| M `capture/code/CodeRecaptureTest:88`, `:149`, `:192`, `:224` | jar bytes changing between readings (the subject); `testing.adoc`'s table lists this class under `CapturedStore`, which looks stale |
| M `diagnostics/DiagnosticFactsTest:82`, `:206`, `:249`, `:294` | writer transcription (the subject) |
| M `diagnostics/DiagnosticFactsTest:149`, `:451` | borderline: they assert a view, which defect documents could claim; `DiagnosticSurfaceTest` covers the entry arms |
| M `rules/FirstReadingInsertTest:59` | the insert path against the staged one (the subject) |
| M `test/FactGraphsTest:227` | `lend` itself |

## 7. Full-build times

`mvn install -Plocal-db -T 1C`, plain `mvn` rather than `mvnd` (two concurrent daemon builds ran this
machine out of memory earlier in the session), each tree with its own local repository, run one at
a time and alternated: trunk, branch, trunk, branch, branch. The branch's first run failed late (the
heap-pin check refused commit F's first form, since fixed) after `graphitron` had finished in 7:03;
the table uses its two passing runs. The isolated test phase is `mvn surefire:test -pl :graphitron`
right after, alternated the same way, timed from the first test class to the summary line.

| Figure | Trunk run 1 / run 2 | Branch run 1 / run 2 |
|---|---|---|
| `graphitron` in the reactor summary | 7:55 / 7:43 | 8:03 / 7:30 |
| `graphitron-model` in the reactor summary | 9:07 / 8:34 | 8:23 / 9:18 |
| Whole build, wall clock | 21:50 / 21:00 | 21:56 / 21:49 |
| `graphitron` test phase alone | 208 s / 244 s | 162 s / 182 s |

The test phase is about 22% shorter and the module's reactor time is not. In the branch's timestamped
run the module spent 3:21 generating every scenario document (`GenerateTestSchemas`), 1:15 compiling
the tests and the generated sources, and 2:37 in surefire; the generation and its compile are most of
the module, they run beside `graphitron-mcp` and `graphitron-lsp` under `-T 1C`, and this branch adds
fifteen scenario documents to both. So moving a schema from an inline capture to a document moves its
cost from the test phase to the generation phase rather than removing it, and on this machine the two
roughly cancel. The whole build is bound by the `graphitron-model` -> `graphitron` -> downstream chain
and moved within the run-to-run noise (about a minute here). What would actually lower the module's
time is fewer generated documents or a cheaper generation step, not fewer captures; the per-class
unique-coverage pass (point 0) is where the next real deletions come from.

## What a reviewer should check

- Each deletion's cover in the commit bodies: `git log --format=%B f918801..HEAD`.
- Commit F: whether counting the generation run is the coverage figure you want. The acceptance in
  point 0 rests on it.
- The kept `DataLoaderFetcherEmitterTest` case and the 9 lines in point 0.
- Fact documents one at a time:
  `mvn test -pl :graphitron-model -Plocal-db -Dtest=FactExpectationTest -Dfacts=<path>`.
