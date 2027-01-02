---
id: R1131
title: "A clean build runs in under five minutes"
status: In Progress
bucket: dx
priority: 5
theme: tooling
depends-on: [tests-read-shared-fact-stores]
created: 2026-10-30
last-updated: 2026-12-31
---

# A clean build runs in under five minutes

## Goal

The verification build, a clean `mvn install` of the whole reactor, finishes in under five minutes
on the workstation it is run on, an 8-core, 16-thread Intel Core i9-9880H with 32 GB of memory, with
the machine to itself and every test and gate it runs today. On 2026-11-11 it took 33:56.

Two milestones come first (Alf, 2026-11-15): the whole build back to 20 minutes before the walk
dissolves, and 5 to 10 minutes after. Performance is the project's first priority until the first is
met; feature work waits for it.

What changes is the working day of everyone on the project, agents included:
- a contributor or an agent session verifies a change in the time it takes to read the diff;
- several sessions can verify on one machine without queueing for it;
- a change to the model is no longer a 35-minute commitment.

Nothing is dropped to get there: no test tier, gate or fixture is removed or skipped. A test retires
only when what it tests retires, as the comparisons against the classification walk do when R876
removes the walk.

## Why the plan is rewritten

The first plan (2026-10-30, at `fab5e9eb6e` and before) tuned a build that was 23 minutes long. It
took the build to about 20 minutes on a 4-core machine. Meanwhile the store grew: the per-depth
occurrence loop landed 2026-11-04 to 11-08, and the build went to 34 minutes.

What the first plan landed and measured, and what still holds:
1. **The statement cache.** It is sized by what the caller does with the store (`StoreUse`):
   `LONG_LIVED` holds a capture's statements, saving 23% on `FactExpectationTest`. `ONE_CAPTURE`
   holds one depth's statements; it went from 8 to 64 in `300edfb296` and saves about 9% of
   `graphitron`'s test CPU. Readers end in a commit, so a reader's cache survives.
2. **The `{@link}` gate moved into javac,** which took 121 s off the model's clean build.
3. **The corpus is captured once per JVM,** and its `@Isolated` tail is gone: 44 s.
4. **The test pools are capped at their parallelism** (`max-pool-size=4`): 56 to 146 s per module
   on a 4-core machine.

Closed on measurement: splitting `FactExpectationTest` (the noise was larger than the effect) and
booting test stores from a template (re-opening a copy costs more than a boot).

Not done: parallel modules, and taking the slow suites off the critical path.

The rewrite starts from a new measurement on the workstation:
`roadmap/audits/2026-11-11-the-clean-build-measured-on-the-workstation.md`. It changes three
things about the plan:
- **Parallelism has a floor.** The build burns 9,711 CPU-seconds, so even perfect use of 16 threads
  leaves about 16 minutes. The work has to shrink by about two thirds.
- **The work is H2 planning.** It is not executing queries or running our code. In `graphitron`'s
  test JVM, 66% of samples are H2 planning (52% exhaustive join-order search, 34% re-planning nested
  views for each candidate order), 9% parsing and 14% executing. Our own code's self time is under
  1%. The model's split is the same shape.
- **The planning is paid per capture, and captures repeat.** About 1,000 captures run in one build.
  The roughly 100 scenario fact documents are captured at least three times. The cache saves a
  statement within one store, but every new store plans everything again.

## What was measured, 2026-11-11

From the audit, on trunk `8d34bcd6a3`, sequential, `BUILD SUCCESS`, 33:56:

| | |
|---|---|
| total CPU | 9,711 CPU-s; on average 4.76 of 16 threads busy, so 70% idle |
| `graphitron` module | 1,097 s wall, 4,663 CPU-s (tests 814 s; `generate-test-schemas` 255 s on 1.7 cores) |
| `graphitron-model` | 303 s, 1,853 CPU-s |
| sakila-example / LSP / plugin / MCP | 194 / 172 / 138 / 49 s |
| critical path | fixtures, sakila-db, model, graphitron, plugin, sakila-example: 1,759 s |
| serial tails under 2 cores | 480 s: `generate-test-schemas` 230, `EmittedRegistryAgreementTest` 160 (one method, 302 s in all), `GeneratorDeterminismTest` 40, the rest small |
| inside `graphitron`'s test JVM | H2 planning 65.8%, parsing 9.1%, executing 13.5%; GC 22% of the fork's CPU; heap at its 6 GB ceiling |
| planning by stage | `PathNeeds.write` 20% of samples, `OccurrenceSources.write` 7%, `OccurrenceProducers` 4%, `TypeBackings` 4%, `EntryDefects` 4%, `OccurrenceConditions` 3% |
| captures per build | at least 695 in `graphitron`'s tests, 210 in LSP, 92 in `generate-test-schemas`, 36 in MCP; 1,256 inline capture sites in `graphitron`'s tests |

### Re-measured at `7737fe1f`, 2026-11-12

`audits/2026-11-12-the-clean-build-re-measured-at-7737fe1f.md` repeats the recorded build after 117
more commits, on the 4-core agent sandbox, with every fork recorded for the first time (B6): 36:45
wall, 6,745 CPU-s, 3.06 of 4 cores busy. Against the earlier build on the same box, CPU is 6% lower
and `graphitron` is flat (3,554 CPU-s, 53% of the build, 73% of its Java CPU in H2 preparation, 26%
of it through `TestSchemaHelper`). Whole-build numbers from the two machines are not comparable;
the CPU split is.

### Re-measured on the workstation, 2026-11-16

Quiet machine, one build at a time, recorded with the `build-profile` settings and compared module
by module with the 2026-11-11 recording. The 40 to 70 minute builds of 2026-11-15 were builds running
beside each other, not a regression.

| module, seconds | 11-11 | 11-15 trunk | 11-16, after the call-scoped fit |
|---|---|---|---|
| `graphitron-model` | 303 | 663 | 630 |
| `graphitron` | 1,097 | 491 | 456 |
| LSP | 172 | 209 | 219 |
| sakila-example | 194 | 293 | 187 |
| whole build | 2,039 | 1,962 | 1,797 (29:58) |

Most of the model's growth is tests moved in from `graphitron` on 11-14; the two together got faster.
One regression was found and fixed: a capture wrote about 208,000 parameter-fit rows for every
method on the classpath, about 6 s per capture, until the fit was held per graph for the methods a
call names.

Inside `graphitron-model`'s tests (counted run, 47 classes opening 335 stores):
- **Preparing statements is 1,383 s of about 2,100 class-seconds.** Store opening is 161 s.
- **`graphitron_type_backing_rule` is 543 s of it,** prepared 842 times. Its first prepare in any
  database, empty or full, takes about 1 s, against a few milliseconds for other rule views: it is the
  only rule sampled that is `WITH RECURSIVE`.
- **57 classes open stores of their own,** 65% of the fork's samples; about 20% are classes the
  store-fixture guard exempts, and their cost is the fixed price of a fresh store's first capture,
  not the size of what they capture.
- **The live heap is 2.0 to 2.6 GB, half of it compiled plans;** the 5 GB ceiling is reached by
  churn, about 476 GB allocated per run, mostly planning and store creation. No store is held after
  its class ends.
- **H2 caches the upserts the stages write** (`MergeUsing` is cacheable); the cost is the first
  prepare in each fresh store, and re-preparing where a cache evicts.
- **Eight test threads instead of four saved 45 s of 649,** paid for with three times the garbage
  collection; not taken (B5).

### Re-measured at `3c49c83b`, 2026-12-22

One recorded `mvn clean install -Plocal-db -T 1C` on the 4-core, 15 GB sandbox, JFR in the Maven JVM
and every fork, the store cost report on, nothing else running: 27:36, green, 5,647 CPU-s, 3.41 of 4
cores busy. Beside it, two CI logs on 4 vCPUs (17:26 at `25ca48ee`, 21:49 at `75988479`), 24 green
trunk runs of CI's reactor step (16:37 at best, 21:52 at the median, 29:25 at worst), and one
`mvnd` build on a contributor's workstation of about 14 cores (inferred from mvnd's concurrency
figure) at 15:40.

- **The build is one chain on every machine.** sakila-db, graphitron-model, `graphitron`, the plugin
  and sakila-example sum to the wall clock within seconds in all four builds. Fourteen cores buy 6%
  over CI's best run on four.
- **Where the chain's time is,** in seconds:

  | goal | CI, 17:26 | sandbox, 27:36 |
  |---|---|---|
  | graphitron-model's tests | 321 | 547 |
  | `generate-test-schemas` | 212 | 251 |
  | `graphitron`'s tests | 145 | 220 |
  | `graphitron`'s test compile | 45 | 75 |
  | the plugin's tests and invoker | 89 | 154 |
  | sakila-example's 13 `graphitron:generate` | 66 | 127 |
  | sakila-example's tests | 45 | 73 |

- **`generate-test-schemas` pays for its neighbours.** Alone on the sandbox it takes 113 s, 425 CPU-s,
  against 251 s in the reactor, where LSP's, MCP's and roadmap-tool's tests start with it. It
  generates 252 scenarios, and about 60% of its samples are captures.
- **The documents grow.** `facts/scenarios` held 212 files on 2026-12-01 and 311 on 2026-12-22, all of
  `facts` 546 and 773.
- **Captures in the test JVMs:** graphitron-model 913 (118 boots), `graphitron` 236 (8), LSP 84 (25),
  MCP 40 (16).
- **CPU by owner,** as shares of each JVM's samples: H2 parsing, planning, executing and analysing is
  80% in graphitron-model, 63% in `graphitron`, 82% in LSP and 68% in `generate-test-schemas`; jOOQ is
  13 to 24%, and our own code under 6%.
- **What removing an edge is worth,** from a critical-path model over the poms' edges and each log's
  goal times, which gives both CI walls within seconds. They are ceilings: contention is ignored.

  | | CI, 17:26 | CI, 21:49 | sandbox, 27:36 |
  |---|---|---|---|
  | graphitron-model's tests off the chain | 12.1 min | 15.4 | 18.4 |
  | and `graphitron`'s | 9.6 | 12.3 | 14.8 |

  On four cores the ceiling is out of reach: 15% of the sandbox build's core-seconds were idle, so
  about four minutes is the most any scheduling change can win there.
- **Recording note.** `JDK_JAVA_OPTIONS` no longer reaches `generate-test-schemas` (B6): its execution
  sets the variable from `graphitron.generate.agent` for the coverage agent. Pass the recording flag as
  `-Dgraphitron.generate.agent=...` to record it.

### Compared over 228 CI builds, 2026-12-31

Alf asked why a full build took 41:34 on the 4-core sandbox (`-T 1C`, green, no other build running),
where the recorded one above took 27:36. Read from the logs of 228 green trunk builds of 2026-12-09
to 12-31, all of them from 12-26 on and every fourth before. The runners differ by a factor of two
within a day, so each module's time is divided by graphitron-sakila-db's in the same build, whose
work is close to unchanged and whose time follows the sum of the modules' with a correlation of 0.95.

- **The build is about 20% heavier than on 12-10 to 12-14,** and about half of that came after 12-27.
  CI's reactor step went from about 20 to 30 minutes at the median in the same time; the rest, about
  25%, is slower runners. Three trunk builds of 12-31, with little between them, took 24:35
  (`3d28058`), 30:00 (`678bfcb`) and 36:07 (`a2276ad`).
- **Per module, adjusted, 12-10 to 12-14 against 12-31:** graphitron-model +37%, `graphitron` +25%,
  sakila-example +16%, MCP +15%, LSP and roadmap-tool +13%, the plugin 0%. graphitron-model and
  `graphitron`, one after the other, were 30 of the sandbox's 41 minutes.
- **The classes that grew,** in adjusted seconds of class time, 12-25 to 12-27 against 12-30 22:00 UTC
  and after. Four classes run at once, so these say where to look and not what removing one saves;
  none is priced by removal.

  | class | before | after | what becomes of it |
  |---|---|---|---|
  | `ProjectionWalkAgreementTest` | new | 71 | R1228 deletes it with the projection's swap, its next landing |
  | `HeldReadQueryTest` | new | 49 | stays; R1228 looks at sharing a capture |
  | `CallParameterFillPinTest` | 29 | 56 | goes with the walk, as `ProducerFillPinTest` does; 21 to 83 from build to build |
  | `EmissionCensusTest` | 62 | 74 | stays |
  | `FactExpectationTest` | 241 | 304 | waits until the walk is gone, Alf 2026-12-31 as the R1228 planning session reports it (step 44) |
  | `GenerateAgainTest` | new | | a third shorter, step 50 |

- **`FactExpectationTest` grew by more than its documents** after 12-27: 821 tests then, 926 on 12-31,
  so 13% more tests and 26% more time.
- **Not shown:** whether a capture has become dearer. The median class above 5 s grew 4% after 12-27,
  which would fit; nothing was profiled.

## Work queue

The steps below, from either track or from R876, in the order their measured effect puts them.
Whoever works this item takes the top open step, prices it before it lands, and re-ranks the queue
from the next recording.

graphitron and graphitron-model are throughput-bound, so moving work around does not pay; only
removing it does. Two trials on 2026-11-17 say so. Warming the population on threads of its own cut
the time model's classes waited from 393 to 179 s and left the module's wall where it was, and
splitting `EmittedRegistryAgreementTest` into concurrent tests took `graphitron` from 7:36 to 7:16,
inside the noise, each comparison slowing about threefold. A step that schedules, splits or
parallelises a module's tests is priced against that before it is tried.

1. **`graphitron_type_backing_rule` stops recursing.** Done: the closure is a stage stepping one
   hop a round, and its first compile fell from about 1,000 ms to about 11 ms.
2. **The thread store's clear keeps its thread's statements.** Measured 2026-11-16 by binning every
   prepare of the model suite by what H2's session held before it (826 s of prepare time summed over
   forks): a re-prepare after a wipe costs 1.0 ms and builds almost no view index, but
   `ThreadConfinedStore`'s clear toggled `SET REFERENTIAL_INTEGRITY`, which empties every session's
   statement cache, so its 354 clears threw away about 1,250 statements each: 442 thousand
   re-prepares and 443 s, 54% of the total. The clear without a setting deletes in foreign-key order
   instead: the suite's prepare time fell from 827 s to 389 s, and the delete costs back about 45 s
   of it, 137 ms a clear against the truncate's 4 ms, all of it the rows a case wrote, since clearing
   only the tables holding rows changed nothing.
3. **The thread store goes: its borrowers move onto the population's pool, to fact documents, or
   to a store of their own** (A2a, R1160's migration). The clear exists only because a thread's
   cases share one store. What replaces it is the population: a test's inline schema becomes a fact
   document the population captures (testing.adoc § "Keep a store of your own only for a reason",
   Alf 2026-11-14, which deprecates inline SDL and so `FactGraphs.Reader.readInline` with it, a
   waypoint at most). No per-thread store that stops clearing is built beside it.
   Recounted 2026-11-16 by a reading of every class that borrows the thread store: 94 classes, 45
   reading only their own graph, 15 only relations no capture changes, 17 reading a graph-keyed
   relation without a graph filter, and 17 writing or asserting what the whole store shares.
   `graphitron` borrows it no longer. In this order:
   1. **The 17 unscoped classes read only their own graph.** Done: each case captures under a graph
      named for it and every read filters to it, proven with the clear switched off.
   2. **The 17 store-wide classes**, by what they are about:
      - what a schema captures goes to a fact document: graph-keyed rows as `@expectEquals`,
        rows the store shares (`sql_`, `federation_version_`) as `@assertContains` or
        `@assertAbsent`, and a count over the whole store as the rows it means
        (`CatalogSecondWalkTest`, which replaced the enum-binding and node-metadata capture
        tests by reading `scenarios/catalog-node-metadata` twice into one lent store,
        `CaptureCorpusIsolationTest` with
        `EntryFamilyFixture` becoming a two-file document where the pass writes what its
        hand-run writers do, `CapturedStoreTest`'s remaining claims, and
        `RejectionSeverityCoverageTest`);
      - what a store does keeps a store of its own, its schema from a document, under R1160's
        "What keeps a store of its own": writes, locks, lifecycle and cost
        (`FederationCaptureTest`, `SourceStampTest`, `StaleModuleTest`,
        `DiagnosticsStatementCountTest`, `SurfaceScanCountTest`, `StoreBootCountTest`,
        `GraphitronMcpServerTest`'s cross-graph status);
      - `ThreadConfinedStoreTest` goes with its subject; the boot budget it pinned is
        `FactStores`', stated per module as `graphitron.test.bootBudget` and checked at every boot.
      Five LSP classes (`FieldCompletionsTest`, `SourceCadenceHoverAndDefinitionTest`,
      `TableCompletionsTest`, `TextDocumentServiceTest`, `DeclTargetTest`) meet other cases'
      `java_` declarations because the readers of that family key on the class name alone, which is
      R876's "A source declaration is read through the graph's own source roots"; until it is done
      they hold a store of their own.
   3. **The borrowers move, and the thread store and every borrowing arm go.** R1160's migration,
      worked under its node; this item ranks the order by cost. About 107 sites in
      30 files call `ThreadConfinedStore.run`, 81 in 13 call `withSeededStore`, and `CapturedStore`'s
      borrowing arms and the LSP and MCP `StoreFixture` case arms have about 230 more. A case that
      captures inline SDL once and reads it becomes a fact document, its assertions claims where a
      claim can state them and a read of the document's graph where one cannot; one that reads
      twice, or drives a gatherer by hand to pin what a second reading sweeps, becomes a scenario
      document with its readings; one that
      writes the store keeps a store of its own. The arms that capture under the one default name
      are removed rather than given a name, and `CapturedStore.GRAPH` stays only on the arms that
      own their store. `SeededStore` dissolves with its callers, under `SeedingDissolutionGateTest`,
      ending at R876's "`SeededStore` is deleted". `SeededStore.derive` empties four `graphitron_`
      relations whole and recomputes every graph, so a seeded case shares a store only once it no
      longer needs the derive, or the derive is scoped to its graph.
      Only a class whose subject is stored rows becomes documents; one whose subject is something
      else waits for what it tests. Three are left unconverted on that rule:
      `ReferenceForParticipantDefectsTest` tests a store-side check that refuses in Java, and goes
      with R876's "Each node-id rule is an entry defect", whose codes its cases become;
      `NameMatchedKeyPairTest` retires with R876's "`sql_name_matched_key_column` is gone"; and
      `ClassificationDomainTest` with the `intent_` family it tests. `ClaimConflictsTest` keeps its
      subject, the build report's messages over stored claim defects, and reads the claim documents'
      graphs rather than capturing inline.
   4. **The classes with fresh stores of their own.** Prepares on a session that never saw the
      statement cost 278 s (2.2 ms each, where the view indexes are built), heaviest in
      `WarmStartRefreshTest` 58 s, `PersistentStoreTest` 36 s, `FactSchemaGateTest` 20 s,
      `StoreNodeTablesTest` 12 s and `SourceGraphScopingTest` 10 s, besides the population's own
      39 s. Each takes its schema from a document and keeps the store only where its subject is the
      store.
4. **H2's view-index cache of 64** (A5). Measured: it is what repeats the type-backing compile, and
   step 1 removes that cost; no other rule view costs more than a few milliseconds to compile again.
   Nothing to change unless the re-measure after step 1 shows another view paying it.
5. **A fresh store opens cheaply** (A6). Set aside 2026-11-17, priced under A6: about 4 s of class
   time at today's 142 boots.
6. **A test's catalog is read once** (A7). The catalog skip needs the catalog's classpath entry, and
   tests pass none, so every capture re-reads it.
7. **Planning per statement** (Track C: R876's view nodes and per-depth nodes), by `prepare_ms` on a
   cold capture.
8. **Track B**, priced after the above, since it divides what is left. B1 and B4 are done; B2 was tried
   and set aside. For `graphitron`'s chain A3 comes first: `generate-test-schemas` is 151 s of it under
   `-T 1C`, and only removing its captures shortens it.
9. **A test hands its run the classified classpath.** Done 2026-11-17. The two method-graph oracles
   built their `RunContext` from the test classpath's paths, which reads every entry as the
   project's own, so each capture read every jar on it whole: 25,862 classes and 151,409 methods,
   about 44 s per `graphitron` JVM, one oracle paying and the other waiting (76 and 65 s in the
   build). Handed the classified list instead, they run alone in 17 and 18 s against 48.5 and
   51.8 s. Production was never affected: sis's capture store holds no class from its 42 transitive
   dependencies.
10. **The long own-work classes start first.** Done 2026-11-17. graphitron-model's four workers were
    busy for 340 of a 402 s test phase, three long classes that wait on no population starting in its
    last 80 s and running nearly alone. `@Order` on the five such classes, and the orderer named in the
    module's `junit-platform.properties`, put the phase at 382 and 375 s against 392 and 396 s by
    default in interleaved pairs, the module at 460.2 and 454.0 s against 468.2 and 474.9 s.
11. **The slow model classes hold only claims nothing else holds, more cheaply.** Done 2026-11-17, by
    a case-by-case reading of `FactSchemaGateTest`, `PersistentStoreTest`, `CodeCaptureTest` and
    `WarmStartRefreshTest` for coverage elsewhere, claims the assertions do not hold, and cheaper
    forms. Read-only fixture claims became per-graph claims over the fact documents in
    `CapturedGraphInvariantsTest`; duplicate and vacuous cases went; cases that captured only to have
    rows seed one; read-only cases share one capture per fixture; a stage's scoping is held by one
    sibling snapshot over populated stages. Two claims over the documents turned up what one fixture
    could not: an undeclared directive is a refusal its graph records, and a link's imports are told
    apart by name. The model's suite went from 468 to 410 s, its class time from 1,536 to 1,309 s.
    `GraphCountGrowthGateTest` was replaced by a plan check, Alf's ruling: see step 13.
12. **Unmeasured candidates from a code reading of one capture,** each to be measured before it is
   ranked: a stage that runs with no input for the schema. The two `ANALYZE`s are step 14's.

   **Counted 2026-12-26, and worth taking up.** Read from `store_graph_write` after one cold capture
   of `ScaledSchemaFixture` at 4 and at 40 units, each in a new file-backed store, on `cfc0ded`. The
   sandbox was building at the time, so the counts are exact and the milliseconds are not.

   | | 4 units | 40 units |
   |---|---|---|
   | statements that write | 2,543 | 2,543 |
   | of them, for relations no row was written to | 1,483, over 310 of 441 relations | the same |
   | preparing and running all of them | 3,531 ms | 4,086 ms |
   | for the relations with no row | 1,421 ms | 1,120 ms |

   So a capture runs the same statements whatever the schema holds, and 58% of them write nothing.
   The last line is a ceiling, not a saving: a relation that took no row may still have had old rows
   to sweep, and finding out that a stage has no input costs a statement too. Next is one family
   whose input is plainly absent, a directive the schema never applies, skipped on one check for the
   whole family and priced both cold and on a recapture that removes the last use of it.
   R1305 (`a-capture-skips-stages-with-no-input`) spiked it the same day: correct, and worth 0 to 6% of
   this build's steps, so not taken up; its numbers are there.
13. **A plan check replaces the growth gate.** Done 2026-11-18 (1d1597c077).
    `GraphKeyedScanGateTest` plans every statement the documents' captures ran with `EXPLAIN ANALYZE`
    and the binds it first ran with, each rolled back, and reads each table reference within its own
    query block: a full scan of a graph-keyed table, of the table or of an index walked whole, is a
    finding unless its block narrows that reference's `graph_name` by `=` or `IN`. A statement that
    meets a key in the warm store has its read lifted out (an insert's `SELECT`, a merge's source, a
    delete's `WHERE`). On the merged tree: 956 statements planned, 40 lifted, 2 explained bare, no
    finding, 12 filtered full scans. Bare `EXPLAIN` was ruled out first: H2 optimises a view per set of
    index conditions when it runs, and reading by alias text was ambiguous in one plan in five where
    the per-block reading is in one in a hundred. The recording the gate reads is always on; the model
    module took 7:00 against 7:06 in the build before it.
14. **An unchanged reading costs only its checks** (A3's precondition, and the dev loop's). Measured
    2026-11-17 on `generate-test-schemas`' 143 scenarios, each captured cold and then again unchanged
    under one graph name: the warm capture cost 0.73 of the cold one.
    - The two `ANALYZE`s are skipped when every gatherer vouches its reading unchanged, the
      configuration given a vouch of its own (`store_graph.configuration_stamp`). Done 2026-11-17
      (a0cdf2b573): warm 0.73 to 0.51 of cold. H2 keeps column selectivity across a reopen.
    - A catalog left alone re-derives neither its spellings nor its name-matched keys. Done 2026-11-18
      (061ad67af0): about 1.0 s over the 143 warm captures.
    - A snapshot's store stamp is a hash of graphitron-model's code (R876), so a reused store is never
      one older code derived; the precondition for the next step.
    - Tier 1, open: a reading every gatherer vouches unchanged, whose previous capture completed,
      skips graphitron's anchor phase and the derivation, and does not move
      `store_graph.last_captured`, which keeps naming the reading whose marks the rows carry.
    - Tier 2, parked: a stage skipped because its inputs did not change. Its readers select the
      current reading's rows by mark, so a skipped stage would hand a running one nothing; priced on a
      one-document edit before any writer changes, and what a mark means is Alf's and Filip's.
    - For later: a warm sweep delete is now and then 100 to 1,000 times its cold cost
      (`GRAPHITRON_OCCURRENCE_SORT_KEY_COLUMN` 2.45 s against 2 ms, `SQL_COLUMN_SPELLING` 3.0 s against
      0.43 s), with and without the `ANALYZE`s. One look with the store-performance skill.
15. **The population's stores are held in memory.** Done 2026-11-19. On disk they cost more and
    saved nothing. Recorded interleaved pairs of graphitron-model and graphitron on 2df1c2027, JFR in
    every fork, the backing the only difference: the model fork's CPU 1,679 s on disk against 1,286 s
    in memory, graphitron's 1,150 s against 705 s, wall 1,045 s against 784 s, and the peak heap after
    GC the same (4,861 against 4,859 MB, 3,229 against 3,244 MB). File I/O was 31.6% of graphitron's
    samples on disk and 0.8% in memory: H2 reading pages back through its small default page cache,
    and serializing a rewritten page for every one a capture changed.
    - Measured with H2's own instruments: a 40-graph store dumped with `SCRIPT TO`, loaded with
      `RUNSCRIPT` into an in-memory store, a file store and a file store with a 1 GB page cache, and
      the same captures timed under `QUERY_STATISTICS` and `org.h2.util.Profiler` at depth 256. The
      default file store read 178 MB back to capture a few; with the large cache it read nothing, and
      its appended writes (chunks 40% live) still cost 11 to 17%. Manual `ANALYZE` was 80% of the
      file store's extra statement time and about a third of a capture's work even in memory.
    - Tried and set aside: letting H2 analyse itself (no `ANALYZE_AUTO=0`, no manual `ANALYZE`). It
      removes the `ANALYZE`s, 5.2% of the model fork's samples and 11.6% of graphitron's, but the plans
      it makes without statistics cost as much again: the model fork 1,256 s against 1,241 s,
      graphitron 648 s against 658 s, within the noise. `RulePlanGateTest` caught three rules probing
      by `graph_name` alone (`graphitron_argmapping_step_head_rule` and `_next_rule` over
      `graphitron_occurrence`, `graphitron_join_path_step_rule` over `sql_table`), where the indexes
      they need exist but go unpicked without statistics.
16. **A capture analyses only the tables it wrote** (Alf 2026-11-19: we know what changes, so analyse
    with precision). Done 2026-11-19. `WriteTimes` keeps the tables a statement changed a row of, and
    the capture analyses each with `ANALYZE TABLE`; a created store analyses the rows it seeded. Fork
    CPU against the whole-store pass in interleaved pairs: the model 1,286 against 1,301 s (pair 0:
    1,242 against 1,280 s), graphitron 668 against 716 s (669 against 700 s). It also keeps
    `GraphPartition`'s declaration, which a whole-store `ANALYZE` reset on every empty table.
    `audits/2026-11-19-what-h2-spends-a-capture-on.md` holds the research; the engine facts are in the
    `store-performance` skill.
17. **The cold planning of the widest rules.** Open. In a fresh store the 29 entry-defect rules cost
    515 ms to plan, 400 of it three of them: `occurrence-producers`, `occurrence-depth-defects` and
    `occurrence-builds`, unions whose arms join many inputs per query block. Rewriting the stage's
    `MERGE` as `INSERT ... SELECT` was measured and buys nothing. `ViewComplexityTest` now ranks every
    view and arm statically on every model build (`target/view-complexity/`), and picked those three.
    Their arms are bisected cold (the audit, § "The three rules, arm by arm"): in each, a few arms
    joining seven inputs with correlated guards carry most of the cost, and they are handed to R876's
    node "No view reads a view, and every rule view is simple" with the two levers. The report's weight
    now follows H2's own search bound and counts each block's conditions (the audit, § "The weight,
    corrected against the arms"): Spearman over the measured arms 0.69 to 0.82, over the rules 0.92 to
    0.87. Next here: a first gate over the report, once a measure has held against a few changes.

18. **The model fork's growth under the 64-statement population cache.** Open. The model module went
    from 7:51 (11-18) to 10:13 (11-19, `-Xmx5g`, cache 1,024) to about 13:30 after `19031ddd38` pinned
    both forks at 4 GB and cut the population's cache to 64 a session, read from the reactor logs and
    the surefire reports of three trees with no build run (2026-11-20):
    - 11-18 to 11-19 (class time summed 1,535 to 2,104 s): spread over small classes that are cheap
      alone and returned to their 11-18 times after the pin (`DiagnosticFactsTest` 31, 141, 28 s;
      `StoreReaderTest` 1.5, 17, 1.9 s), the classes' own work flat. A tax on every class, which reads
      as the 1,024 cache filling the 5 GB heap with plans, as `19031ddd38` measured.
    - After the pin (2,104 to 2,869 s): in the classes that re-plan rule views over many captures,
      `CaptureCorpusIsolationTest` 13 to 279 s, `DetailRuleAgreementTest` 149 to 444 s,
      `CapturedGraphInvariantsTest` 204 to 479 s, `StageAnswerAgreementTest` 364 to 541 s,
      `NodeTypeIdDerivationTest` 21 to 73 s, none of them changed. `graphitron`, whose population kept
      1,024, shows no class growth (913 to 885 s).
    - The heap is ruled out: the model module at 5 GB and 64, the fork's `MaxHeapSize` read at
      5,368,709,120, took 17:53 against 13:23 and 13:39 at 4 GB and 64, every class about 30% slower
      on a desktop under load, and in no case the 10 minutes a heap cost predicts.
    - `roadmap-tool`'s 3:30 under `-T 1C` is not on the chain: it depends on the model alone and ends
      about 8 minutes before `graphitron`, its cost the cores it shares.
    - Next, on an idle machine and interleaved with a 4 GB and 64 control: the model at a population
      cache of 512. `19031ddd38` put 64 and 256 within the noise of each other at 4 GB.
    - At RC58 (`f6e16dd534`), 2026-11-26, `FactGraphsTest` and `FactExpectationTest` alone, two
      interleaved rounds: 784 to 860 s at 64 a session and 471 to 557 s at 1,024, where the 4 GB fork
      sat at its ceiling after every collection with 116 to 130 full collections (2 to 8 at 64).
      Even at 1,024 the two classes take three times their 108 to 127 s in CI at RC57, so 64 is not
      the whole of the growth.
    - RC57 (`b334863b90`) measured alike, the population then `LONG_LIVED` at 1,024: the two classes
      took 157 to 167 s at the pom's 5 GB, and 188 to 257 s at 4 GB with 24 to 28 full collections,
      against RC58's 374 to 450 s and 116 to 130. So CI's 8:55 to 18:09 is three causes together:
      the heap from 5 to 4 GB, the cache from 1,024 to 64, and a population live set that grew
      between them.
    - On `a5c84f9e78`, which carries `ea755c1a26`'s cut of about a gigabyte, the two classes at
      4 GB: 744 to 772 s at 64, 761 to 836 s at 256, 804 to 836 s at 512, and 364 to 419 s at 1,024
      with 60 to 102 full collections. A capture's statements fit only between 512 and 1,024, so a
      cache below that saves no planning. But the whole model module at 4 GB and 1,024 ran out of
      heap after 25:45, with 617 full collections, so 1,024 needs either more heap or step 19.
    - The test-schema generator in `graphitron` captures into the population too, in an exec JVM that
      never saw surefire's 1,024: 444 to 468 s at 64 against 148 to 159 s at 1,024 at RC58, which
      the generate-test-schemas execution now gives it.
19. **A large population cache without the heap following it.** Open. H2 keeps the cache per session,
    so what the population's plans hold grows with its stores times their sessions times the cache's
    size, and the cache is the one lever turned so far: step 18 measures what 1,024 buys and what it
    costs the 4 GB fork. The other factors are unmeasured: fewer, fuller population stores, and fewer
    sessions holding plans in each, so one capture's plans serve the next. Count first, in a model
    fork: the population's stores, the sessions each opens, and the distinct statements a capture
    prepares.
20. **The per-tier coverage page builds nightly.** Done 2026-11-26, as Alf decided. GitHub's trunk run
    reran graphitron's suite per tier under the coverage agent after the reactor, 11.1 min for the
    unit tier and 21.0 min for the pipeline tier (run 45867383154). Those reruns and the
    source-coverage page now run nightly from trunk, and a trunk push publishes the last nightly
    page, so it is up to a day old. The combined coverage stays in every push build.
21. **What the population keeps on the heap.** Open. Alf, 2026-11-26: a test fork should not need 3
    to 4 GB, so before more tuning, find out what the heap holds and why, by fast experiments. The
    tool is `PopulationHeapProbe`, a test class that runs only when `heap.probe.documents` is set: it
    warms an evenly spread slice of the population, collects, and writes the live heap and a class
    histogram grouped by owning library to `target/heap-probe/`. One variable at a time, each
    hypothesis with its prediction written here before the run, and a refuted one kept as refuted.
    - H1, the heap follows the open stores, not the documents: at a fixed store count, halving the
      documents leaves the live heap within 20% of where it was.
    - H2, H2's parsed statements and plans dominate: at a population cache of 1,024 the
      `h2-statements` group holds over half of the live heap, at 64 under a fifth, and the two runs
      differ mostly in that group.
    - H3, MVStore's page cache per store: `h2-mvstore` is a fixed amount a store, the same at 64 and
      1,024.
    - H4, our own objects dominate: `graphitron` is the largest group. Predicted refuted, under a
      tenth.
    - H5, the RC57 to RC58 growth sits in one group: the same probe at both, diffed by group.
    - H6, the statement texts kept beside the plans: each store keeps up to 20,000 texts in H2's
      query statistics and every text it ran in the shard's own map, so `jdk-and-arrays` (String,
      byte[]) grows with the distinct statements and not with the cache.
    - Results, 2026-11-26, live heap after collections, the population alone:

      | run | stores | live MB | per store |
      |---|---|---|---|
      | one booted store, no graph (334 views) | 1 | 60 | 60 |
      | 1 document, cache 64 | 1 | 97 | 97 |
      | 60 documents, cache 64 / 0 / 1,024 | 7 | 605 / 582 / 1,062 | 86 / 83 / 152 |
      | 120 documents, cache 64, 4 shards / 1 shard | 10 / 6 | 853 / 567 | 85 / 94 |
      | all 445 documents, cache 64 | 18 | 1,557 | 87 |

      H1 holds: the heap follows the stores, about 60 MB of each fixed before its first capture
      (H7, added: H2's parsed SQL for the schema's views and rules), and about 1 MB a document on
      top. H2 holds in part: 1,024 adds about 65 MB a store, nearly all of it parse tokens, while
      0 and 64 differ by little. H3 is small, `h2-mvstore` 52 MB over 18 stores. H4 is refuted,
      `graphitron` under 1 MB. H6 is unmeasured apart: `jdk-and-arrays` is 767 MB at 445
      documents, byte[] 397 MB beside 480 MB of `Token` objects, so most of it reads as parsed
      SQL too. One shard a catalog instead of four cut 120 documents from 853 to 567 MB and made
      warming 2.7 times slower, its captures serialized.
    - What it adds up to: at 64 the whole population holds about 1.6 GB, two thirds of it the
      18 stores' fixed parse; at 1,024, predicted, about 2.8 GB. The model fork's 4 GB peak is
      therefore more than the population, and the next experiment is what holds the rest, starting
      with the test classes that open stores of their own beside it.
    - The whole module at 4 GB and 64, sampled from outside once a minute: a live class histogram,
      the `.mv.db` files the fork holds open, and the test classes on its threads. Predictions:
      P1 (H6), at the peak the fork holds more `org.h2.engine.Database` instances than the
      population's 18, the extra ones in memory and opened by the classes that open stores of their
      own; P2, those extras hold 0.5 to 1.4 GB, 60 to 140 MB each; P3, the population still holds
      about 1.6 GB, and what is neither, results and schemas held by running tests, is under 0.5 GB.
    - Results, `cfbc5af520` with the probe's commit, 752 tests passed in about 19 minutes (inflated
      by a full collection a minute). From the third minute the fork held 2.0 to 2.07 GB in 23 or 24
      databases, 18 of them the population's files and 5 or 6 in memory, for ten minutes. In the last
      four it rose to 2.98 GB as the databases went to 32, three more population files for inline
      schemas and the rest in memory, and the sessions from about 70 to 127, while
      `FactCaptureAgreementTest`, `ArgMappingCandidateTest`, `RulePlanGateTest`,
      `NameMatchedKeyPairTest`, `CapturedStoreTest`, `DefectStageGateTest`, `StoreNodeTablesTest`,
      `FactGraphsTest`, `ModelCaptureMembershipTest` and `GraphitronStoreTest` ran. With only
      `StoreConsoleTest` left running the fork still held 32: a store opened by a test class lives
      to the end of the fork. P1 and P2 hold, about nine stores of about 100 MB each over the
      plateau; P3 holds in its numbers, the population and the plateau's in-memory stores about
      2 GB. Next: which classes open the in-memory stores and keep them past their own end.
    - Who opens them, by a stack logged at each store's open and a line at each close, over the
      classes that ran at the rise and on the plateau. Predictions: Q1, the plateau's in-memory
      stores are one a JUnit worker thread, the thread's shared store; Q2, the late ones are opened
      through `GraphitronStore`'s factories by the classes that open stores of their own, and more
      than half of them are never closed.
    - Results over 16 of the classes that ran at the rise and on the plateau, 122 tests: 107 stores
      opened, 104 closed. Q2 is refuted: the classes with stores of their own close them within
      their own run. Q1 holds and says more. The stores that outlive their class are
      `ThreadConfinedStore`'s, one booted per thread and never closed, which its comment justifies
      by an in-memory database dying with the fork. It does not die with its thread: an in-memory
      store keeps `DB_CLOSE_DELAY=-1`, so H2's engine holds the database after the thread and its
      `ThreadLocal` are gone. Hypothesis R, to test next: JUnit's pool retires idle workers and
      starts new ones, each new worker boots a store, and the old one stays, which would be the 5
      or 6 in-memory stores of the plateau growing to 11 at the end. Prediction: a whole run boots
      more thread stores than its four workers, about one for each in-memory store over the
      population at the end.
    - R is refuted. A whole run on `9161e3881d` with the trace, 752 tests passed: four thread
      stores, one each on `ForkJoinPool-1-worker-1` to `-4`, no worker replaced. Of 269 stores
      opened, 264 were closed; the five never closed are the four thread stores, by design, and one
      `CapturedStore.ownedStore` from `NodeTypeIdDerivationTest`, a leak. So the claim that stores
      live to the fork's end holds only for those five and the population. The rise to 32 databases
      at the end reads instead as four concurrent classes each holding a store of its own
      (`FactStores` class stores 79, `GraphitronStore.inMemory` 46, owned stores 23 over the run)
      beside three more population files for inline schemas. A trace that writes the time and the
      count of live stores at each open and close would show that rather than infer it.
    - Shards by size, counted from the documents' `@withConfiguration`: about 430 documents share
      the fixture catalog and the corpus over four stores; `jooqPackage: null` has 4,
      `singleschemafixture` 2, and six named classpath fixtures 1 or 2 each. So some 14 of the 18
      stores hold about 13 documents, 60 MB apiece. One store for each small combination saves
      perhaps four or five stores, about 0.3 GB; the combinations of one document still need a store
      each, since their catalog and classpath rows are keyed by no graph.
    - What the fixed cost is, on one booted store with no graph (`heap.probe.views`). Predictions:
      V1, dropping every view frees at least 40 of the 60 MB; V2, the cost follows the views' text,
      so dropping views holding half of it frees about half; V3, with no views the `Token` objects
      are nearly gone, which puts the tokens in the views H2 keeps parsed.
    - Results, one empty store: 60 MB with its 315 views (1.34 million characters of view SQL as H2
      keeps it), 36 MB with the longest views holding half the text dropped, 20 MB with every view
      dropped, `h2-statements` then at 0. V1 holds, the views are 40 of the 60 MB; V2 holds near
      enough, about 30 bytes a character, so the cost follows the text and no single view
      dominates (the 30 longest hold 40% of it); V3 holds. V4, added: H2 keeps a view's parsed query
      (`QueryExpressionTable.viewQuery`) with its token list (`Prepared.sqlTokens`), and an H2 that
      dropped that list after the parse would save the tokens. Refuted as the lever: emptying the
      list on all 315 views freed 7 MB, 345,000 keyword tokens remaining in the queries nested
      inside them. The cost is the parsed views themselves, so its levers are less view text in the
      schema and fewer stores, not a setting.
22. **Fewer population stores with captures in parallel inside one.** Open, a spike. The population
    keeps four stores a catalog and classpath because a store has one writing connection and a
    capture holds it for its whole transaction, and each store costs about 60 MB before its first
    capture (step 21). H2's MVStore runs transactions of separate sessions side by side, and the
    graph-keyed relations keep captures apart; what stands in the way is the single writer
    `GraphitronModelStore` is built on, the catalog and classpath families every capture writes
    under no graph, and anchoring and sweeping that run over the whole store. The spike: capture a
    store's catalog and classpath once, then its graphs on sessions of their own in parallel, and
    see whether they conflict or sweep each other's rows. If it holds, six stores instead of 18,
    about 0.7 GB, with the warming as parallel as now.
    - The spike, a test opening its stores itself and so not kept (`StoreFixtureGuardTest` refuses
      that outside a harness): the same documents of the fixture catalog and the corpus
      captured serially into one store, and into another first one alone, then the rest on four
      handles of their own in parallel, the rows each graph holds in every graph-keyed relation
      compared. Predictions: S1, the parallel captures finish with no lock timeout or failure; S2,
      every graph holds the same rows in both stores; S3, the parallel part takes at most half the
      serial time for the same documents.
    - First result, 16 documents spread over the fixture catalog's and the corpus's, four handles:
      S1 holds, no failure and no lock timeout. S3 holds: 80 s serially, 31 s in the parallel store
      (4 s for the first capture, 26 s for the other 15), 2.6 times faster. S2 holds for every
      relation holding facts: of 1,891 graph and relation pairs, the 12 that differ are all
      `store_graph_read`, whose rows are the reads that took a millisecond or more, so they follow
      timing rather than facts. Not yet measured: the heap of one store holding a whole catalog's
      documents against four, and the claims checked over the parallel store.
    - Next arms, predictions first. Whole: every document of the fixture catalog and the corpus,
      about 430, in one store on four handles; F1, no failure; F2, it warms no slower than today's
      four stores of them; F3, it holds about 60 MB plus about 1 MB a document, some 0.5 GB against
      about 0.67 GB for four. Mixed: the documents of every other combination with a few of the main
      one, in one store against a store each, since the catalog (`sql_`) and classpath (`code_`)
      families are keyed by `source_name`, a classpath entry's path, which the fixtures do not
      share with different contents; M1, every graph holds the same rows in both, and a graph that
      differs names a rule reading those families without scoping them to the graph's sources.
    - Results. Whole, 433 documents on four handles: 908 s, about today's warming; F1 refuted, 35
      captures (8%) failed, every one on a concurrent write to `store_source`, the one relation every
      capture touches keyed by its source alone, `merge` or `update` of rows another handle held;
      the 16-document run missed it by luck. F3 refuted the other way: the one store with all 433
      documents held 111 MB live, against 1,557 MB for the population's 18 stores, so a document
      costs the store about 0.1 MB and the population's heap is nearly all its stores' fixed cost.
      Mixed, 22 documents of 9 combinations: one capture failed on `store_source` again, and M1 is
      refuted where it was meant to look: six graphs of the combinations with another catalog or
      none (`catalog-isolation-bare`, `entry-family-bare`, `federation-key-inferred-bare`,
      `column-match-claim-own-catalog`, `result-shapes-other-catalog-record`,
      `entry-defect-write-rules`) held 58 to 60 more `code_graph_class` rows in the shared store,
      classes of a catalog they do not read. The report printed the first 40 of 149 differences,
      most of them the failed graph's, so a full listing comes next.
    - So two things stand between the population and fewer stores: the capture's write to
      `store_source` conflicts under parallel captures, and `code_graph_class` reaches classes of
      sources outside the graph's own. Both are store defects a parallel dev loop or a shared store
      would meet too, and the prize is large: one store's fixed cost instead of eighteen.
    - The second is fixed (R876, 2026-11-27): which classes are a catalog's is now read off the entry,
      a concrete `org.jooq.impl.SchemaImpl` subclass's package, not off `sql_schema` across the
      store, so a jar's code rows no longer depend on the graphs beside it. Two blockers remain for
      parallel captures in one store: `store_source`'s write, which gets a fix of its own, and the
      store-wide delete of `sql_name_matched_key_column`, which goes when R876 dissolves that
      relation and is not patched before. Fewer stores waits for both.
    - `store_source`'s write is fixed (`aead40ea84`, R876): a row every graph shares is read first
      and written only where it is missing or changed, and the spike's full arm ran with no failure
      against 35 before. Two cold captures finding one shared row missing at once still race; that
      and the rest of the way to parallel captures is R876's "Each gatherer commits its own
      consistent boundary", whose first two nodes are statements to settle before any code. Fewer
      stores waits on that branch and on `sql_name_matched_key_column`.
23. **The coverage agent instruments only `no.sikt`.** Done 2026-11-27. CI's build job runs
    `-Pcoverage` on every PR and trunk push, and the agent, given no includes, instrumented every
    class a test fork loaded, H2's planner, jOOQ and graphql-java among them. `graphitron-model`'s
    tests on the 4-core sandbox at `5bc97d383a`: 17:15 with no agent, 1 h 45 min under the agent as
    it was (every slow class about seven times slower), and 17:26 with
    `<include>no.sikt.*</include>`. CI's model step had grown to 63 to 66 minutes of a 96-minute
    reactor step on 11-26, so the estimate is 45 to 55 minutes off every CI run; the local
    verification build, which runs no agent, is unchanged. Every report analyses only its own
    module's classes, all under `no.sikt`, so no figure moves. `check-coverage-agent-wiring` now
    holds both halves: every `prepare-agent` execution carries the include, and no module's
    sources or generated packages leave `no.sikt`, which would otherwise report as uncovered.
    For Alf and Filip, not a step: step 20's 11.1 and 21.0 minute tier reruns were measured under
    the unrestricted agent, so the nightly decision rests on figures this changes.
24. **The agreement oracles compare a batch of graphs per statement.** Refuted 2026-11-27.
    `DetailRuleAgreementTest` and `StageAnswerAgreementTest`, among the model's slowest classes at
    about 640 and 220 s, compare one graph per statement, about 6,400 and 221,000 statements over
    the population. Prediction: batching graphs by `GRAPH_NAME IN` removes most of that. Priced in one
    JVM at `bb5c79d150` over the warmed population (454 graphs, 18 stores), each form twice, every
    form finding the same 1,350 rows:

    | form | detail rules | stage answers |
    |---|---|---|
    | per graph, as now | 5.7, 4.3 s | 122.9, 112.0 s |
    | 25 graphs a statement | 2.1, 2.9 s | 150.2, 146.4 s |
    | a store a statement | 0.6, 0.6 s | 169.9, 162.5 s |

    The detail rules' own comparisons are about 5 s: the class's 640 s is the population's warm,
    which took 1,018 s alone in that JVM. The stage answers are fastest per graph, as the class's
    `eachReading` says: a rule view over many graphs costs more than the statements it saves. The
    cost is the warm, which steps 18, 21 and 22 reach.
25. **Rule views out of the store's schema.** Open, a probe. Alf, 2026-11-27, leaning: a stage's rule
    moves out of `graphitron-model.sql` into a named SQL file the stage runs as `INSERT ... SELECT` or
    `MERGE`, and views are created only on an opt-in for debugging, which tests leave off. Test the
    hypothesis first. Measured on an empty store with `PopulationHeapProbe` at 0 documents, three
    arms: (a) every view; (b) the rule views `meta_stage_rule` registers dropped; (c) only those of
    them nothing but their stage reads, no other view and no main source naming them, dropped. Each
    reports the live heap and the view text dropped, in characters.
    - H4, the rule views are most of the parsed-view cost: (b) frees most of the ~40 MB step 21 put
      on the views, over 25 MB, and in proportion to the characters dropped, at about 30 bytes a
      character.
    - H5, most rule views are read by their stage alone: (c) frees at least two thirds of what (b)
      frees.
    - H6, a rule runs as well as a statement as it does as a view: one stage's rule text, run as
      `INSERT ... SELECT` against a store without its view, writes the same rows as the view-based
      write.
    - Measured 2026-11-27, `PopulationHeapProbe` at 0 documents (`heap.probe.views` `none`, `rules`,
      `lonerules`), one run each. An empty store is 62 MB live (70 against 8 before). `meta_stage_rule`
      registers 275 rule views, not 248, holding 1,283,455 of the schema's 1,370,197 characters of
      view text (94%). Dropping all 275 leaves 22 MB: 40 MB freed, 31 bytes a character, `h2-statements`
      falling from 24 MB to 1. Dropping the 271 that no other module's main source names (the four
      kept are named in `graphitron`, `graphitron-mcp` or `graphitron-lsp`) leaves 23 MB: 39 MB freed.
      No rule view is read by another view (`StageRuleGateTest` already holds that), so no drop was
      refused. H4 holds, H5 holds: (c) frees 97% of what (b) frees.
    - H6 holds for the one rule tried (`RuleStatementProbe`, `rule.statement.probe=true`):
      `graphitron_outbox_entry_defect_rule` over `defects/outbox-payload-defects`, its view dropped,
      run through `EntryDefects.derive` as a derived table over its DDL text, writes the same row as
      the view did. One row only, so it shows the shape works and not that every rule does. Two
      things the text needs that a view gives for free: its column list, since the body's own
      column names differ from the view's (`CREATE VIEW v (a, b) AS ...` puts names on positions),
      so a rule file carries that list or the body names its columns; and its `WITH`, which H2
      takes inside a derived table.
    - Typed through jOOQ's `ResultQuery.coerce(Table)` (3.20.11 has no `Table.coerce`, so a typed
      source is a fetch into `Result<TRecord>`, not a server-side `INSERT ... SELECT`): the same row
      again, once three things were done. `coerce` lines columns up by position, not by name, so
      the projection must name the table's columns in the table's order; this rule projects
      `..., code, detail, stage` against the table's `..., code, stage, detail`, and with equal counts
      the two `VARCHAR`s would swap silently. No rule states the mark, so `touched_at` is bound into
      the projection. And a fetched record is not touched, so it is marked before `batchInsert`, or
      the insert writes default values.
    - Every registered rule against the relation it writes, by name, order and type: 6 match
      exactly, 142 match but for `touched_at` in the same order, 57 but for `touched_at` in another
      order (the entry-defect rules, `stage` and `detail` swapped), and 101 differ otherwise. Of those,
      the table holds what the stage adds: a constant (`stage` 11, `priority` 28), or generated columns
      (the `_ref` columns, `path_head`, `coordinate`); or the rule holds what the stage reads to write
      something else (`table_name`, `table_schema`, `table_source_name` 17, `class_name`,
      `method_descriptor`). So a gate that a rule matches its table checks the rule's columns
      against the table's less its mark, its generated columns and the stage's constants, by name,
      and the 17 rules whose stage resolves a column in Java stay outside it until that resolution
      moves into the rule.
    - The write shape Alf ruled (2026-11-27): no `coerce` and no `T.fields()`, every column explicit
      on both sides, `insertInto(T, T.F1, ...).select(T.F1, ...)` over the rule's SQL text. Tried on
      the same rule (`RuleStatementProbe#theExplicitWriteShape`). jOOQ renders `T.F1` schema-qualified,
      `"PUBLIC"."T"."F1"`, so over a bare `table(ruleSQL)` and over `table(ruleSQL).as(T)` alike H2
      finds no such column. Two shapes resolve and write the view's row: `T.as("r")`, the generated
      table aliased so its typed fields render as `"r"."F1"`, selected from `table(ruleSQL).as("r")`;
      and `.as(T)` under `renderSchema(false)`. The first needs no setting, so it is the one. And
      `table(sql)` renders its text as it is, so the rule's text is parenthesised to stand as a
      derived table.
    - Parsed instead, `parseSelect(text).asTable("r", columns)`: 268 of the 275 rules parse, render
      back and run; 7 are refused by jOOQ's parser on an `IN` list (the outbox rule above among
      them). Parsing would also run jOOQ's rendering of a rule rather than its text, so the text goes
      unparsed through `table(...)`. The seven point at input parsed or classified at query time,
      which is an R876 node of its own.
26. **A trunk push renders the site in the build job.** Done 2026-11-27. The `docs-build` job
    rebuilt everything the docs module renders from with `-am` on a fresh runner: sakila-db's jOOQ
    codegen through Testcontainers, graphitron-model, graphitron and its test schemas, whose exec
    ignores `-DskipTests`. It took 11:48 on 11-26 (8:19 of it the test schemas) and 5:28 on 11-27
    once the generator kept 1,024 statements, all after the build job had installed the same tree.
    The build job now renders the site itself after the leaf-coverage regen, with
    `mvn -pl :graphitron-docs clean package` and no `-am`, from the jars its reactor installed, and
    uploads the Pages artifact; `docs-deploy` needs `build`. That render took 54 s on the 4-core
    sandbox. About 4 to 5 minutes off every trunk push's time to Pages and its hold on the
    workflow's concurrency slot; PRs are unchanged. The `inference-axis-coverage` artifact went
    with the job, its only consumer.

27. **The build-time regression since 11-16.** Open, partly fixed 2026-11-28. Alf: build time is a
    regression, and a regression is found and fixed. graphitron-model's summed class time went from
    1,610 s on 11-18 to 5,000-5,600 on 11-27, most of it the four population classes, on fact
    documents that grew only 441 to 519. Bisected with a fixed probe: 23 fact documents byte-identical
    at both ends, 20 of them the fixture combination, captured into one fresh store per round, four
    rounds in one JVM and the first a warm-up, reporting each stage's executing and preparing time.
    - Baseline c40c73355e (11-16) 38.7 s a round, tip e938efdfd1 (11-28) 68.8 s. By day: 39.3 on
      11-17, 44.5 on 11-18 (occurrence-producers preparing 13 to 19 s, occurrence-depth-defects 7.6
      to 11.4), 41.7, 43.3 on 11-20 (occurrence-builds preparing 9 to 15 s), 51.3 on 11-22
      (graph-classes executing 0.8 to 11.6 s), 54.2 on 11-24 (occurrence-bindings preparing 12 to
      19 s), 55.2 on 11-26, 68.8 on 11-28 (occurrence-depths preparing 25 to 54 s).
    - The 11-28 step is 380b4ea4e7, the first rule-file slice (R876): a statement over a rule's text
      parses the whole text at every prepare where a view reference parsed little. The 11-22 step is
      6f772af571 (R876): whether a graph's class is a jOOQ record, decided in rounds that each updated
      every undecided class of the graph, the test corpus now declaring the jOOQ runtime's thousands of
      classes.
    - Nearly all of a capture's cost is preparing statements. At the tip the fixed set takes 68.8 s a
      round at the 64-statement cache, 62.4 at 256, 60.9 at 512 and 13.2 at 1024, and occurrence-depths
      preparing falls from 54 to 1.3 s. One fresh store per document: 81.8 at 64, 71.1 at 1024. So the
      win is reuse across the captures of one store, not repeats within one capture, and a statement
      pool for a capture's lifetime would buy about 13%; it was dropped. The rule-file slice's own
      cost once nothing is evicted is about 0.8 s a round (12.4 at its parent, 13.2 at the tip, both
      at 1024); the baseline at 1024 is 6.2.
    - Fixed (2026-11-28): graph-classes grows its two reachabilities from the frontier through a new
      index on code_class_declared_supertype(supertype_name), 11.8 to 6.4 s executing over the
      probe's measured rounds, the rest the corpus's larger graphs; and the population keeps two
      stores a catalog, each with room for 1024 statements. PopulationHeapProbe at 120 documents and
      -Xmx4g: four shards at 64, 6 stores, 546 MB, warm 183 s; two at 1024, 4 stores, 665 MB, 88 s;
      one at 1024, 509 MB, 141 s; four at 1024, 1,003 MB, 66 s. Full build with both, forks at their
      4 GB: 38:59 wall, graphitron-model 18:55 (22:38 before), graphitron 13:07 (14:28),
      StageAnswerAgreement 805 s (1,030), CapturedGraphInvariants 538 (906), DetailRuleAgreement 469
      (875), CaptureCorpusIsolation 1 (606).
    - Two stores a catalog did not fit CI's heap: graphitron-model run twice at -Xmx4g passed once
      and then hit OutOfMemoryError inside H2 in five classes. The population now keeps one store a
      catalog at 1024, which gives back the warm-time gain: graphitron-model at -Xmx4g took 22:35,
      22:19 and 22:06 over three runs with no OutOfMemoryError (17:33 with two stores, 22:38 before
      either fix). What remains of the speed-up is the graph-classes fix.
    - Left: the three preparing steps of 11-18, 11-20 and 11-24, each about 6 s a round, to bisect
      next; and a consumer's generate, which captures once and gains nothing from the cache, needs
      fewer and cheaper distinct statements per capture (R876).

28. **A graph keeps only its latest capture's timings.** Done 2026-11-30, at `510a0ed159` (filed as
    R1218 and folded in here). `store_graph_write`, `store_graph_write_stage` and the read rows were
    keyed by capture and never cleared, so every recapture added a capture's worth of rows: after 31
    recaptures of one document they were 28% of the store, live data growing with every dev round.
    `WriteTimes.finish` now replaces the graph's rows in one transaction. A gate later read the union of
    a scenario's steps for undeclared writes; a foreign key to `meta_stage_write` replaced it, so the
    capture itself refuses one.

29. **A test JVM that deadlocks fails the build in minutes, and the deadlock CI hit is gone.** Done
    2026-11-30. CI runs 8569 and 8574 (1391bba9, 986e179c) held `graphitron`'s fork silent for 4 h
    40 min after three classes printed `Running`, until the job's six-hour limit, and left nothing
    to read.
    - The cause is a class-initialization deadlock in the fixture's jOOQ catalog, made cyclic by
      cc243dae's `public.films_rated_any(mpaa_rating[])`. jOOQ's `ArrayDataType` renders an enum
      element's qualified name in its constructor, so `FilmsRatedAny`'s initializer reaches
      `MpaaRating.getSchema()` and so `Public`, and `Public`'s initializer holds an instance field
      for every table, `FilmsRatedAny` among them. One thread completes the cycle alone. Two that
      enter it from its two ends, one through `Tables` and one through `DefaultCatalog`, each wait
      for the class the other is initializing, which the JVM's deadlock detector does not report.
      jOOQ 3.20.15, 3.21.2 and main build the name the same way, so no upgrade removes it.
    - Reproduced. In fresh class loaders, two threads behind a barrier: `Public` against
      `FilmsRatedAny` deadlocked 5 times in 5, `DefaultCatalog` against `Tables` 10 in 20 with no
      coverage agent, and the control, `Public` against `Film`, 0 in 5. The CI stall itself, at
      986e179c under the unrestricted agent, CI's first wave plus `ConditionEmitterExecutionTest`:
      2 runs in 3 hung with CI's three `Running` lines. The fourth class sat in `Tables.<clinit>`
      behind `Public`, inside JUnit's class prepare, which runs a class's static initializer before
      it reports the class started; `TypeUnitMembershipTest` sat in `Public.<clinit>` behind
      `FilmsRatedAny`. With the fix applied to the same commit, the same runs: none hung in 5.
    - Fixed in the test JVMs. `FixtureCatalogFirst`, in a new test-jar of `graphitron-sakila-db`,
      initializes both catalogs through `DefaultCatalog` before any class is prepared, the order
      the generator's own path takes; the six modules whose tests read the catalogs take the jar by
      name. `FixtureCatalogFirstTest` reads `Tables` in its own static initializer and finds every
      schema field set; with the registration removed it fails on `Public.FILMS_RATED_ANY`, so a
      surefire run is shown to run the pin first. The fixture stays as it is: its enum array is what
      `ROUTINE_ENUM_ARRAY_UNSUPPORTED` tests, and a consumer writes the same shape.
    - Guarded. `StallGuard`, in the same jar, halts a test JVM that has sat idle for
      `graphitron.test.stallMinutes` (10, root pom; 0 turns it off) with no test finishing, or four times that busy,
      after writing a `jcmd` thread dump and the tests started and not finished to
      `target/surefire-reports/stall-<pid>.txt`. Idle is the sign that tells a hang from slowness:
      the hang ran at zero CPU, and a slow fork is busy. On CI, `.github/scripts/stall-dumps.sh`
      is the shell of the reactor step and of each tier rerun: it dumps every JVM's threads after 20
      silent minutes and stops the build after 45, and stops it too when the job is cancelled or the
      step times out, which the runner signals to a step's entry process alone. The reactor step is
      bounded at 90 minutes and each tier rerun at 60, and a failed build uploads its surefire
      reports and any crashed fork's `hs_err` log. An adversarial review before publishing found
      the signal path, an unbounded `jcmd`, a halt an `Error` could skip and a test fixture a direct
      run could hang on; each is fixed.
      `graphitron-sakila-db` runs tests of its own for the first time, ten.
    - What the pin does not reach. Generated code at a consumer's runtime enters a catalog through
      `Tables`, and rendering a qualified name enters it through the schema, so a consumer whose
      catalog holds such a cycle can deadlock on its first concurrent requests. Only jOOQ can remove
      that; a report is drafted for filing, and whether consumers are told is Alf's and Filip's call.
    - Why 18 runs were green in between: 59b4cb16 took jOOQ out of the coverage agent, which
      shortened the walk through `Tables` from seconds to under one, and the first wave differs from
      runner to runner. Nothing had removed the cycle.
    - Left to R1219: a captured column's `sql_type` is taken from the same eagerly built name, so an
      enum-array column would store whichever spelling the first class to touch the catalog
      produced.

30. **What complex views cost the build, measured.** Measured 2026-11-30, at 36482eca with the
    statement census also timing each statement. Filip's question: is the build slow because H2
    plans complex views, or runs them? One run of `mvn test -pl :graphitron-model,:graphitron
    -Plocal-db` with JFR in every fork, the census and the store cost report took 31:21, all green,
    the model module 22:22 of it; uninstrumented, the same model code took 19:40 and 21:37 in two
    full verification builds. The seconds below are on the critical chain, the thread each phase
    waited on: 1,881 s, made of the model's tests 1,271, generate-test-schemas 165, graphitron's
    tests 335, compiling 88 and jOOQ code generation 21. Each is a sample share times the segment's
    wall time less its GC pauses, so an estimate. Two re-derivations from the same recordings, and
    a check of each sentence here against them, the H2 jar and the tree, corrected the first
    reading; the figures are the corrected ones.
    - Planning is no longer the cost. Preparing and re-planning take about 80 to 89 s of the chain
      (4.3 to 4.7%), about 49 s of it planning a view, derived table or CTE. Planning in the classes
      with stores of their own, about half their samples, takes 25 to 100 s more from the chain
      through CPU contention before the model fork's +470 s, so planning's whole effect is about 105
      to 190 s (6 to 10%). Until step 27 planning was the cost (66% of graphitron's fork on 11-11);
      one population store a catalog at 1,024 statements plans most rules about once a store, the
      exception being a statement that holds a `LIKE` (below).
    - Executing inside view bodies is the largest slice that has a name: 424 s (22.5%). Complexity
      predicts it moderately. Per execution, rules of planWeight 100k and over cost about eight times
      those under 1k, with `code_graph_class_rule` set aside, whose 84 s is row volume. 169 s of the
      424 is test oracles running rules again: `StageAnswerAgreementTest` 146 s, claim checks 23 s.
      Of the production rules' 255 s, the entry-defect rules are 146 s.
    - The work being serial sets the wall clock. The fixture catalog's population store captures 447
      graphs one after another behind its fair lock: 1,017 s, 54% of the chain. After +470 s the fork
      runs at 2.2 of 4 cores. Three single-thread tails follow: `StageAnswerAgreementTest` 193 s,
      generate-test-schemas 165 s and `EmittedRegistryAgreementTest` 100 s.
    - The largest costs inside the chain:
      - `code_graph_class`, 229 s. About half is the MERGE that writes each graph's own copy of its
        classpath's class list: two thirds of it inserting rows, 90% of that secondary-index
        upkeep, and a quarter reading the view it merges from. The other half is the
        `is_jooq_record` rounds.
      - ANALYZE, 188 s.
      - GC pauses, 169 s, 88 s of them full collections at the 4 GB ceiling: 79 s in the model's
        warm, 8 s in graphitron's parallel phase.
      - Reading and decoding pages, 21% of the warm's samples.
    - Four H2 2.5.250 behaviours, each read in its bytecode:
      - `LIKE` anywhere in a statement's own text re-plans it at every execution:
        `Parser.readLikePredicate` sets `recompileAlways`. So do `ILIKE`, the `REGEXP` operator, the
        `CSVREAD` and `LINK_SCHEMA` table functions, a function alias that is not deterministic read
        as a table function, `ORDER BY ?` and a `CALL` of a table function; `UNNEST` and the other
        array table functions in a `FROM` clause do not. On the warm chain `LIKE` holds at least 755
        of the 764 re-plan samples, about 87% of the warm's planning, in
        `graphitron_occurrence_producer_lift_rule` (planWeight 260,229),
        `graphitron_occurrence_condition_parameter_rule`, the outbox entry-defect rule,
        `GraphClasses`' `notLike` and `ArgMappingCandidates`' `startsWith("$")`, which jOOQ renders
        as `LIKE`, each re-planned on every capture. Four rule files and those two jOOQ queries are
        the capture's; outside it, the generator's `ProjectionQuery`, two graphitron-lsp reads and
        two graphitron-mcp reads carry one too. Seventeen `_rule` views in the DDL carry one, the
        argMapping step head and next rules among them. A view's own `LIKE` does not re-plan the
        statement that reads the view, but each of the seventeen starts doing so once R876's "Every
        rule runs from its text" moves it into a rule file.
      - A session's first write to a table in a transaction walks its whole statement cache.
        `SessionLocal.registerTableAsUpdated` calls `invalidateCachedResults`, and for every cached
        query `Query.invalidateCachedResult` rebuilds its dependency set before checking the table;
        a cached `INSERT`, `MERGE`, `UPDATE` or `DELETE`, the shape most rules run in, inherits
        `Prepared`'s no-op. With up to 1,024 statements cached, this is about 81 s of the chain,
        booked as executing and as ANALYZE, whose meta-row update fires it too. It is a price of the
        large cache, and it grows with the queries in it and with what each one reads.
      - A file-backed store's page cache is MVStore's default 16 MB whatever the heap, and the
        population stores are file-backed; an in-memory store has none and keeps every page on the
        heap. The store URLs set no `CACHE_SIZE`.
      - ANALYZE samples the first 10,000 rows in row-id order, since every table's scan index is the
        hidden row id, which a new row takes in insertion order. In a store that holds many graphs,
        the statistics therefore describe the earliest graphs, and re-analysing a table already past
        10,000 rows recomputes what it had, as long as none of those first rows has since been
        deleted or updated; a re-capture that deletes a graph's rows and inserts them again moves
        them to the end. About 17% of ANALYZE's time is the cache walk above.
    - Levers, ranked by expected saving on the chain, each with the principles-architect's read of
      its direction (2026-11-30). The savings do not add: (1), (2) and (4) spend the same heap, (2)
      and (3) both cut ANALYZE's page reads, about half its cost, and every lever inside the warm
      roughly halves once (1) lands. Each is measured before it is taken.
      - (1) Warm the population in parallel: about 270 to 300 s. Two stores a catalog took 17:33
        against 22:06 to 22:35 (step 27), in one passing run of two at -Xmx4g, the other out of
        memory, so it needs a fork above 4 GB, an estimated 5 to 6 GB that the -Xmx6g arms below are
        to confirm. That is a heap knob `FactGraphs` already says CI has no room for, and it stays a
        measurement arm. The route with the direction is parallel captures in one store, which rests
        on `fact-model.adoc` § Ownership's one boundary per gatherer: R876's "Parallel captures share
        one store", blocked on its two nodes and needing both. Once the warm runs in parallel by
        either route, the model's floor is the later of the classes with stores of their own (about
        470 s, half of it planning) and the warm's end plus its 193 s `StageAnswerAgreementTest`
        tail, and smaller rules (R876) pay first-order. Taken by its first route at 6 GB in step 38.
      - (2) A larger `CACHE_SIZE` on the population stores: up to about 113 s of the warm's page
        reads, paid in heap. Neutral; if taken, stated per `StoreUse` beside `QUERY_CACHE_SIZE`.
      - (3) ANALYZE skips a table its sample cannot change: 90 to 140 s, if most of ANALYZE's time
        is on tables already past 10,000 rows, a share not yet measured. It fits the store stating
        its own statistics (step 16). It rests on two H2 internals, the sample size and row-id order,
        so a test holds a skipped table's selectivities equal to what a fresh `ANALYZE TABLE` gives.
        It makes "the statistics describe the oldest graphs" load-bearing, so it waits on Alf's and
        Filip's answer below. Whether a table needs analysing is decided once, beside `WriteTimes`,
        so the per-gatherer ANALYZE that R876's "Each gatherer runs in its own transaction" brings
        reads the same answer as `ModelCapture`'s two call sites.
      - (4) Heap headroom for the model fork: at most its 79 s of full collections, plus part of the
        young pauses; graphitron's fork, also at 4 GB, adds at most 8 s more. It buys time with heap,
        against Alf's "a test fork should not need 3 to 4 GB" (step 21), which belongs in
        `testing.adoc` if it is a ruling.
      - (5) `is_jooq_record` decided once per jar, R876's "Whether a jar's class is a jOOQ record
        is stated once per jar": 66 to 88 s, with the direction (`fact-model.adoc` § grain, a fact
        derived only from shared sources is shared too, 2026-11-15). A jar's answer is a graph's only
        where the graph's winning copy of every name on the chain comes from that jar; shadowed
        chains and chains across jars stay per graph. The other half of `code_graph_class`, a class
        list per graph, is not a lever: the relation is the graph's (2026-11-12), and sharing
        excludes what depends on classpath order (2026-11-15). Reopening that is Alf's call.
      - (6) `StageAnswerAgreementTest.comparedKinds` runs every kinded rule again per graph, for
        kinds the class's main loop already fetches: 32,944 executions, 55 to 62 s. A small trim and
        no more, since R876's "A stage runs its rule's text" moves the rule views the class finds
        through `meta_stage_rule`.
      - (7) The plan gate's recording copies the bind values of every execution (`FactGraphs`'
        `putIfAbsent`); `computeIfAbsent` copies them once a text: about 30 to 35 s by this
        reading, about 15 s of the capture threads' sampled time as step 36 measured it. It makes a
        ruled enforcer cheaper.
      - (8) `LIKE` out of the statements a capture runs: about 27 s of the warm, more off it, and
        every consumer's capture. With the direction if each predicate becomes a stored fact rather
        than a respelling. An argMapping sigil is the author's grammar parsed inside each rule, where
        `fact-model.adoc` § grain wants a column the engine filters on atomic, and
        `graphitron_ast_argmapping_pair_entry` already decodes `root_name`, `head_path` and
        `tail_name`; a sigil kind beside them, carried to the pair and read by
        `ArgMappingCandidates`, ends the parse. A type spelling is a question about a classfile that
        the code reading would answer as a column, and `GraphClasses`' `java.%` test, a `notLike`
        today, would be a generated column on `code_class_declared_supertype`. Respelling the
        predicate (`LEFT`, `SUBSTRING`) would end the re-plan too, but keeps the parse in every rule,
        which R876's "No rule parses or classifies an input string" names, and ties rule authoring
        to a parser flag no gate states. It goes ahead of the rule-file slices that would move the
        seventeen views.
      - (9) A population store is compacted at close and then deleted. Booked here at 29 s, which
        was wrong: that is the two forks' tails after their last test (11.5 and 17.8 s), mostly JVM
        exit and the recording's own dump, of which the compaction was a few seconds (step 36).
        Stated as the store's use, discarded at close, as `dropOnClose` already is for an in-memory
        store, rather than a `SHUTDOWN` the harness issues.
      - (10) Claim checks cache their `INFORMATION_SCHEMA` lookups: about 25 s. By asking
        `GraphPartition`, once it also answers for the graph-keyed views that claims name (fifteen
        today, `graphitron_entry_defect_parameter_rule` among them), and reading each relation's
        timestamp columns once; not by caching `CorpusExpectations.partitioned`, which is a second
        spelling of its predicate, the failure `GraphPartition`'s javadoc names.
    - One interaction to re-price. Each gatherer already commits its own work in transactions of its
      own; what R876's "Each gatherer runs in its own transaction" changes is when ANALYZE runs,
      after each gatherer rather than at `ModelCapture`'s two call sites, and each ANALYZE's
      meta-row update fires the cache walk, while smaller rules shrink each walk. The walk's 81 s is
      measured again when that node lands.
    - Pricing (1) and (4) takes one more measurement, which also gives Alf and Filip the heap
      figure CI needs. It runs graphitron-model alone with the census off, in interleaved pairs of
      three arms:
      - -Xmx4g, one store a catalog;
      - -Xmx6g, one store a catalog;
      - -Xmx6g, two stores a catalog.
    - For Alf and Filip:
      - A store's planner statistics describe the first 10,000 rows of each table, so any store that
        holds many graphs plans from its oldest graphs.
      - Is there a heap ceiling for a test fork?
      - Does "no string parsing in a rule" earn a gate?
31. **Analysing a changed table costs the same whatever the store holds.** Done 2026-11-30, at
    `c8eca32f28`. Step 16's per-table `ANALYZE TABLE` read H2's default sample of 10,000 rows, a
    prefix in key order, and in a store holding many graphs every changed table reaches it, so the
    analysis grew with the store. It now reads 1,000 (`ModelCapture.ANALYZE_SAMPLE`); the keys lead
    with the graph, so a prefix of either size sees the first graphs only and the smaller costs no
    plan quality. One instrumented population warm each, one session, quiet machine:
    - base `06baf29798`: warm 788.7 s, main-store capture 716.6 s, `ANALYZE` 208.5 s (86 to 642 ms
      a capture, first tenth of the warm to last), anchor stages 274.8 s;
    - a 1,000-row sample: warm 639.8 s, main-store capture 569.8 s, `ANALYZE` 61.7 s (60 to 160
      ms), anchor stages 284.8 s.
    - Measured first and lost: analysing a changed table only once its rows had doubled or halved
      since its last analysis, recorded per table. `ANALYZE` dropped out, but the anchor stages,
      planned over statistics from a smaller store, went from 274.8 to 501.0 s, already twice as
      slow in the warm's first tenth, and main-store capture rose to 774.5 s.

32. **A file-backed store reuses the space it frees at once.** Held 2026-11-30, at `5a9e494eb8` on
    `d/store-retention`, unlanded (filed as R1216 and folded in here). H2 keeps a freed chunk for
    45 s by default so a crash can fall back to the last commit; a fact store is rebuilt rather than
    recovered, so `RETENTION_TIME=0` on every file-backed store gives that window up.
    - Population warm, largest store at peak: 4,429 MB with the default, 2,292 MB with retention 0
      (-48%); all stores 5,038 against 2,786 MB. Warm time 774.8 against 783.6 s.
    - Dev loop, one document recaptured 30 times: the file grows 85 to 190 MB with the default and
      stays at 74 to 79 MB; both compact to 9 MB.
    - Held for its time: `CapturedGraphInvariantsTest` alone ran 7% slower in both orders on a quiet
      machine (754.4 against 814.1 s, then 782.4 against 834.3 s). Taking the churn out at its source
      came first (step 28, and `code_graph_class` written once); the size is to be measured again
      at H2's default retention before this is weighed again.

33. **A test reading a captured graph takes no part in the population's store lock, and the model
    module waits on the warm, not the lock.** Done 2026-11-30, at `cba2d4e939`. `Shard.ensure` took
    the store's fair lock before looking whether its graph was captured, and `Shard.reader()` took it
    to mint a reader, so a read could queue behind the warm's capture of another graph. Both now
    look first and take the lock only to capture or boot. One JFR test-phase run each, quiet
    machine, `mvn test -T 1C -pl graphitron-model,graphitron`:
    - before (`f6d62a9314`): model 23:03, graphitron 10:32; after: model 21:27, graphitron 11:20.
    - What the model fork's workers wait on, after: 2,748 thread-seconds in `FactGraphs.warm`, the
      four population-wide classes each waiting for the whole warm (`FactExpectationTest` 975 s,
      `CapturedGraphInvariantsTest` 586, `DetailRuleAgreementTest` 580, `StageAnswerAgreementTest`
      576), against 80 s on the store lock. The 3,000-odd seconds parked on the fair lock were the
      warm's own pool threads, one per store for every concurrent `warm()` call, waiting on each
      other, and about 100 s H2's `MVStore` lock in compaction; none of it held a worker.
    - So the module's critical path is the warm: the main store capturing about 450 documents in
      series. Step 31 shortened it; more stores per catalog is the next lever, bounded by heap
      (step 34).

34. **Two stores a catalog, priced.** Measured 2026-12-01 at `cba2d4e939`: graphitron-model's test
    phase alone, one pass of four arms in order on a quiet machine, every JVM recorded, all green
    (746 tests each), no `OutOfMemoryError`. The heap is the model fork's `-Xmx`, the stores are
    `graphitron.populationShards`, the cache is `graphitron.populationCacheSize`; the wait is the
    test workers' parked time in `FactGraphs.warm`, the four population-wide classes waiting for the
    warm.
    - A, 4 GB, one store a catalog at 1,024 statements (today): 21:01; 81 full collections (76 s),
      the heap at its ceiling; waiting on the warm 2,528 s.
    - B, 4 GB, two stores at 512 each: 27:39; 232 full collections (239 s), at the ceiling; waiting
      3,983 s. Two stores do not fit 4 GB even with half the statement cache each.
    - C, 6 GB, one store at 1,024: 17:53; 4 full collections (5 s); waiting 2,077 s. Heap headroom
      alone, step 30's lever (4), is worth about three minutes.
    - D, 6 GB, two stores at 1,024: 13:15; 52 full collections (66 s), at the 6 GB ceiling; waiting
      884 s. Step 30's lever (1) by its first route: 37% off the module, wanting a little more than
      6 GB to run without full collections.
    - So there is no gain from more stores inside 4 GB, and at 6 GB the module goes 21:01 to 13:15 at
      the ceiling. The second route, parallel captures in one store, shares the store but not the
      per-writer statement cache: H2 keeps the cache per session, so each writer carries its own
      (about 475 MB at 1,024 statements), and the route saves only what two stores duplicate, about
      54 MB of parsed views, the page cache and the shared source rows. Whether a test fork may have
      more than 4 GB was Alf's question, and it decides either route; Filip ruled 6 GB for
      graphitron-model on 2026-12-02, step 38.

35. **No capture statement reads another graph's rows.** Done 2026-12-01, on `0c4b237b5d`.
    `GraphKeyedScanGateTest` plans every statement the fact documents' captures ran and now reads
    the plans as a cost would: a scan counts as narrowed only through a bound graph, followed across
    join equalities, arm by arm; an index read whose condition names no graph is a finding; each
    statement is planned in the store of most graphs that ran it, the population's store of 452
    graphs, arities of one IN list being one statement. A statement reading a graph-keyed table
    that only stores of fewer than 50 graphs ran is judged where it ran and named.
    - The census found 34 reads crossing graphs on trunk, then 14 once planned in the store of
      many. Most were a rule arm taking its graph from a late alias, often one joined after the
      first LEFT JOIN, which H2 does not reorder, so the outer `graph_name = ?` landed there and
      the driver was read in every graph; fourteen arms of the anchor stages' defect rules first,
      then about forty more across thirteen views. The rest bound no graph at the probe: a join to
      `store_graph_source` by source alone, the entry-defect detail writers, the assert-type node
      rule's recursion (now a rule file anchored in the graph). It now finds none;
      `ACROSS_GRAPHS` holds the `store_source` delete alone, and three `GraphClasses` statements
      run only in the classpath fixtures' stores are judged there.
    - Where H2 has an index led by a foreign key's columns it takes it over a graph-led primary key
      even with the graph bound. An index carrying the graph beside such a key was measured for all
      89 keys from a graph-keyed table to a table of no graph; four are kept, for the reads that
      needed them, two of them declared before their key. That order is what serves, not the key
      taking the index as its own: H2 gives the key a graph-free index all the same (step 38).
    - Three arms, A B C A B C, each a clean compile of graphitron-model warming the population at
      cache 64 (`WarmCostProbe`, a spike) beside the gate: A trunk, B the rule fixes, C the fixes
      and the 89 indexes. Warm wall time A 1,575 / 1,556 s, B 1,586 / 1,546 s, C 1,570 / 1,579 s:
      no arm apart. Writes, `store_graph_write` over every graph's latest capture, A 187.7 / 189.4 s,
      B 183.5 / 166.6 s, C 169.6 / 175.3 s, the rule fixes taking `graphitron_entry_defect` from
      31 s to 13.5 s. Rows the gate's plans read A 323,558 on average, B 280,463, C 277,470.
    - So the reads crossing graphs were real but small beside the warm: they were about 8% of its
      writes, and writes are about a ninth of its wall time. Where the rest goes is the next
      question; `code_graph_class` alone is about 88 s of those writes.

36. **The population's recording copies a statement's binds once, and a population store's close
    no longer compacts a file deleted next.** Done 2026-12-01, step 30's levers (7) and (9).
    - (7) `FactGraphs`' plan-gate recording built a copy of every executed query's bind values and
      kept the first per text; it now copies once a text (`computeIfAbsent`).
    - (9) `StoreUse` now says whether a file-backed store's file outlives it, and every use keeps it
      but `POPULATION`. The last handle on a file its use does not keep shuts the database down
      plainly instead of with `SHUTDOWN COMPACT`, the file opened with `MAX_COMPACT_TIME=0` so that
      shutdown compacts nothing either. `PersistentStoreTest.aFileNotKeptIsNotCompacted` holds both,
      and that a reader left on the file fails once the store is shut.
    - Measured on graphitron-model's test phase alone, JFR in every JVM, all green (757 tests on the
      base, 758 with the new case): base `8437c80d` against the two commits in four runs, base,
      change, change, base, the change before `MAX_COMPACT_TIME=0`; then one run of the final code
      with stacks 256 deep, the four having kept JFR's default 64, which cut two thirds of the
      fork's stacks short.
      - surefire:test: base 1,089.6 and 1,075.1 s, change 1,173.6 and 1,067.8 s, final 1,069.8 s.
        The first change run overlapped a review's agents on the machine, and the spread is wider
        than both levers together, so the wall clock does not resolve them.
      - The recording listener: 787 and 766 execution samples on the base, 57 and 59 with the
        change, 59 on the final code, so about 14 s of the capture threads' sampled time is gone,
        the warm's serial captures among them.
      - The fork's tail after its last test: 13.9 and 5.4 s on the base, 4.8 and 6.9 s with the
        change, 2.1 s on the final code. The compaction is mostly file I/O, which execution samples
        do not see (7 and 8 of them on the base), so the tail is the measure: a few seconds a fork.
      - Step 30 booked lever (9) at 29 s. That was the two forks' tails at `36482eca` (11.5 and
        17.8 s), which hold JVM exit and the recording's own dump beside the compaction; the checks
        of step 30 compared each figure with the analysis that produced it, so they could not catch
        it.
      - The compaction that does cost is H2's background writer compacting the main population
        store while the warm runs: 2,018 to 2,310 samples a run, about 40 to 46 s of a thread beside
        the warm, unchanged by either lever. Step 32's retention setting is its neighbour.
      - Garbage collection is unchanged: 121 to 141 full collections a run, 183 to 212 s of pauses.
37. **A staged relation writes nothing on an unchanged recapture.** R876's "A relation is staged,
    written only where a reading changes it". Priced by `StageMergeProbe`: one long-lived
    file-backed store holding 39 fact documents' graphs, three subjects recaptured unchanged ten
    rounds, then one recaptured from another document. Single-test runs, `-Xmx4g`, `vmstat` beside.
    - Before, at `c11a710edc`: the 30 unchanged recaptures wrote 37,370 rows in 27,670 statements,
      6,282 ms of write time, about 1,246 rows a recapture. The file grew from 1,165,312 KB after
      the first round to 1,205,412 KB after the tenth, about 4 MB a round of three recaptures, and
      was 34,716 KB after close. `vmstat` showed swapping only in the first 25 s, Maven and the JVM
      starting, so the milliseconds are soft and the rows and kilobytes are not.
    - The first relation staged is `graphitron_directive_argument`, the heaviest rewriter that
      passes the selection: one writer, no depth loop, a leaf, no reader of its mark. Before, it
      wrote 1,860 rows in 60 statements over the unchanged recaptures. It is cheap, so this proves
      the mechanism and its accounting rather than the gain; the payoff is the element and
      occurrence families.
    - After, at `71b41b9383`: `graphitron_directive_argument` wrote no row on an unchanged
      recapture, 0 against 1,860, in 120 statements against 60, the stage table's emptying and
      filling counted under it; its write time is 1 ms against 4. On the changed recapture it wrote
      the 21 rows that changed, in 4 statements, where marking rewrote all 83 in 2. H2's merge
      count is the condition-matched rows alone, so `ROWS_WRITTEN` is the true sum. The whole
      store's unchanged recaptures wrote 35,510 rows in 27,730 statements, 5,636 ms, which is
      before less exactly this relation's rows.
    - The file grew 2,704 KB over the ten rounds against 40,100 KB before, flat after the second
      round. One relation of 62 rows a recapture does not explain that, so it is not booked here:
      the before side's growth wants a repeat before any of it is attributed.
    - What the open file holds, from MVStore's own figures after the changed recapture: 1,226,813,440
      bytes in 443 chunks at a chunk fill rate of 11%, 98,601 live pages of 570,220. About nine
      tenths of the open file is superseded page copies the store has not compacted yet, which is
      why it closes to 34,644 KB. That is the cost staging removes at its source.
    - Macro-expansion's sixteen single-owner relations staged next, priced the same way, before at
      `067b5dcbb6` and after at `a5d5f29348`: their unchanged recaptures wrote 0 rows against 1,330,
      in 1,920 statements against 960, under a millisecond either side; the changed one 124 rows in
      64 statements against 133 in 32. The whole store's unchanged rows fell by exactly 1,330. They
      are small, about 44 rows a recapture together, so staging them trades those rows for two more
      statements a relation and capture and two more statement texts held in the cache: about a
      wash, kept for the sweeps and marks it removes. The file is not booked: the before side of
      this pair grew 2,596 KB over ten rounds where the first pair's grew 40,100 KB, so the growth a
      round follows something other than these writes. The gain is in the relations that rewrite
      many rows a recapture, the element and occurrence families.
    - The element family staged, at `69b2268ce2`: its five relations wrote 6,060 rows over the
      unchanged recaptures before and none after, the whole store 35,510 rows before and 29,450
      after, in 2,430 statements against 1,560. The file still grew every round, so a census of
      the pages each map writes followed (2026-12-02, `MVStoreTool.dump` of the open file before
      and after the ten rounds, at `05da36addb`; runs beside a build, so their milliseconds are
      soft).
    - What the rounds wrote, 41,712 KB of pages in 27 chunks: the transaction's undo log
      10,219 KB, the largest map; the staged element relations still 776 KB
      (`graphitron_directive_argument`), 705 (`graphitron_field`), 345 (`graphitron_element`) and
      215 (`graphitron_type`) on no row changed; no stage table's map at all. H2's `MERGE` locks
      every row its `ON` matches before it tests `WHEN MATCHED AND`, an undo entry and a page
      rewrite each, which is those relations' pages.
    - The undo log is mostly the relations', not the stage tables'. Counted per transaction from
      a jOOQ listener, at `3b888a8b05` with `WRITE_DELAY` 3,600,000 so H2 stores only on its
      memory trigger, interleaved pairs: stock H2 2.5.250 logged 292,579 and 292,669 undo entries
      over the rounds; an H2 patched to keep a volatile map's entries out of the persistent undo
      log logged 248,996 and 249,112 there and 43,650 in the volatile log, both times. So the stage
      tables are about 15% of the entries. The undo pages written did not fall with them: stock
      4,537 and 5,447 KB in 13 stores, patched 6,359 and 6,143 KB in 11. The patch is on
      alf/h2database's `volatile-undo-log`, its tests passing, and is not taken. An earlier
      single comparison, 10,219 KB stock against 11,264 KB patched, set a quiet run beside a
      loaded one and is superseded by these pairs.
    - How often H2 stores is the larger lever. `WRITE_DELAY` 3,600,000 halved the pages, to
      19,844 KB, undo 5,004. `WRITE_DELAY 0`, a store at every transaction end, kept undo out of the
      40 largest maps but wrote 30,537 KB in 1,053 chunks, 14,296 of them metadata, and a larger
      file. An auto-commit buffer of 500,000 KB, set by reflection since H2 passes it from no URL,
      stored once in the rounds, 1,129 KB, and the whole file stayed at 243,888 KB against about
      1.2 GB, heap peak 982 MB against 1,483. A buffer of 1 GiB overflows `int` in
      `TransactionStore.endTransaction` and `MVStore.requireStore`, so its run measured a store at
      every transaction end instead. None of these settings is taken.
    - The merge's `USING` filtered to the staged rows the relation lacks or holds differently,
      at a spike over `05da36addb`: the four element relations fell out of the 40 largest maps
      (under 231 KB each), the rows written unchanged at 29,450.

38. **graphitron-model's test fork runs at 6 GB with two population stores a catalog.** Done
    2026-12-02, Filip's ruling, which answers step 34's question and which testing.adoc states.
    - graphitron-model's surefire fork is pinned at `-Xmx6g` and sets `graphitron.populationShards`
      to 2, so the warm captures two documents at once; graphitron's fork stays at 4 GB with one
      store. `FactGraphs` says a module states the store count and the heap together.
    - Two stores put step 35's gate in a store of 234 graphs rather than 452, where H2 reached two
      graph-keyed tables through a foreign key's own index, which names no graph:
      `graphitron_code_reference` by its method key in the expression candidates, and
      `graphitron_occurrence_node_id_carried` by its column key in the read-order entry defect rule.
      Each now has an index carrying the graph, declared before its key, and the expression
      candidates take their reference's graph from the parameter, as step 35's arms do.
    - What H2 2.5.250 does with such a pair, read in its bytecode: a new foreign key reuses an
      existing index only when it has exactly the key's columns (`AlterTableAddConstraint`'s
      `canUseIndex`), so a key always has a graph-free index of its own; and the planner keeps the
      first of two equal-cost indexes in declaration order (`Table.getBestPlanItem`). Declaring the
      key after the graph's index is what makes that index serve; a twin declared after its key lost
      the tie in a run. Step 35's comments credited the key with taking the index as its own, and
      the four now say what holds.
    - Measured, one recorded `mvn clean install -Plocal-db -T 1C` each on the 4-core, 15 GB sandbox,
      against B8's baseline at `4c292e2b`, trunk moving between: the model's test phase 804 to 508 s,
      the module 859 to 559 s, `generate-test-schemas` 415 to 318 s, the build 36:12 to 28:07.
      The verification build after rebasing onto R876's staging work, unrecorded, took 32:12 with
      the module at 11:05, so one run apiece puts the module's gain between three and five minutes.
      Memory peaked at 9.9 GB during the model's tests and at 12.9 GB of 15 while graphitron, LSP,
      MCP and roadmap-tool ran together, the window the heap budget of B8 takes up next.

39. **Every test JVM and `exec` java the build starts has a pinned heap.** Done 2026-12-02, Filip's
    call, the memory budget B8 asks for first.
    - The pins: graphitron-model's tests 6 GB (step 38) and graphitron's 4 GB, as before; LSP's,
      MCP's and sakila-example's 2 GB, the plugin's 1.5 GB, roadmap-tool's 512 MB, sakila-db's 256
      MB; `generate-test-schemas` 1.5 GB and MCP's docs index 256 MB. Each module states its forks'
      heap as `graphitron.test.heap`, which the root's surefire and failsafe argLine reads last and
      gives no default, so a fork whose module states none does not start; the two `exec` JVMs state
      theirs as their first argument. testing.adoc states the rule and the poms the sizes, and
      `check-heap-pins` in roadmap-tool keeps the rule whole (the revision below).
    - Set against two clean builds with every JVM recorded, one with none of the new pins and one
      with them; graphitron-model's and graphitron's pins predate both and ran in both. Unpinned,
      LSP's fork grew to 3.4 GB of heap and 4.0 GB resident, MCP's to 3.2 and 3.9, sakila-example's
      to 2.6 and 3.3, the plugin's to 2.3 and 2.8, `generate-test-schemas` to 1.3 and 1.5,
      roadmap-tool's to 0.7 and 0.9 while holding 108 MB after a collection; what the collector
      grows a heap to is not a size on its own, and the pinned build is what confirms each but
      `generate-test-schemas`, which it ran at 1 GB, LSP holding 1.9 GB after a collection under its
      2 GB. LSP, MCP and the plugin run four test classes at once under graphitron-model's JUnit
      configuration. The docs index's 256 MB was confirmed on a cold run embedding all 761 chunks,
      143 MB after a collection, since both builds reused its cached bundle.
    - Measured, one recorded clean build each, every JVM recorded, leaving out two idle mvnd
      daemons, 1.4 GB, that sat beside the unpinned build only. The unpinned build peaked at 11.8 GB
      used, 13.2 with the daemons, in the window where LSP's and MCP's forks ran, 7.5 GB resident
      together beside `generate-test-schemas`; with the pins that window fell to 8.7 GB,
      `generate-test-schemas` still at 1 GB there. The peak is now during graphitron-model's tests,
      a window no new pin reaches, which measured 9.7 GB in the unpinned build, 9.2 in the pinned
      one and 9.5 in the unrecorded verification build with these pins, varying with Maven's own
      JVM, 1.9 GB resident there unpinned and 1.3 pinned. So the pins took the peak from 11.8 GB to
      between 9.2 and 9.7; the message of `eede587f`, which landed them, credits them with the whole
      fall to 9.2. Collection pauses rose 32.6 to 42.3 s in LSP's fork, its heap at 1.9 of 2 GB
      after a collection, 10.7 to 14.5 s in MCP's and 17.3 to 23.1 s in `generate-test-schemas`,
      which is on graphitron's chain and was then raised from 1 to 1.5 GB: about 24 s of collection
      in all. The build took 31:45 and 33:31, inside this machine's spread of several minutes
      between runs. LSP stays at 2 GB, the heap testing.adoc called CI-sized, so a heap regression
      in its tests now fails the build.
    - Left at the default, as testing.adoc says: Maven's own JVM, 2.9 GB resident at its peak, which
      no pom reaches (`MAVEN_OPTS`, `JDK_JAVA_OPTIONS` or `.mvn/jvm.config` under `mvn`;
      `mvnd.maxHeapSize`, `mvnd.jvmArgs` or `.mvn/jvm.config` under `mvnd`); the invoker's builds,
      under 1 GB each, whose `mavenOpts` would replace the `MAVEN_OPTS` the build was started with,
      the GitLab publish job's among them; and the JVMs a test starts.
    - For B8: the model's and graphitron's forks alone are 12 GB resident, so with LSP, MCP and
      Maven beside them the overlap still exceeds a 16 GB runner, at about 20 GB.
    - Revised the same day after an adversarial review of the first version, whose check modelled
      with regular expressions which configuration Maven picks. Five latent shapes passed it with an
      unpinned fork, each confirmed against Maven 3.9.11's own model builder: an execution-level
      argLine in the root, which overrides every module's; a duplicate or pluginManagement surefire
      block; a test execution a profile binds; a module that runs another module's tests; and an
      exec executable named through a property. The principles architect, asked to weigh patching
      the model, Maven's own model builder, narrowing the claims and a structural rule, favoured the
      last. The eight module argLines became one in the root, reading each module's
      `graphitron.test.heap` with no default, and graphitron-model's heap and store count became
      properties side by side. Removing sakila-db's heap made its fork refuse to start, reporting an
      invalid maximum heap size of `-Xmx${graphitron.test.heap}`. The check now judges every
      candidate rather than the one Maven picks: every argLine states an -Xmx; the root's takes the
      property, last, and the root defines it nowhere; a `combine.self` surefire or failsafe
      configuration writes its own argLine; every module's parent is the root; and every exec of
      java leads each argument list it can receive with its -Xmx, none of them configured in a
      profile. Mutating a copy of the real poms seven ways, every rule at least once, failed each
      with its rule named.
    - The review's other findings. The figures above now say which builds confirmed which pin. And
      mvnd 1.0.6 does not hand a user's `JDK_JAVA_OPTIONS` to its daemon, Maven's own JVM: a fresh
      daemon started under `-Xmx300m` got mvnd's own `--add-opens` list and a 3.4 GB heap, so
      testing.adoc lists that route under `mvn` only. The forks of an mvnd build do take it, mvnd
      handing each build the client's environment; a recorded sakila-db run wrote its fork's file.
    - Open for Alf and Filip: Maven lets a `-D` beat a pom's property, so `-Dgraphitron.test.heap`
      would put every fork on one heap, which the literal pins it replaced never allowed.
      testing.adoc says a build that judges passes none, CI included; whether a measurement run may
      is theirs to say.

40. **A fact document's claim check reads only its own graph's rows.** Done 2026-12-03, after Filip
    asked for the store's own costs, the cache walk and the page cache first.
    - Profiled at `5e8e3b4e`, one recorded run each, JFR in every JVM with stacks 256 deep:
      graphitron-model's test phase (754 tests, 11:24) and graphitron's, `generate-test-schemas` and
      its tests. The model fork's 52,755 execution samples, about 1,055 s: H2 running statements
      35%, planning 33%, jOOQ 11%, the store's writes and compaction 10% on its own threads, page
      reads 7%, the cache walk 2.5% and ANALYZE 0.7%, beside 73 s of collection pauses in 28 full
      collections at the 6 GB ceiling. The fork averaged about 1.7 of 4 cores: its wall is the
      warm's two capture threads.
    - On those threads, 24,370 samples: the claim checks a third (`CorpusExpectations.compare` and
      its lookups, about 8,300), planning 15%, most of it `RuleText.write`, page reads 12%, the
      cache walk 4%, ANALYZE 1%. In graphitron's fork the cache walk is 2.6% and page reads 8%, the
      claim checks 109 samples, and `EmittedRegistryAgreementTest` the largest single consumer,
      4,671 samples of H2 running statements. `generate-test-schemas`, one thread: H2 27%, jOOQ
      20.5%, planning 15.5%, page reads 6.5%, the cache walk 5.5%.
    - The fix: `compare` matched a claim's expected rows against its relation with every column cast
      to text, the graph among them, so H2 used no index and each expected row scanned every graph
      the store held. It ran inside the warm, on the store's writing connection under its lock,
      between a scenario's captures, and grew with the store. The produced rows now come from the
      claim's own graphs as stored, as `matched()`, the pins' read, already took them; the rows
      compared and the verdicts are the same.
    - Measured with `PopulationHeapProbe` warming all 486 documents into 15 stores, two a catalog,
      one JVM an arm, two interleaved rounds on a quiet machine: before 401 and 392 s, after 277 and
      283 s, 29% and about 116 s off the warm; live heap after the warm unchanged at about 1.68 GB.
    - Refuted, step 30's lever (2): a larger page cache on the population's stores. At 256 MB, with
      the fix, the warm took 297 and 291 s against 277 and 283, and held 510 MB more live heap. A
      larger cache removes only misses, about 40% of the page reads' samples (decoding a page,
      reading the file); MVStore's own lookups in its LIRS cache are the rest and stay. Not taken,
      and the plumbing that sized it per `StoreUse` went with it.
    - Held: the cache walk. H2 2.5.250's `Query.invalidateCachedResult` collects a cached query's
      whole dependency set before it tests whether the query reads the written table, and no setting
      skips it, read in its bytecode; a third of the walk here is ANALYZE's meta-row update. Only a
      patched H2 removes it, which 4% of the warm's threads does not pay for.
    - What the profile ranks next. Of the rule texts' 13,528 planning samples across the fork, 9,493
      were statement-cache misses, most of them in test classes capturing into stores of their own
      (A2 moves them onto the population), and 4,019 a cached plan compiled again, which 25 of the
      349 rule files force at every execution by holding `LIKE`, `ILIKE` or `REGEXP` (R876's "No
      rule parses or classifies an input string"). jOOQ's handling of each rule execution costs
      about 37 s of the model fork, `renderAndBind` scanning the whole text for its placeholders and
      `DefaultExecuteContext.type` classifying it, every time. After the warm come the four
      population-wide classes' checks, and in graphitron `EmittedRegistryAgreementTest`'s serial
      tail.

41. **The population's statement cache holds what its captures run again.** Done 2026-12-03, at
    `4feeee93`, a regression that landed the same day.
    - The regression. graphitron alone took 9:49 at `5e8e3b4e` and 18:17 at `192ff879`, 62 trunk
      commits later, most of them R876's staging; the verification build of step 40's fix took 41:28
      against 28 to 34 minutes the days before. Recorded runs of graphitron at both: planning in its
      test fork went from 3,977 to 30,772 samples, about 80 to 615 s, almost all statement-cache
      misses (1,387 to 28,602); in `generate-test-schemas` from 1,065 to 9,888, misses 179 to 9,173,
      steady through the whole run, 7,522 of them `RuleText.insert` under `fill`.
    - The cause. Counted from the population's recorded statements, a store's captures ran 1,750 to
      2,300 distinct texts together, 1,400 to 1,525 naming a stage table and 255 to 279 creating
      one, past the 1,024 `POPULATION` and `LONG_LIVED` kept. H2's per-session cache is
      least-recently-used, so the repeating set evicted each statement just before it came round
      again and every execution planned afresh. Also read in H2 2.5.250: `SessionLocal.prepareLocal`
      empties a session's whole cache when the database's modification id has moved, and creating a
      stage table's key moves it (`MVTable.addIndex` calls `setModified`), so a session's first
      stage of each relation empties every session's cache once; the misses here were steady rather
      than bursts, so capacity was the cost.
    - The fix. `POPULATION` keeps 4,096, and `ONE_CAPTURE` 256, since one depth of the occurrence
      loop now runs about 150 statements; graphitron's two 1,024 pins went. `LONG_LIVED` stays at
      1,024: the size is the database's, so all six sessions of the dev loop's store take it, and an
      adversarial review found the language server's diagnostics reader running statements that
      rarely repeat, 0.4 to 80 MB each, which a larger cache would keep. A gate, since deleted as a check of the population's own sizing,
      failed the build when a catalog's captures in the population run more distinct cached
      statements than three quarters of the cache, counted across the catalog's stores with batched
      writes included and shape checks left out: 1,641 to 2,127 against room for 3,072 at
      `4feeee93`.
    - Measured. The model's population warm (`PopulationHeapProbe`, 492 documents, 15 stores): 704
      and 649 s at 1,024, 457 and 419 s at 4,096, with about 200 MB more live heap after it.
      graphitron alone: 9:54. A cold sakila-example `clean generate-sources`, two interleaved pairs:
      82 and 73 s at a one-capture cache of 64, 77 and 69 s at 256. Verification builds: 41:28
      before the fix, 31:01 with both caches at 4,096 at `996aaafa`, and 30:16 at `4feeee93` after
      seven more staging commits, graphitron-model 12:23 and graphitron 12:40.
    - Left, for R876 and for Alf and Filip. The model's warm at 4,096 is still about half again as
      slow as at `5e8e3b4e`, 419 to 457 s against 277 to 283 with step 40's fix: the statements
      staging adds per relation, executed. The dev loop's writer outgrows `LONG_LIVED` and plans
      each recapture afresh, until the set shrinks or its readers stop keeping what they run. The
      forks' heaps were pinned against caches of 1,024 and not recorded again at 4,096: a green
      build rules out running out of heap, not more collection.
42. **What an open store keeps, after the views and the staging.** Measured 2026-12-03 at
    `fb8172b7`, `PopulationHeapProbe` forked at `-Xmx4g`, the defaults as they stand: a population
    cache of 4,096 and two stores a catalog. The question was whether taking out about 230 rule
    views and staging every relation lowered what step 21 found.
    - One booted store, no graph: 56 views where step 21 counted 334, and 19 MB live where step 21
      found 60.
    - All 495 documents in 15 stores: 1,177 MB live, about 78 MB a store, against step 21's 1,557
      MB for 445 documents in 18 stores at a cache of 64, about 87 a store. Less the fixed 19 MB a
      store, a document costs about 1.8 MB, and about 1.1 MB once the statement cache's group is set
      aside too, which is near step 21's 1 MB at a cache where statements held under a fifth.
    - By owner: `jdk-and-arrays` 632 MB, `h2-statements` 340, `h2-other` 105, `h2-mvstore` 62,
      `graphql-java` 35, `jooq` 1, `graphitron` under 1. Top classes: `byte[]` 286 MB, H2's
      `KeywordToken` 142 and `IdentifierToken` 89, `Object[]` 68, `Value[]` 52, `String` 51. The
      4,096 cache is now the largest H2 cost, about 23 MB a store, two thirds of it parse tokens.
    - vmstat si/so: 1,384/1,283 over the bare run, 50,009/1,278 over the population's. The machine
      paged in through the second, so its warm time is not a measurement; the live heap after
      collection is.
    - So yes: the views were most of a store's fixed cost, and with them gone the population holds a
      quarter less at sixty-four times the cache. What a store keeps now is mostly what its
      statement cache keeps and what its documents add.
43. **The freed heap, spent.** Done 2026-12-04. Two dials priced by the model suite's wall clock,
    interleaved pairs on an otherwise idle box, with vmstat beside each. The box swaps first into an
    8 GB zram at swappiness 180, 6 to 7 GB of it in use through these runs and 123 MB of disk swap,
    so the page counts below are compression, which costs CPU, not disk; free memory reaching zero
    is the stores' files in the page cache.
    - The test fork's heap at 4 GB against 6, at two stores a catalog on `b731d00b`: 6 GB 14:55 and
      13:59, 4 GB 16:40 and 15:09, so 4 GB loses about 1:10 to 1:45. The live peak being about 1.2
      GB, the loss is collection, not room. vmstat si/so 50k/713k, 197k/881k, 80k/597k, 132k/363k.
      The heap stays at 6 GB.
    - Three stores a catalog against two, at 6 GB on `76e8cf9e`: two 13:41 and 13:10, three 10:58
      and 10:31, about 2:40 faster, all 757 tests run. vmstat si/so 13k/95k, 17k/1.5k, 12k/47k,
      41k/1.4k. Both three-store runs failed `GraphKeyedScanGateTest`: at 163 graphs a store H2 read
      `graphitron_occurrence_list_element_defect` through its code's index and, once that had an
      index led by the graph, `graphitron_occurrence_node_id_carried` through its table's, both
      rules binding the graph. Each, and `graphitron_occurrence_call_parameter_defect` of the first
      shape, now has an index led by the graph; the gate passes at two and three.
    - `PopulationHeapProbe` at three: 16 stores, the large test catalog gaining one, 1,376 MB live
      against step 42's 1,177 in 15. The population keeps three stores a catalog.
    - `LONG_LIVED` keeps 4,096 statements a session, as `POPULATION` does, raised without a
      measurement on step 42's evidence that a cached statement now costs a store far less.

44. **FactExpectationTest no longer holds the population for six minutes.** Open, filed 2026-12-08
    from the quiet profiled build of `47d66c85d2` (24:03 wall, graphitron-model 10:29). With
    `CapturedGraphInvariantsTest` gone the captures of every fact document run inside
    `FactExpectationTest`: 364 s for 600 cases, against 450 s plus 15 s for the two classes in the
    build before. The capture moved rather than grew, but one class now sets the length of the
    model's test phase, which by Alf's ruling of 2026-12-05 is a test broken by design. First ask
    what each case still checks that a document's own claims and the schema's keys do not, and drop
    what is covered; then make a case cost one document's capture, taken from the pool, so no case
    waits on another document's. The measure is the class's wall time and the module's, quiet.
    First cut 2026-12-09, six `perf` commits making one capture cheaper rather than fewer cases:
    no rule holds `LIKE`, so H2 plans a rule once rather than at every execution; a session creates
    its stage tables once; `ANALYZE` runs on a connection of its own, out of the writer's statement
    cache; the claims are checked on a reader; the catalog lookup is made once a JVM; a rule's text
    is cut at its parameters once. A typical document's capture went from 1.15 s to 0.43 s. Full
    builds back to back on base `1a103b5bc8`, load 4 to 12 from the builds themselves and no other
    build running: `FactExpectationTest` 412 s to 256 s, graphitron-model 10:43 to 7:30, graphitron
    8:57 to 7:34, graphitron-mcp 4:23 to 2:33, graphitron-lsp 4:58 to 3:25, the whole build 25:32
    to 20:30. Still open: the class sets the model's test phase, and what is left of a capture is
    led by each new store planning its statements cold (18% of capture samples), `ANALYZE`
    sampling (10%) and jOOQ rendering the remaining plain SQL twice (7 to 8%).
    Second cut 2026-12-10: the stage statements `RuleText` composes are composed once a shape and
    a stage filled from a select is a typed insert, about 5% of capture time (58 captures,
    interleaved pairs: 80.9 / 76.1 / 76.3 s to 70.2 / 73.4 / 72.5 s, load 6 to 8), below a full
    build's run-to-run noise. Keeping the shape-verify queries out of the writer's statement cache
    was tried and gained nothing (the cache walk went from 6.6% to 6.3% of capture samples).
    Emptying stage tables before commit has a ceiling near 1.8%. What leads now is H2 planning
    statements cold in each new store, 29 to 44% of capture samples: fewer or smaller statements,
    or fewer stores priced against parallelism.
45. **RulePlanGateTest does not grow with every rule.** Open, filed 2026-12-08. Five tests, 132 s on
    2026-12-07 and 178 s on 2026-12-08, about 36 s a test and rising as rules land, since each test
    sweeps every rule's plan. First ask which of its five checks a rule's own capture or a cheaper
    gate already enforces, and drop those; for what remains, check a rule's plan where the rule is
    staged, or per rule as its own case, so a new rule adds its own cost and no more. The measure is
    the class's wall time, quiet, before and after.
46. **TypeBackingPartitionTest is priced and dissolved where it can be.** Open, filed 2026-12-08.
    Four tests, 31 s in the profiled baseline of 2026-12-07 and 49 s now. Find what grew, ask whether
    the partition it checks is now a key or a claim in the store, and drop or shrink it accordingly.
47. **The build is Maven 4-safe, and the concurrent builder is priced.** Open, filed 2026-12-16
    (Alf: "seems to me that we're doing something wrong here"). FS's monorepo branch reports gains from
    Maven 4's concurrent builder (`-b concurrent`). Tried on trunk `8ff4a1e455` with the 4.0.0 snapshot
    of 2026-12-14 (`bd9d95f3`) plus apache/maven PR #14260 (apache/maven#14256), it stops within two
    minutes on three faults of ours, each a reliance on Maven 3's mojo order:
    * `docs/pom.xml` binds `maven-antrun-plugin` with no version; Maven 3 warns, the concurrent
      builder fails planning with a `NullPointerException`. Pinned.
    * `graphitron-model`'s `drop-stale-generated-classes` ran at `process-sources` and deletes a
      directory that also holds the module's resources (`graphitron-model.sql`); Maven 4 orders
      `process-resources` independently of it, so downstream tests found no DDL. Moved to `initialize`.
    * A test-jar bound to `package` is built before `testCompile` under Maven 4's lifecycle, where
      `package` follows the main compile only, so `graphitron-model`'s test-jar is empty when
      `graphitron-mcp` and `graphitron-lsp` compile their tests (`CapturedStore` missing). FS removed
      its test-jars for the same reason. Open: a test-support module in their place, or a later binding
      if Maven 4 offers one.
    Then measured: Maven 3 `-T 1C` against Maven 4 `-b concurrent -T 1C`, interleaved, several runs each.
48. **sakila-example's generate executions stop paying for a cold store each.** Open, filed 2026-12-22.
    Thirteen `graphitron:generate` executions run one after another at the end of the chain, and each
    opens a private in-memory store (`GraphitronStore.captured`), reads the whole catalog and
    classpath into it, plans every rule cold and closes it. Twelve of the thirteen schemas are small,
    and each still takes 6.5 to 10.6 s on the sandbox and 3.6 to 4.6 s on CI, 95 and 47 s together.
    `generate-test-schemas`, whose runs share stores, spends about 1.8 thread-seconds a scenario on the
    same sandbox, generation included. The estimate, about three quarters of the 47 to 95 s, is not
    measured. The open question is the design: a one-shot run's store is private so that nothing can
    delay it or disagree with it, and a consumer with several executions in one module pays the same
    price.
49. **graphitron-model's test fork is near its heap again.** Open, filed 2026-12-22. In the recorded
    build the live heap after its sixteen full collections rose from 2.5 to 4.5 GB under the 6 GB pin,
    where step 43 read a peak of about 1.2 GB. A class histogram at 330 s, itself after a full
    collection, held 3.8 GB, 1.1 GB of it H2's `KeywordToken` and `IdentifierToken`, so cached
    statements are the largest owner with a name. The test phase alone, one run an arm in the order 10,
    6, 8 GB, all 1,459 tests green: 482 s at 6 GB with 58 s of pauses, 454 s at 8 GB with 38, 450 s at
    10 GB with 26. So heap buys about 30 s, and what grew the live set is the question worth more than
    the pin. Eight threads and six stores a catalog at 10 GB took 419 s on the same four cores;
    `FactGraphsTest.storesAreKeyedByCatalog` then fails, its eight documents landing in four of the six
    stores.

50. **`GenerateAgainTest` makes its first run once.** Done 2026-12-31. The plugin's test of a
    `generate` with nothing changed took 72 to 104 s of class time in its first five CI builds. Its
    seven cases generated in full 17 times between them, each time into a cold store of its own as
    step 48 says of sakila-example, and seven of the 17 were the same first run. That run is now made
    once, and each case starts from a copy of what it left, put back in the same directory because the
    record names whole paths. The class alone on the sandbox, the two versions in turn: 105 and 100 s
    before, 72, 69 and 70 s after, the same seven cases green. What is left is eleven runs
    that finish and one that is refused, each of which a case is about.
    Open, from the architect's reading: `whatChangedIsNamed` makes four of them, mostly for names
    `RunInputsTest` already pins, and an edited, missing or added generated file can be put to
    `LastRun.outdatedBy` on a record made by hand. The goal would keep one run for each of skipped, a
    changed input, forced, failed and a damaged file put right, and a check that the plugin's own jars
    and the goal's parameters reach `RunInputs`.
51. **Test JVMs give back the heap they do not use.** Done 2026-12-31 for `graphitron`; nothing
    changes for `graphitron-model`. Two full suites at once swapped the 30 GB workstation, the model
    fork at 7.2 GB resident under its 6 GB pin and `graphitron`'s at 5.2 GB under 4 GB: G1 grows the
    heap to its ceiling and keeps it, so a pin acts as a reservation. Three arms, `mvn test -pl
    <module>` under the build lock, interleaved, a warmup discarded, three settled rounds; wall is
    Maven's, life the surefire fork's, peak its `VmHWM`.
    - `graphitron`, `-Xmx4g`: G1 as before 7:50 / 7:42 / 7:26, fork 283 / 275 / 273 s and 5,229 /
      5,311 / 5,230 MB, `generate-test-schemas` 3,872 / 3,816 / 3,859 MB. G1 giving back
      (`-XX:G1PeriodicGCInterval=5000 -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30`) 8:01 /
      8:17 / 7:52, fork 297 / 318 / 297 s and 3,850 / 3,941 / 3,944 MB, `generate-test-schemas`
      3,540 / 3,481 / 3,478 MB. ZGC with `SoftMaxHeapSize=1300m` 8:58 / 9:04 / 9:01, fork 5,247 to
      5,359 MB. Giving back costs about 25 s and holds the fork 1.35 GB lower; taken, in
      `graphitron`'s `graphitron.test.jvmArgs` and `generate-test-schemas`' arguments.
    - `graphitron-model`, `-Xmx6g`: G1 as before 10:31 / 10:11 / 10:00, 7,214 to 7,257 MB; giving
      back 9:58 / 10:32 / 10:17, 7,202 to 7,218 MB, so no lower; ZGC at `SoftMaxHeapSize=2g` ran
      out of heap in every round. At `-Xmx4g` (three rounds beside three of the baseline, 10:28 /
      10:14 / 9:52) the suite ran out of heap every time, after 520 to 544 tests, in a population
      capture. Step 51 says why.
    - One run of `test -pl :graphitron-model,:graphitron` in a systemd user scope (`MemoryHigh` 11
      GB, `MemoryMax` 13 GB) took 18:36, as unscoped. Two such runs side by side were stopped after
      325 s by the trial's own guard: about 110,000 pages swapped out in 20 s while the machine still
      had 12 GB available, which is each scope reclaiming its own pages at `MemoryHigh` during the
      model phase rather than the machine running short. The scope does what it should, keeping a
      build from taking the machine, but at these limits two model phases do not fit side by side
      without swapping, so heavy builds still take the machine's build lock one at a time. The model
      fork's live set has to fall first (step 52).
52. **A test reuses a booted store instead of booting a fresh one.** Open, filed 2026-12-31 (Alf:
    "Hvorfor er heapen så stor? Kan vi gjøre noe?"). Every fresh store parses the schema's views and
    rules before its first capture, about 60 MB live a store at step 21's 334 views and 19 MB at
    step 42's 56, and the 2026-11-11 recording counted 335 stores opened in the model suite and
    about 476 GB allocated a run, mostly planning and store creation. A test that takes a store
    already booted, cleared of its graphs, skips that parse and its allocation.
    - What step 51 found changes the order. `graphitron-model` at `-Xmx4g` fails at one point, and a
      class histogram every 20 s, each after a full collection, says why: the live heap climbs to
      3.9 GB within three minutes and stays between 3.9 and 4.1 GB to the end, where step 43 read a
      peak of about 1.2 GB and the 2026-11-11 recording 2.0 to 2.6. The last histogram is H2's
      parsed statements: `byte[]` 812 MB, `KeywordToken` 787 MB, `IdentifierToken` 574 MB,
      `Object[]` 350 MB, `ExpressionColumn` 165 MB, 237 thousand `Select`s. So what fills the
      ceiling is not booting but statements held for the run, each keeping its token list beside its
      plan, in the population's and the long-lived stores' caches of 4,096 a session (`StoreUse`),
      raised in step 43 without a measurement.
    - Levers for booting: a pool of booted stores a test borrows and clears in foreign-key order
      (step 2's clear, which keeps the statement cache); fewer stores by moving tests onto the
      population (step 3); booting from a copied template was closed on measurement, a copy costing
      more than a boot.
    - The live set, measured 2027-01-01 at `ebe049961a` (Alf, the same day: "La oss se på steg
      52."). Hypotheses written before the runs: H1, a cached statement keeps its tokens only to
      re-parse after a schema change, and H2 has no setting to drop them; H2, the population's
      writers hold most of the statements, so a population cache of 1,024 fits the fork in 4 GB;
      H3, 1,024 brings back step 41's eviction and is slower. Each arm is `mvn test -pl
      :graphitron-model` at `-Xmx6g` under the build lock, peak its fork's `VmHWM`.
    - H1 holds, read in H2 2.5.250's source. `Prepared.sqlTokens` is read only by
      `CommandContainer.recompileIfRequired`, whose `Parser.parse(sql, tokens)` takes null and
      tokenizes again. Every nested query gets its own cloned copy of its span (`Parser.setSQL`),
      and nothing reads those; at the end the cached statements' own lists held about 24 million
      tokens, of about 79 million live in a run alike, so seven tenths are the nested copies `fact-model.adoc`
      describes. No setting drops them; the fix is H2's, keep no tokens for a nested query and
      drop the statement's list after prepare.
    - Where it sits, a census of every open H2 database's session caches every 30 s (temporary
      code, not kept): 42 databases, 94,830 cached statements at the end. 38 are population stores,
      three a catalog and classpath, against step 43's 16; each writer holds 1,577 to 2,971 distinct
      statements, one at the full 4,096. The pooled run readers of a few stores hold 868 to 3,108,
      the four thread-confined `LONG_LIVED` stores 1,749 to 3,072. Class histograms after full
      collections put the live heap at 5.6 GB by the end at 6 GB, `KeywordToken` 1,053 MB, `byte[]`
      1,050, `IdentifierToken` 762, `Object[]` 467, 95 thousand statements, about 58 KB each. So
      the heap is the population's store count times the set each store runs, not a cache sized too
      large: at 4,096 none but one is full, and a smaller one is below every store's set.
    - H3 holds. At 1,024 the suite had run 147 classes when its 25-minute bound stopped it, against
      11:27 and 12:27 for the whole suite at 4,096, the fork still at 7.2 GB. 256 was not run.
    - Emptying the tokens, tried in the harness only: after each population capture, under its
      lock, the writer's cached statements walked by reflection and every `sqlTokens` nulled, 237
      thousand lists in 4.3 s of the run. Live at the end 4.6 GB against 5.6, suite green in 10:23.
      The readers' and thread-confined stores' statements were not walked, and their tokens, 1.1
      GB of them left by the last histogram, would go too if every session were walked.
    - Nothing changed. The architect's reading: the project has so far answered this H2 defect by
      shaping its own SQL and taking no H2 workaround (`fact-model.adoc`, the unwrapped rule), so
      reaching into H2's private state is a ruling for Alf and Filip, and done in the harness only
      it would lower the test heap without lowering what a production store keeps, hiding the
      regression signal the heap pin is for. Open for them: a reflective strip beside `StoreUse`
      for every store, with a guard test that fails on an H2 upgrade and the upstream fix filed as
      its removal condition; or fewer population stores a key, which step 43 priced at about 2:40
      slower at 16 stores; or both. The fork stays at 6 GB.

Steps 44 to 46 dissolve before they speed up ("The best performance improvement is a dissolution",
Alf, 2026-12-05): a check another place enforces is deleted, which *Not in scope* does not forbid,
since the goal's coverage is kept.

A question for production rather than a step here: a bounded `ReadBudget` installs itself with
`SET QUERY_TIMEOUT` when a reader is minted, and that setting empties the statement cache of every
session on the database, the writer's included. The model suite runs it four times, so it costs the
build nothing; what it costs the language server and the tool server depends on how often they mint
a bounded reader, which nobody has counted.

## The plan

It runs in three tracks, which do not wait for each other.
- **Track A** removes most of the work, and decides whether five minutes is reachable at all.
- **Track B** uses the machine, cheaply, now.
- **Track C** is R876 work that shrinks the work further, ranked by this profile.

Each step is priced before it lands, by the method under "Measuring".

### Track A: plan each statement once per test JVM, not once per capture

The mechanism exists already: R1160's `FactGraphs` population. It is captured once per JVM, lazily
and per graph, into long-lived stores (`StoreUse.LONG_LIVED`, a cache holding a whole capture), and
kept in JUnit's root `ExtensionContext` store, closed when the run ends. What costs the build is the
captures that do not go through it, so this track prices that gap and closes it. It invents no second
mechanism.

**A1. Price it first.** This is the decisive experiment, and it comes before anything below is
committed to. Measure the CPU per capture in a test that captures inline (a store booted for the
test, `ONE_CAPTURE`) against the same graph read from the `FactGraphs` population, on a sample of
`graphitron`'s and the model's store-heavy classes. Run interleaved pairs, the first discarded. With
the capture counts in the 2026-11-11 audit, that says how much of the planning share the migration
removes.
- If it is most of it, Track A is the main road to five minutes.
- If it is not, the target is restated from what A1 shows, and this item says so before going on.

*Result (2026-11-11, `roadmap/audits/2026-11-11-what-a-capture-costs-by-store.md`).* It is most of
it, and the target stands. A capture costs about 2.3 s of CPU in an empty store and about 0.3 to
0.45 s in a store that already holds other graphs and has kept its statement cache.
- **Every inline arm lands in the expensive case.** That includes the thread's long-lived store,
  whose clear empties it and invalidates its cache: the referential-integrity toggle the clear
  truncates under throws the cache away.
- **The real run shows the same split.** In `graphitron` and the model, inline captures are 797 of
  1,108 captures and 1,941 of 2,111 thread-seconds. At the populated price they would cost about
  540 s in all.
- **The lever is a populated store, not the population as such,** so A2 gains a shorter road, A2a.
- **Duplicates are second order.** At 0.45 s a capture, A3 is priced against that figure, not 2.3 s.

**A2. The inline captures move onto the population, heaviest first.** This is R1160's migration (the
`fact-documents` skill, each module's `InlineCaptureGateTest` ceiling, 294 call sites in `graphitron`
today). This item adds only the order: classes ranked by the CPU their captures cost in the latest
profile, so the build gains early. A test that needs a store of its own keeps one, as R1160's "What
keeps a store of its own" says.

**A2a. Scoped inline captures go into a store that accumulates instead of clearing.** This is the
harness change A1 points at. It comes ahead of A2's class-by-class order and does not replace it:
- each capture goes in under a graph name of its own;
- each thread keeps one store per catalog and classpath, as the population's shards do, and replaces
  it after about 100 graphs;
- nothing is cleared.

*Priced 2026-11-12 (the A1 audit, § "A2a, priced").* In a spike, three scoped classes went from about
528 to 122 CPU-seconds in interleaved pairs, 77% less. A store retains about 0.9 MB per graph, and
its capture cost doubles over 300 graphs, which sets the limit.

Which tests move:
- **Classes reading only their own graph move.** That is 37 of the 97 classes that borrow the thread
  store, and 12 more that read only relations no capture changes. They carry most of the CPU:
  `EmittedRegistryAgreementTest` alone is 27% of it.
- **The rest keep the clearing store, or a store of their own.** That is 31 classes with an unscoped
  read, and those that write or assert store-wide relations.

*Decided 2026-11-12 (Alf): the route is the `FactGraphs` population.* The ruling is in
`docs/architecture/how-to/testing.adoc`.
- `FactGraphs.Reader.readInline` takes inline SDL into a store lent from a pool kept per catalog and
  classpath, seeded with a ballast graph, and reads it through the select-only connection.
  `EmittedRegistryAgreementTest`, `NodeIdDecodeDefectsTest` and `ArgmappingProjectionDefectsTest`
  read there, and in interleaved pairs they cost 78% less CPU (the A1 audit, § "The `FactGraphs`
  route, priced").
- `InlineCaptures` counts `readInline`, so a moved site stays inline until its SDL becomes a
  document.
- The stores are a pool, not one per thread (Alf, 2026-11-12). A capture borrows a store no
  other capture holds, so concurrent captures never queue on one writing connection, whichever
  threads the engine uses.
- **The rest of the scoped classes move under R1160, not here (Alf, 2026-11-12).** That is about 35
  that read only their own graph and 12 that read only relations no capture changes. R1160 moves
  them onto fact documents, which the population already reads cheaply. A test that has to keep its
  schema inline captures through `readInline`, never through the thread store that clears between
  tests.

The stores booted per capture (`ownStore*`, `BuiltStore`) are a separate 807 s. They follow where
their reason for a store of their own allows.

The spike also found R1177: `reclaim` fails a capture in a store where another graph still names a
vanished schema file.

**A3. Each scenario is captured once per build, not once per module.** The population is per JVM,
so the model's tests, `generate-test-schemas`, `graphitron`, LSP, MCP and the plugin each capture the
same documents again. This step goes beyond R1160: the model's run writes its shards to store files
under `graphitron-model/target`, published with the test jar, and the downstream populations and
`generate-test-schemas` open those instead of capturing. A file whose DDL hash or document set does
not match is refused and captured afresh. Priced on 2026-11-17 from `StoreCostExtension`'s totals
over model and `graphitron` under `-T 1C`: the model captures the 363 documents once, about 110 s of
class time at 0.27 s a capture, on the population's shard threads; `graphitron`'s classes capture
the 192 documents they read again, about 50 s of class time, 15 to 25 s of wall; and
`generate-test-schemas` runs 144 scenarios in 59 s on one thread, capture and generation together.
Opening the files instead takes 40 to 65 s off `graphitron`'s chain, less the opening, which is not
measured. It removes work rather than moving it: warming the population on threads of its own from
the JVM's start, measured the same day, cut the time classes spent waiting from 393 to 179 s and left
the module's wall where it was, the classes' own work slowing by what the waiting fell.

*Found 2026-12-22: as written this does not serve `generate-test-schemas`.* Each scenario there is
captured under an output package of its own (`GenerateTestSchemas.generate`), which the store keeps
(`store_graph_output.output_package`) and a rule reads (`graphitron_error_handler_source_rule`). The
model's population captures the same document with no such package, so it holds a different graph,
and opening its file does not spare the capture. Population files are also deleted when their store
closes since step 36. What is left of the step is the documents `graphitron`, LSP and MCP read again.
Whether it is withdrawn is Alf's and Filip's, and B8 asks the same question.

**A4. Capture code lives in the model, and `graphitron` captures only through its harnesses (Alf,
2026-11-13).** The test stores are then managed in one place, so A2a's pool and A3's shared files
reach every capture. The ruling is in `docs/architecture/how-to/testing.adoc`. In small commits:
- `TestSchemaHelper` captures through `FactGraphs.inline()`, the pool `readInline` uses;
- the tests of what capture writes move to `graphitron-model`, about 31 classes and parts of four
  more. A test that compares a store relation with the walk stays in `graphitron` and retires with
  the walk;
- the generator tests and helpers that still capture take their store from a model harness;
- a structural guard, in the style of `StoreClientBoundaryTest`, fails `graphitron`'s build when its
  main or test code captures directly.

`GraphitronStore.captured`, the call a run starts from, counts as capturing directly (Alf,
2026-11-13): a test driving a whole run takes its captured graph from `CapturedGraphs.open`, a lease
whose store the `FactGraphs` population owns.

**A5. H2's view-index cache of 64.** In the 2026-11-16 counted run, stores reused across captures
prepared the type-backing statement 51 to 97 times at about 1 s each, and a thread-confined store
paid it again on every case. The statement caches are not the cause: a capture prepares 700 to 3,900
distinct statement texts, so its statements leave a 1,024-statement cache between captures anyway,
and planning one again costs milliseconds. What H2 keeps per session is the compiled index of each
view, in a `SmallLRUCache` of `Constants.VIEW_INDEX_CACHE_SIZE`, a constant 64 in h2-2.5.250 that no
property raises. A capture reads hundreds of rule views, so the type-backing view is evicted within
the capture and compiled again by the next. Measured on an empty store built from the DDL, one
session, preparing `graphitron_type_backing_rule` again after N other rule views:

| Prepared after | statement cache 1,024 | statement cache 0 |
|---|---:|---:|
| nothing (first) | 931 ms | 1,062 ms |
| itself | 0.1 ms | 0.3 ms |
| 40 other rule views | 0.0 ms | 0.1 ms |
| 80 other rule views | 0.0 ms | 1,204 ms |
| 160 other rule views | 0.0 ms | 875 ms |

The thread-confined store's clear is not the cause either: its truncate of every base table under
the referential-integrity toggle, the selectivity reset, `ANALYZE`, commits and row writes each leave
the next prepare under a millisecond. Only the type-backing view, the one recursive rule, costs a
second to compile; the others cost 1 to 3 ms, so the eviction matters for it alone. Queue step 1
removes the cost.

**A6. A fresh store opens cheaply.** Set aside 2026-11-17: no longer a lever. Opening took 161 s
over 335 stores in the model's tests on 2026-11-15; the model now boots 142 stores a run and
`graphitron` 20. Timed over 20 opens in a warm JVM, a fresh in-memory store opens in 292 ms: views
106, tables 79, the 3,708 `COMMENT ON` statements 42, the rest under 20 each; a file-backed one in
459 ms, hashing the DDL twice. The comments stay, `StoreCatalog` reading them for the MCP's relation
descriptions. Run as one JDBC batch they cost 38 ms against 42; the DDL cannot run as one script,
H2 recursing once per remaining statement; hashing once and keeping the split DDL saves about 30 ms
an open; opening a copy of a fresh store's file costs 241 ms against 459. Over 142 boots the best of
these is about 4 s of class time.

**A7. A test's catalog is read once.** The catalog skip vouches a catalog by the stamp of the
classpath entry it is generated into. Tests that capture with no classpath pass no entry, so every
capture reflects and upserts the whole catalog again. Measured from a second capture's
`store_graph_write` rows for the `jooq` gatherer.

### Track B: use the machine

**B1. Build independent modules in parallel.** Done 2026-11-17, as a flag on the documented
verification command, `mvn install -Plocal-db -T 1C`, rather than `.mvn/maven.config`: `.mvn/` is
gitignored as the contributor's own, the web-session log redirect plans a file there, and
maven-invoker-plugin's nested builds under `graphitron-maven-plugin/target/it` would inherit it. CI
already ran `-T 1C`, so the gain is the local build's. Measured on trunk bfec416cae, one quiet run
each: 1,483 s serial against 1,378 s parallel, 105 s where 280 s was estimated. LSP, MCP,
roadmap-tool and docs left the chain, but `graphitron` slowed from 437 s to 545 s sharing the
machine with them, and they slowed too (LSP 105 to 174 s, roadmap-tool 50 to 136 s). The chain the
build now waits for is graphitron-model, graphitron, graphitron-maven-plugin and
graphitron-sakila-example, so time off those counts in full and time elsewhere only as it frees
the machine. The release deploy needs no pin, nothing setting `-T` for it.

**B2. Run `generate-test-schemas` in parallel.** `GenerateTestSchemas.main` loops over the
scenarios in one thread: 144 scenarios in 59 s on 2026-11-17, plus about 6 s of JVM start. Give it a
pool, or read the scenarios from A3's store. Most of the 59 s is the same capture A3 removes, so the
two do not add: either takes most of it, and the estimate of about 200 s is withdrawn. Tried 2026-11-17 and set aside: a pool of four took the step from about 71 to about 32 s alone, its
output byte for byte the serial run's, and under `-T 1C` from 151.3 to 101.5 s; but `graphitron`'s tests
then started beside the LSP's and roadmap-tool's and took 332.2 s against 292.1, so the module's span
went from 494.3 to 499.7 s and the build from 1,315 to 1,313 s. The work moved rather than left, and A3
is what takes it out.

**B3. Split the single-thread tails.**
- `EmittedRegistryAgreementTest` becomes one dynamic test per document, so the pool can spread it.
  Tried 2026-11-17 and not landed: the 63 documents ran about three wide, their times summing to
  413 s inside 133 s where the serial sweep took 130 s, since each comparison captures through the
  population's pooled stores and queues on a shard's one writing connection. `graphitron`'s wall went
  from 7:36 to 7:16, one run each, inside the noise. It is deleted with the walk under R876.
- `GeneratorDeterminismTest` is split by its inputs. `GraphCountGrowthGateTest`, which was paired
  with it here, went with step 13.

**B4. Run the invoker in parallel.** Done 2026-11-17: `parallelThreads` 4 on the invoker. Its thirteen
ITs ran one after another, 76 s of the chain; at four threads, interleaved pairs of
`verify -pl :graphitron-maven-plugin` went from 127.4 to 105.7 s, and under `-T 1C` the plugin's span
went from 141.8 to 119.6 s. Four IT Mavens peaked at 2,633 MB together, which a 16 GB runner holds.

**B5. Size the test pools to the machine once A has cut the work.** The pools are fixed at 4, and the
two big forks already run at their 6 GB heap ceiling with 22% of `graphitron`'s CPU in GC. So the
pool and heap are raised together, after A2, and priced. Raising them before Track A only queues
more work for the same heap.

**B6. Let the forks be recorded.** Done 2026-11-12, with no change to the build.
- *The cause.* LSP, MCP and the plugin hard-set `<argLine>@{argLine} --enable-native-access=ALL-UNNAMED</argLine>`,
  and a module that hard-sets its argument line makes surefire ignore `-DargLine`. The `@{argLine}`
  in front is evaluated late against the project's properties, where a command-line `-D` is not, so
  it expands to the root pom's empty `<argLine/>`. `graphitron` and the model set none, and honour it.
  Measured from the "Forking command line" in `mvn -X test` with `-DargLine=-Dgraphitron.b6marker=cli`:
  the marker reached none of the three forks, and the module's own flag did.
- *The route that works everywhere.* The `java` launcher reads `JDK_JAVA_OPTIONS` in every JVM it
  starts, so `JDK_JAVA_OPTIONS='-XX:StartFlightRecording=filename=<dir>/jfr-%p.jfr,settings=default,dumponexit=true'`
  in front of `mvn` writes one recording per process, `%p` expanding on JDK 25: the Maven JVM, each
  surefire fork, and what the build execs, which includes the `generate-test-schemas` JVM and MCP's
  docs index builder. Tell them apart by `jdk.JVMInformation.javaArguments`; the Maven JVM's file is
  the one with the Maven events. Pass the flag this way instead of through `MAVEN_OPTS`, or the Maven
  JVM is recorded twice. Checked on LSP, MCP and the plugin: each wrote a fork recording with samples.
- *Not done, on purpose.* Making `-DargLine` reach those three modules. A root-owned argument line
  with a new property, which the architect consultation raised as the structural fix, would change
  `-DargLine` for the two modules that honour it and rewrite `CoverageAgentWiringCheck`, for a
  profiling convenience. File it separately if a uniform knob is wanted.
- *Owed.* The `build-profile` skill still describes `MAVEN_OPTS` only. Adding the route above belongs
  with the next change that carries a full build, since the skill is outside `roadmap/`.

**B7. Give the chain the machine while LSP, MCP and roadmap-tool run beside it.** Tried 2026-11-17
and set aside; do not try ordering again.
- *What was seen.* The build at a034cb5705 took 1,378 s against 1,316 s at 12a9c3a380, with
  `graphitron`'s span 611 s against 494. Standalone `clean verify -pl :graphitron` at 12a9c3a380,
  6f76a53544 and a034cb5705, interleaved, two runs each, gave 455, 460 and 457 s, tests 335, 335 and
  337 s and `generate-test-schemas` 76, 80 and 72 s: no commit moved it. In the reactor
  `generate-test-schemas` took 151 to 197 s, running beside LSP's and roadmap-tool's tests and MCP's
  docs index.
- *Order.* LSP, MCP and roadmap-tool depend on `graphitron-model` only; the plugin and docs depend on
  them. Starting them after `graphitron` takes a dependency the modules do not have, and Maven 3.9's
  builder has no priority to give instead.
- *Priority and caps.* Their forks and MCP's docs index were pointed at a wrapper `java`, one
  recorded `-T 1C` build per arm on one tree: control 1,360 s, `nice 19` 1,394 s, and
  `-XX:ActiveProcessorCount=2` 1,535 s (that run drifted about 100 s in `graphitron-model`, which it
  cannot touch). `generate-test-schemas` took 165, 161 and 171 s.
- *Why.* Not memory: in the reactor the JVMs' resident sets peaked at 12.4 GB of 30, with 98 MB
  swapped in over the step and none out, and GC paused 3.4 s. The step's own JVM did the same work
  in about 350 CPU-seconds against 205 standalone. The workstation's eight cores carry two hardware
  threads each and turbo above their all-core clock, so a sibling JVM on the paired thread, and the
  clock falling, slow each instruction; nothing waits, so priority has nothing to hand over, and a
  processor count only sizes pools.
- *Why it stops here.* Pinning the siblings to cores (`taskset`) or a temporary dependency could
  still win on this machine, but both tune one laptop's shape, which CI's four vCPUs and other
  developers' machines do not share. The gain left in that window is cutting work, which is A3.

**B8. Tests in modules of their own, so a module's dependents do not wait for its tests.** Tried
2026-12-02 as a spike, `spike/b8-model-runner`, and again 2026-12-22 with a runner for each of the two
modules; neither landed.
- *Why.* The build is one chain. A recorded `mvn clean install -Plocal-db -T 1C` at `4c292e2b`, on a
  4-core sandbox with 15 GB, took 36:12: graphitron-model 859 s (its tests 804 s), graphitron 905 s
  (`generate-test-schemas` 415 s, tests 409 s), the plugin 166 s and sakila-example 218 s, back to
  back. Maven starts a module once everything upstream has finished its lifecycle, tests included,
  though nothing downstream needs those tests to have run. The machine ran at 2.84 of 4 cores
  through the model's tests, about 2.1 in their last six minutes, and 23% of the build's
  core-seconds were idle. `generate-test-schemas` took 415 s because LSP's, MCP's and roadmap-tool's
  tests start with it; it took 76 s alone in B7.
- *The mechanism.* A runner module, `graphitron-model-tests`, packaging `pom`, whose surefire runs
  graphitron-model's own `target/test-classes` and `target/classes` in graphitron-model's directory
  (`testClassesDirectory`, `classesDirectory`, `classpathDependencyExcludes`, `workingDirectory`),
  graphitron-model first among its dependencies and then the model's test and provided ones in its
  order. graphitron-model compiles its tests and packages its test-jar but skips running them, so no
  source moves and the test-jars keep their content. A design pass weighed it against compiling the
  tests twice from a shared source root and against moving the test classes; those notes are not
  kept here. A smoke run passed PersistentStoreTest's 12 cases in the runner.
- *Result.* graphitron started at 79 s instead of 883 s. At 202 s the kernel's OOM killer took the
  runner's fork (exit 137, 4.6 GB resident), used memory having reached 14.6 GB of 15 with the
  model's fork, graphitron's `generate-test-schemas` JVM, LSP's and MCP's forks and Maven running at
  once. LSP's and MCP's forks and the `generate-test-schemas` and docs-index JVMs set no heap then,
  so each could take a quarter of the machine; step 39 has since pinned them. CI's runners have 16
  GB; the workstation has 32.
- *What it would take.* A memory budget first, a measured heap for every JVM the reactor starts
  (step 39 for every test fork and `exec` of `java`; Maven's own JVM and the invoker's builds keep
  the default); then the runner priced in interleaved pairs on the workstation and once on 4 CPUs
  and 16 GB, with its surefire counts and coverage checked against today's. graphitron's runner
  after that, with `generate-test-schemas` and its test compile still on the plugin's chain, since
  the plugin and sakila-example take graphitron's test-jar. A runner states the heap and, for the
  model's, the store count that graphitron-model's pom holds today, moving them rather than copying
  them, since the root's argLine refuses a fork whose module states no heap.
- *Retried 2026-12-22, `graphitron-model-tests` and `graphitron-tests`, on `c4574f1a`.* The runners
  work and the memory does not fit. 4 cores and 16 GB, 1.4 GB of it held by an idle mvnd daemon, one
  run an arm, Maven at `-Xmx3g`, the two spike builds at `-T 3`:

  | build | model fork | outcome |
  |---|---|---|
  | trunk, `-T 1C` | 6 GB, 3 stores | 20:38, green |
  | the model's runner alone | 6 GB, 3 stores | 7:18, green |
  | both runners | 4 GB, 2 stores | model fork out of heap after 21 min; every other module green |
  | both runners | 5 GB, 2 stores | model fork (6.1 GB resident) killed at the box's memory limit after 11 min |

  So no full build with the runners has been green yet. The tests are the same ones: the model's 1,462
  (in the run alone) and `graphitron`'s 3,772 (in both builds) match trunk's name for name, and the
  model runner's fork has the same jars in the same order.
  - *What the edge was worth here.* `graphitron` started 1:40 into the build instead of 8:05, and
    sakila-example's dependencies were done at 13:24 and 14:02 instead of 17:43. That is with every core
    busy: trunk's build left 16% of its core-seconds idle, so about three minutes is the most four cores
    can give. The gain on more cores is still unmeasured; the ceilings are in the measurement of
    2026-12-22 above.
  - *What the memory needs.* The model's fork is resident at 5.0, 6.1 and 7.2 GB for heaps of 4, 5 and
    6, `graphitron`'s at 4.9, Maven's own JVM at up to 3.0 and the invoker's four builds at 1.7, and
    these overlap. At 6 GB that leaves a 16 GB runner next to nothing even without the daemon, so on CI
    B8 waits for step 49: the model's live heap is 4.5 GB at three stores, and 4 GB is too little at two.
  - *Threads count too.* At `-T 3` the plugin was ready when `graphitron` finished and waited 1:52 and
    1:54 for a thread, roadmap-tool and `graphitron`'s runner having taken them. Maven 3 does not
    prefer the chain.
  - *What a landed version would owe.* `mvn test -pl :graphitron-model` and `-pl :graphitron` pass having
    run nothing, CI's per-tier coverage reruns included. The coverage report runs in the tested
    module, before the runner has written its data. And a build that ends red has already installed the
    model. The first two are silent, so each needs an enforcer or a different shape.
  - *The architect's read.* B8 has the direction and A3 does not; the runner is right for pricing the
    edge and wrong to land. A test-support module in the test-jars' place (one of step 47's shapes)
    forces the model's tests into a module with sources of their own, which removes the same edge
    without the silent pass.
- *Alf's and Filip's, before it lands.* A3 publishes the warmed population with the model's test-jar,
  which needs graphitron behind the model's tests, the edge the runner removes, so one of the two is
  withdrawn. Whether `install` may install graphitron-model before its tests have passed. And the
  heap ceiling: two 4 GB forks overlap for the first time, a 6 GB one more so.

### Track C: smaller statements (R876)

The planning that survives Track A is the cost of each statement's shape. H2 searches join orders
exhaustively up to seven tables and re-plans every nested view for each order it tries. The store's
grain ruling (`docs/architecture/explanation/fact-model.adoc` § "Every relation has a grain") is
therefore also this item's largest lever: no view reads a view, rule views stay simple, and a
derivation that would need a complex rule is stored upstream.

This item does not do that work. R876 does, under:
- "No view reads a view, and every rule view is simple, claimed by B";
- "The type-backing closure is stored, not recursed, claimed by B";
- the per-depth writer nodes F leads.

This item ranks them by measured weight, `PathNeeds` (20% of `graphitron`'s samples) and
`OccurrenceSources` (7%) first, and prices each one when it lands, using `store_graph_write.prepare_ms`
and a cold capture.

R876's subtractions also retire the comparisons against the walk: 364 s of `graphitron` class time,
302 s of it one test.

**C1. "H2 brute-force planning of big CTE views dominates test heap"** (filed 2026-11-14, B). The
same planning costs heap as well as time, and in `graphitron` the heap is what fails first. At trunk
`ac48c2b126`, `graphitron` alone at `-Xmx2g` dies at about minute 6, after 2,184 tests: the live heap
after a full GC climbs from 1.2 GB at minute 1 to 2.04 GB at minute 5, thirty full GCs a minute at
the end, and the OutOfMemoryError is H2 planning a CTE (`Optimizer.calculateBruteForceAll` into
`Plan.<init>`, from `CTE.createIndex` under `SelectUnion.preparePlan`). CI gives this fork about
4 GB (a public repository's `ubuntu-latest` has 16 GB and the module pins no heap), so it passes
there; `-Xmx2g` is the margin.

*Measured 2026-11-14 at `a9cb37b7c9`* (`graphitron` alone at `-Xmx2g`, class histograms each minute
from the surefire fork's own pid). The heap is held by parsed SQL, not by data: H2's
`Token$KeywordToken` and `Token$IdentifierToken` hold 500 MB at minute 1 and 790 MB by minute 8, of a
live heap of 1.2 to 2.0 GB, with as much again in `byte[]`. In H2 2.5.250 every parsed statement
(`org.h2.command.Prepared`) keeps its token list in `sqlTokens`, and parsed statements live in each
connection's query cache, which `StoreUse.LONG_LIVED` sizes at 1,024. That run died after 3,149 tests.
With `-Dgraphitron.queryCacheSize=64` the same run passes, 4,588 tests and no OutOfMemoryError, the
live heap at 0.7 to 1.3 GB and the tokens at 290 to 530 MB; but it took 29:41, against 10:01 for the
1,024 cache at `-Xmx4g` under other load. The cache count matters, and the size of what is cached
matters as much: at 64 entries a connection the tokens are still 40% of the heap, so a few cached
statements are individually huge. Smaller statements both plan better and cache fewer tokens (Alf,
2026-11-14), so the lever is the views, with the cache setting chosen after. R876 took
`graphitron_entry_defect_rule` first, 87k characters in 65 branches, moving each into the rule view
of the stage whose facts it reads; the rule and its stage are gone.

*Measured 2026-11-15 on the first step of that.* With 60 of the rule's 65 branches moved into the rule
views of the stages whose facts they read, every view they read replaced by stored relations, and
the statement cache left at 1,024, `graphitron` alone at `-Xmx2g` passes: 4,588 tests, no
OutOfMemoryError, where the same trunk died at 3,149. The live heap after a full GC stays at 0.9 GB
for the first two minutes and 1.4 to 1.6 GB after, against 1.2 to 2.0 GB; the fork ran 46 full
GCs costing 35 s of 776 s, against 331 costing 306 s of 1,058. So the view, not the cache size, was
what held the heap, and the cache keeps its 1,024.

*Measured 2026-11-25: deep unions.* `graphitron-model`'s fork, capped at 4,096 MB, ran out of heap
twice once four arms were added to `graphitron_occurrence_depth_entry_defect_rule`. A heap dump of
it (MAT over every `org.h2.command.Prepared`, 190,457 of them, 78.1 M tokens in 58 sessions) showed
why: H2 parses a chain of `UNION ALL` arms left-deep, and every level of the nesting is a parsed
statement holding the tokens of every arm beneath it, so a chain of n arms keeps about n²/2 arms of
parsed text per session holding its plan. The depth rule alone, 31 arms in 76 copies, held about a
quarter of all tokens. That made deep unions a rule of the fact model (fact-model.adoc's views
section: no view nests a union deeper than seven, gated by `ViewComplexityTest`), and the eighteen
views over it were split into their natural families or bracketed as a balanced tree. The fork's live
heap after a full GC went from a mean of 3,388 MB and a peak of 4,024 MB (142 full GCs) to 2,354 MB
and 3,036 MB (27 full GCs).

Six of those views were bracketed rather than split, each being one statement its writer or reader
takes whole: `graphitron_field_minted_candidate_rule`, `graphitron_occurrence_taken_rule`,
`graphitron_occurrence_node_id_rule`, `graphitron_occurrence_condition_parameter_rule`,
`graphitron_join_path_step_rule` and `lint_violation`. Whether splitting them by family would pay off
was measured before deciding. Method: a private copy of opptak RC58 (graph `opptak-subgraph`), the
views from the built DDL in both forms with identical rows (checked by `EXCEPT` both ways), the
database held open by one connection and a fresh session per statement; times are the median of five
runs after a discarded first, on an idle machine; the plan heap is a separate pass after filling the
page cache, the heap a session holds after preparing. `taken`'s filter-term arm ran over an empty
relation, RC58 predating it.

| View | Form | Statements | Plan heap, MB (sum / largest) | Prepare, ms | Execute, ms |
|---|---|---|---|---|---|
| minted candidate | balanced | 1 | 0.5 | 12 | 11 |
| minted candidate | split | 4 | 0.4 / 0.2 | 15 | 9 |
| taken | balanced | 1 | 0.3 | 6 | 89 |
| taken | split | 4 | 0.2 / 0.1 | 11 | 168 |
| node id | balanced | 1 | 0.8 | 68 | 72 |
| node id | split | 3 | 0.7 / 0.4 | 76 | 148 |
| condition parameter | balanced | 1 | 1.4 | 50 | 166 |
| condition parameter | split | 2 | 2.5 / 1.3 | 90 | 163 |
| join path step | balanced | 1 | 0.8 | 26 | 37 |
| join path step | split | 3 | 1.0 / 0.6 | 9 | 40 |
| lint violation | balanced | 1 | 0.9 | 7 | 275 |
| lint violation | split | 3 | 0.9 / 0.5 | 7 | 221 |

The step rule's real reader, `Steps.position`, run per position per depth, took 34 / 114 ms balanced
against 69 / 249 ms with a query per family and 47 / 131 ms with the families unioned in the read, at
position 0; `LintFindings`' read was 6 / 210 ms balanced against 8 / 225 and 9 / 252. A split also
plans a shared `WITH` once per family (the condition parameter rule's recursive one doubles its
prepare) and turns one write into two to four.

The conclusion (Alf agreed, 2026-11-25): all six stay balanced. The cost was left-deep nesting, which
balancing removes; a plan this size gains nothing from being split. Family splits are for clarity in
defect rules, where a family names what it judges, not for performance.

*Profiled 2026-11-15, `932638c2b7` (before the dissolve) against `924c0f0341`* (the dissolve and the
first view-over-view steps, with every other session's commits between). The machine was otherwise
idle, load 2 to 7. `graphitron` alone at `-Xmx4g`, 4,590 tests on both: H2's parse tokens peak at 818
MB before and 536 MB after (a third less), the live heap at 2.06 GB and 1.64 GB, with 14 and 12 full
GCs and wall time 9:21 and 9:30, so at CI's fork size the collector costs neither side anything.
Cold sis captures, three a side interleaved, medians with the range: the graphitron stages prepare
in 2,139 ms (2,076 to 2,141) before and 2,343 ms (2,329 to 2,419) after, and execute in 37.2 s (36.1
to 38.3) and 28.4 s (28.0 to 29.3). So the smaller statements kept their promise on heap and broke it
on planning time, which more and smaller statements sum to more of. The execution gain is not
statement size: 6.7 s of it is `graphitron_type_backing_rule` reading the stored
`graphitron_code_reference` where it climbed a seven-join view three times, the dissolve itself nets
about 1.7 s (3.5 s gone, 1.8 s back in the stages that took its branches), and a stored call fill
another 0.1 s. Execution pays where a rule stops deriving again what a stage could store. The
oversized rule views cost heap and planning, not time: `occurrence-depth-defects`, holding the 40k
character rule, runs in 0.9 s, while `occurrence-depths` takes 9.4 s, `fetchers` 6.2 s and
`occurrence-bindings` 3.6 s. `occurrence-depths` grew 1.1 s in the span, both from one rule's window
rewritten as a correlated `NOT EXISTS`, six times slower on sis until the priority it compares is
stored.

### Not in scope, and why

* **An incremental build cache** (the Maven Build Cache Extension) makes an unchanged module free,
  which is what most agent verifications want. It does not make a clean build faster, and it changes
  what "verification build" means. That is a policy question for Alf, filed separately if wanted.
* **A different store engine.** Tried as a spike on 2026-12-26 with SQLite, through a layer that
  translates our SQL, and not taken up. It opened an in-memory store in 18 ms against 200 to 230,
  recaptured a 40-unit schema in 1.6 to 1.7 s against 3.4 to 3.8, and ran `graphitron-model`'s tests
  in 4:04 against 6:38, though 94 of the 1,493 failed there and may have stopped early. A small
  capture into a warm store took the same time on both, and `sakila-example`'s generation 1:34
  against 1:42. It planned one rule at 310 s until statistics were shipped with the store, so
  planning would still need managing, and it has no counterpart to H2's file lock or console.
  Its memory and garbage were measured on 2027-01-02, and R1313 now owns the question.
* **Raising JUnit parallelism alone.** It is ruled out by the heap ceiling and the CPU floor; see B5.
* **Dropping or sampling tests.** It is out of scope by the goal.

## Projection (estimates, to be replaced by measurements)

| after | clean build |
|---|---|
| today | 33:56 |
| Track B | about 14 to 16 minutes |
| Track B and the first Track C steps | about 10 to 12 minutes |
| Tracks A, B and C, if A1 shows planning collapsing | about 5 to 8 minutes |

Five minutes needs total CPU of about 2,500 to 3,000 CPU-s, kept at 8 or more busy cores. A1 says
whether that is reachable.

## Measuring

The `build-profile` skill owns the method, and this item follows it:
* Whole-build figures come from a forked, recorded `mvn clean install` on the workstation, with the
  load average under 3 at the start and no other build running. The recording covers JFR in the
  Maven JVM and in every fork, `/proc/stat`, and `ps`, as the 2026-11-11 audit did.
* A step's saving is priced by interleaved pairs, before and after, discarding the first pair, and
  quoted with its spread and in CPU-seconds as well as wall clock.
* A recording locates where the time goes. It never decides what to delete.

## Tests

Nothing about what is tested changes. The build stays green with every test passing, and each step
keeps the counts surefire reports per module. A2 and A3 change where a test's store comes from, by R1160's rules: the population is read-only to
tests, and a test that asserts something about its own boot or lifecycle keeps a store of its own.

## Retired vocabulary

* `docs-build`, the CI job that rebuilt the reactor to render the site (step 26).
* The `inference-axis-coverage` workflow artifact, which carried the leaf-coverage page to it.
* `GraphitronModelStore.compactIfLast`, now `releaseLast`, and with it the rule that every
  file-backed store's last close compacts its file (step 36).
