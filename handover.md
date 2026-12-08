# Handover: graphitron-model test suite cost, second round

Branch: `claude/affectionate-archimedes-6m4pxh`, rebased onto trunk `0e7f024`. Nothing was pushed
to `claude/graphitron-rewrite` or `main`. This file and the two commits before it that touch it
(`chore(R876): a handover ...`, `wip(R876): review sends the branch back ...`) are review aids: drop
all three when harvesting.

The review's points are answered by number below. Every figure is from this machine (4 cores,
15 GB), measured on trunk `ad480a0` and on this branch rebased onto it (`2589aad`), with this session's own
local repository. The branch was then rebased onto `95b4af4`, which brought R1228's generator and
roadmap commits, and then onto `0e7f024` (roadmap only); the verification below covers both.

## 0. The goal, and how it is measured

Acceptance, for graphitron-model, before (trunk `ad480a0`) and after (branch `2589aad`):

| Measure | Trunk | Branch | Met? |
|---|---|---|---|
| Line coverage, hand-written code | 83.75% (13856 / 16544) | 83.77% (13859 / 16544) | yes, +3 lines |
| Branch coverage, hand-written code | 67.10% (3272 / 4876) | 67.19% (3276 / 4876) | yes, +4 branches |
| Line coverage, all instrumented classes | 42.66% (27627) | 42.64% (27609) | |
| Branch coverage, all instrumented classes | 44.39% (3867) | 44.43% (3871) | |
| Tests run (surefire) | 1311 | 1302 | yes, -9 |
| of which Java test methods | 711 | 659 | -52 |
| of which fact-document cases (FactExpectationTest) | 600 | 643 | +43 |
| Module time in the full-build reactor summary, run 1 | 9:57 | 10:05 | see below |
| Module time in the full-build reactor summary, run 2 | 10:12 | 9:26 | |
| Summed test-class time inside the module, run 1 / run 2 | 1507 s / 1546 s | 1258 s / 1193 s | |
| FactExpectationTest, run 1 / run 2 | 445 s / 449 s | 455 s / 417 s | |

"Hand-written" excludes the generated jOOQ classes (`no.sikt.graphitron.model.tables*` and the
root `no.sikt.graphitron.model` package), which `-Pcoverage` instruments too. The runs alternated
branch, trunk, branch, trunk, each a full `mvnd install` (branch) or `mvnd verify` (trunk)
`-Plocal-db -T 1C`.

**Coverage.** Not lower. Hand-written code gains 3 lines and 4 branches, all in RunContext, where trunk's own new RunContextTest and this branch's validate-only `forRun` meet. Over every instrumented class, lines fall by 18. All 18 are in generated jOOQ record classes (`no.sikt.graphitron.model.tables.records`), whose accessors the deleted tests' typed fetches happened to call; no hand-written line is lost.

**Test count.** It goes down, 1311 to 1302. The split matters: Java test methods fall by 52, and
fact-document cases rise by 43. A Java test that moves onto a document becomes one
FactExpectationTest case per document, and some conversions needed more than one document,
because a defect document holds exactly one defect (GraphQLSchemaProblemsTest's stages became six
defect documents and two stepped scenarios).

**Module time: down 19 s on average, within noise.** The four runs average 10:04 on trunk and 9:46 on the branch, but the pairs disagree (+8 s, then -46 s), so I do not claim it as met. This is the finding I would act on. The module's time in a
`-T 1C` full build is FactExpectationTest's: the population capture chain runs about 450 s on the
critical path while every other class finishes inside its shadow. Summed class time fell by about
17% (1507 s to 1258 s in run 1), so the Java side is cheaper. But every document a conversion
adds is captured on the critical path: the median document costs about 1 s of capture (point 7),
spread over three shards, so 43 documents add roughly 15 s to the chain that bounds the module.
On this machine the saving off the critical path and the cost on it about cancel: summed class time
fell about 20% in both pairs, and FactExpectationTest itself ran 445 / 449 s on trunk against 455 /
417 s on the branch. **Converting
Java tests to documents does not shorten the module's build until the population chain is
cheaper or wider.** Point 7 has the data for that.

**Per-class unique coverage.** Per point 0.2, a sequential per-class JaCoCo run (an execution
listener that dumps and resets the data at each class boundary) and an analysis of which lines and
branches only one class reaches. 73 classes reach nothing that no other class reaches. A read of
every assertion in those 73 against the documents:

| Verdict | Classes |
|---|---|
| gate (structural: reads the DDL, sources, docs, catalog or build, not behaviour coverage measures) | 36 |
| sole pin (at least one assertion is the only pin of a behaviour) | 30 |
| partial (some assertions duplicate a claim, some are sole pins) | 7 |
| whole duplicate | 0 |

The cheap part of the partial seven is done in `a2f8796`: 10 cases deleted, each with its cover
by file:line in the commit body, and the two pins that only they held (a name-matched step rides
no foreign key; a column with no accessor is still a column) became claims. Left of the partial
seven: VocabularyWalkTest (its `fields[1].path[1]` case needs a document with an order-field path
condition), GraphQLAstEntriesTest's read-twice case (its only other cover,
DocumentStateCaptureTest, is in the same zero-unique list, so they must not go on each other's
strength), and AstEntryIndexTest's two cross-relation properties (every entry position is
indexed), which no claim can state without a where comparing fifteen relations.

Why zero unique coverage rarely meant deletable here: much of the behaviour lives in SQL views,
rule files, DB constraints and the synthesised GraphQLSchema, which JaCoCo does not see; and the
classes still in Java after the conversions are mostly the ones a document cannot state (several
graphs in one store, edits between readings, write counts, FK refusals, rendering of the emitted
schema).

**Other modules.** Point 0's "each module tests its own code" deletions in graphitron, mcp, lsp and
the plugin were done on trunk by other sessions while this branch was out (`e9bf36e`, `9e8c442`,
`0344d83` and others). This branch stays in graphitron-model, plus the two gate recounts below.

## 1. Coverage with JaCoCo

See point 0. Earlier runs, for the record: trunk `f918801` measured 83.73% line / 66.98% branch
(hand-written), and the branch before the review fixes measured 83.61% / 66.86%, 20 lines and 6 branches
under. Every lost line was on the path the deleted TaggedInputsPipelineTest drove:
`GraphitronStore.captured(RunContext)`, `SubjectConfig.of(RunContext)`,
`SchemaRecipe.literalOver` and both arms of `RunContext.declaredOutputCoordinates`. `b7ccf91`
puts them back without a new store: PersistentStoreTest's `forRun`, which already captures with
and without a store home, now opens its store from a validate-only RunContext, and one
store-less RunContextTest case pins the coordinates.

## 2. The claim conversions

Every listed class was converted. Each commit body cites the claim for each deleted assertion and
the negative test for each new claim.

| Class | Commit | What happened |
|---|---|---|
| GraphQLSchemaProblemsTest | `67dc216` | 15 tests to 4. Stages become defect documents (`type-redefined-across-files`, `type-reference-missing`, `federation-version-unsupported`, `imported-directive-declared`, `configured-tag-directive-declared`, `schema-problem-partly-fixed`) and stepped scenarios (`schema-problem-swept`, `rewrite-refusal-swept`). Kept: the parse case on its own store; the write-count case on a lent store; the cross-graph sweep; the two-inputs case. |
| GraphitronTypeAnchorsTest | `2e2e991` | deleted; claims in `table-type-binding`, `scalar-type-binding`, `entry-legality`, `table-repeated-by-extension` |
| GraphitronInputValueEntriesTest | `7ee02b1` | deleted; claims in `entry-family`, `condition-without-method`, `decode-replaced-in-place` |
| ClaimConflictsTest | `bb86058` | 11 tests to 3; claims in `claims-conflict`, `claims-conflict-undecoded`, `authored-claim-undecoded` |
| FieldSetDecodeTest | `231c1ca` | deleted; `federation-key-field-set` |
| ServicePayloadProducerTest | `ff1bb81` | deleted; `service-payload-child-producer` |
| NodeIdExtractionRecaptureTest | `2487f2f` | deleted; `node-id-column-unnamed-after-edit`, a defect document with `@tick` |
| TaggedInputsPipelineTest | `e02aaec` | deleted; `configured-tag-and-note`, a document stating its run configuration |
| DocumentStateCaptureTest edit and remove cases | `bc5a052` | `edit-in-place`, `removed-field-cascade` (`@tick` documents); the write counts stay in Java, read off those documents' readings through `Scenario.load(path).run` |
| LintViolationScopeTest | `b3f6b72` | off SeededStore: `lint-input-object-name-suffix`, `lint-excluded-type`; the cross-graph scope reads a lent store |
| SdlCoordinateCensusTest | `1261d20` | 6 tests to 4; `extension-merge-order`; one case moved to CaptureCorpusIsolationTest |

A different agent then compared every deleted assertion with its replacement. It found four with
no cover, all fixed in `2465a50`: argument-less directives decode nowhere (four `@assertEmpty`
claims in `entry-family`), the `"enrolment"` tag value, the exact ordinal set of Film's three
`@label` applications, and a field-grain conflict's location. Its weaker findings, noted rather
than fixed:

- A bare `@scalarType` passes because the assembly refuses it, a path no real pipeline reaches.
- The name-matched pairing claim is `@assertContains`, not exact, because the relation has no
  graph column.
- The unopened file's AST rows in `edit-in-place` are not claimed row by row.
- The non-null argmapping at the input-value site is held only by GraphitronFieldEntriesTest.

What stayed in Java, and why: write counts (`RelationWrites` on lent stores); a deconfigured
file; a stopped reading; two graphs over one directory; a parse failure (own store); and scope
across graphs, which needs several graphs in one store.

## 3. `FactGraphs.LentGraph.document(...)`

Kept, and counted by InlineCaptures (`826826e`). Each user needs a document captured beside
something the population's graph of it cannot give:

| Test | Why the population's graph will not do |
|---|---|
| CatalogMembershipDropTest | the same document under a second catalog, then the swap |
| CodeReferenceClasspathScopeTest | one document under two classpaths in one store |
| RecordClassCatalogScopeTest | two catalogs in one store |
| NodeGraphScopeTest, FieldGraphScopeTest | several graphs and catalogs in one store, the subject being that they stay apart |
| CatalogSecondWalkTest | a recapture of the same graph |
| OccurrenceSourceConstraintTest | writes a refused row into the store, which the population must never see |
| ClaimConflictsTest, GraphQLSchemaProblemsTest | sibling graphs in one store |

WriteTimesTest is no longer a user: it reads the population's graph of `minted-element-sweep` (`8a5a6f1`).

## 4. Every route counted

`826826e` makes InlineCaptures count the `FactDocuments` fixture; the arms `ownStoreOfDocument`,
`captureDocument`, `captureInline` and `writeGraph`; `LentGraph.document`; and hand-driven
gatherers (a file calling `ModelCapture.writeGraph` counts each `ThreadConfinedStore.run` body
beyond its writeGraph calls). `captureFolder` is not counted: it is the sanctioned route a stepped
scenario takes.

| Gate | Before this round | Recount | After the conversions |
|---|---|---|---|
| graphitron-model InlineCaptureGateTest | 72 | 140 | 118 (`90b4d0b`), then 112 (`a2f8796`) |
| graphitron-model SeedingDissolutionGateTest | 16 | 16 | 13 (`90b4d0b`) |
| graphitron-mcp InlineCaptureGateTest | 29 | 30 | trunk lowered it to 12; the recount after the rebase is 14 (`5020b04`) |
| graphitron-lsp InlineCaptureGateTest | (trunk) 20 | 24 (`5020b04`) | |

The mcp and lsp increases are trunk's own sites (CatalogCorpusTest's two `captureDocument` calls;
CompletionStoreWiringTest, StoreAccessTest and LentSchema's `captureInline`), which the wider count
now sees. None was added on this branch.

## 5. WriteTimesTest and RecordClassCatalogScopeTest

WriteTimesTest got slower because its lend queued on the pool store the population's captures
were using. It now reads the population's own graph of `minted-element-sweep` (`8a5a6f1`), with no
capture of its own. RecordClassCatalogScopeTest has the same shape as before, one cold mixed store
either way; the difference was contention, and its time is that one cold boot.

## 6. routine-carrier-hop's detail

`fb273d8` claims it in `graphitron_defect_detail`: two `@expectEquals`, one per carrier at part 0.
The part holds a comma, so the detail text is matched in `where`. Negative-tested: `rental_idx`
gives NOT_PRODUCED.

## 7. FactExpectationTest, the capture chain

A sequential run of FactExpectationTest on the branch before the last fixes (539 documents, no coverage agent, one store
per key turn) gave each document's case time, which is its capture plus its claims.

Distribution: total 619 s; median 0.96 s; p90 1.76 s; p99 4.1 s; max 14.9 s.

| Case time | Documents |
|---|---|
| under 0.5 s | 5 |
| 0.5 to 1 s | 292 |
| 1 to 2 s | 204 |
| 2 to 5 s | 36 |
| 5 s and over | 2 |

Top 30 (seconds, document, classpath fixture and shard). The first document of a store's turn
carries that store's boot, which is most of the 14.9 s; the documents on a classpath fixture of
their own carry a cold store each.

| s | Document | Store key |
|---|---|---|
| 14.92 | defects/argmapping-key-column-unresolved | corpus, shard 0 |
| 6.20 | defects/catalog-isolation-bare | corpus, shard 0 |
| 4.85 | scenarios/code-reference-copied-entry | service-copy, shard 0 |
| 4.63 | defects/class-supertype-not-read | corpus-jooq-inherited, shard 1 |
| 4.16 | scenarios/session-handle-transitive | corpus-jooq-inherited, shard 1 |
| 4.11 | scenarios/code-record-shadowed | record-shadowed, shard 0 |
| 3.98 | defects/argmapping-projection-defect | corpus, shard 2 |
| 3.82 | defects/classpath-order-code-reference | corpus-and-library-named, shard 1 |
| 3.78 | defects/entry-defect-write-rules | corpus, shard 1 |
| 3.74 | defects/type-backing-partition-library-named | library-named, shard 0 |
| 3.67 | defects/column-match-claim-own-catalog | corpus, shard 2 |
| 3.60 | scenarios/default-order | corpus, shard 1 |
| 3.52 | defects/type-backing-partition-library-nameless | library-nameless, shard 1 |
| 3.44 | defects/argmapping-landing | corpus, shard 0 |
| 3.40 | scenarios/result-handed-record | corpus-catalog-inherited, shard 1 |
| 3.02 | scenarios/tenant-slots | corpus, shard 2 |
| 3.00 | defects/generated-scalar-component | corpus, shard 0 |
| 2.97 | scenarios/producer-kinds | corpus, shard 0 |
| 2.93 | defects/no-key-from-parent | corpus-and-library-named, shard 2 |
| 2.93 | defects/result-shapes-other-catalog-record | corpus, shard 2 |
| 2.71 | scenarios/voucher-accept-key-fields | corpus, shard 1 |
| 2.59 | defects/field-path-entry | corpus, shard 1 |
| 2.52 | scenarios/federation-key-inferred-bare | corpus, shard 2 |
| 2.52 | scenarios/outbox-configuration-none | corpus, shard 1 |
| 2.50 | scenarios/path-need-sweep | corpus, shard 1 |
| 2.48 | scenarios/synthesized-node-type-id | corpus, shard 0 |
| 2.47 | defects/authored-claim-decoded | corpus, shard 0 |
| 2.41 | defects/definition-repeated-within-a-document | corpus, shard 2 |
| 2.37 | scenarios/node-id-decode-reach-navigations | corpus, shard 0 |
| 2.33 | undecided/node-key-columns | corpus, shard 0 |

Documents per store key (catalog package, classpath fixture, shard):

| Documents | Catalog | Classpath | Shard |
|---|---|---|---|
| 177 | test.jooq | corpus | 2 |
| 176 | test.jooq | corpus | 0 |
| 169 | test.jooq | corpus | 1 |
| 3 | test.jooq | corpus-and-library-named | 0, 1, 2 (one each) |
| 2 | test.jooq | corpus-jooq-inherited | 1 |
| 2 | singleschemafixture | corpus | 2 |
| 5 | none | corpus | 0, 1, 2 |
| 1 each | test.jooq | service-copy, record-shadowed, library-named, library-nameless | |
| 1 | none | corpus-catalog-inherited | 1 |

So 522 of 539 documents share three stores, one per shard, and 17 documents hold 13 small stores.
The chain is three shards of about 170 one-second captures. Its levers: the per-document capture
cost (median 1 s), and the shard count against the cores (3 on a 4-core machine).

Subset claims: 66 pairs where one document's claims are a syntactic subset of another's, comparing
each claim's relation, where and rows as written. Read for duplicates, none is one: in every pair
the two documents differ in their input, so the shared claim is the same answer to two different
examples. Examples:
- `federation-key-not-the-opt-in` and `federation-key-unlinked` claim identical rows over different
  graphs (a link to another spec, against no link at all).
- `warning-excluded` is a subset of `warning-disabled`.
- `node-type-directive-namespaced` is a subset of `node-type-directive`.
- `voucher-accept-subtree`'s single claim recurs in twelve documents.
- Of this round's: `federation-authored-tag` is a subset of `federation-authored-tag-configured` by
  design (CaptureCorpusIsolationTest compares the two readings); and `type-reference-missing` against
  `schema-problem-swept`'s first step (the former pins that five reaches are one problem).

## 8. Roadmap prose

`68c614e`, `chore(R1131)`: `roadmap/clean-build-under-five-minutes.md` names CatalogSecondWalkTest
instead of the two classes it replaced.

## Verification

`mvnd install -Plocal-db -T 1C` on `d29bf3b` (this branch on trunk `95b4af4`): BUILD SUCCESS, every
module green, including the graphitron module's generation of the new scenarios. The same build
passed twice on `2589aad` (both branch timing runs) before trunk brought R1228's generator commits,
which is why it was run again. The last rebase, onto `0e7f024`, brought one roadmap-only commit
touching the same item file as `chore(R1131)` here; `mvnd verify -pl roadmap-tool,docs` passes on
the result, and the two full builds cover everything else. The branch is pushed; trunk is
untouched.
