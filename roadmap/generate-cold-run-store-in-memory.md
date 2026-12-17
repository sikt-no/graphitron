---
id: R1248
title: "graphitron:generate and graphitron:validate hold their fact store in memory"
status: In Review
bucket: dx
priority: 4
theme: dev-loop
depends-on: []
created: 2026-12-10
last-updated: 2026-12-17
---

# graphitron:generate and graphitron:validate hold their fact store in memory

## Goal

`graphitron:generate` and `graphitron:validate` hold their fact store in memory for the length of
the run and write nothing to disk, so a CI build, which always starts from an empty `target/`, stops
paying for a store file nothing will read again. On the consumer that reported it
([issue 589](https://github.com/sikt-no/graphitron/issues/589)) the generate step drops from 25.1 s
to 19.3 s (median of five, ranges not overlapping) and from 65.0 to 53.5 CPU-seconds, with
byte-identical output. Only the two goals whose store somebody reads afterwards keep one on disk:
`graphitron:capture`, whose product is the store, and `graphitron:dev`, whose language server and
query tools read it between rounds.

The *fact store* is the H2 database a run captures the schema, the jOOQ catalog and the classpath
into, and that the generator then reads. A *warm start* is a run that opens the previous run's store
file and skips re-reading inputs it can vouch are unchanged. Today every goal opens a file
(`target/graphitron-model/<stamp>/` for the build goals), which makes a cold run pay H2's page reads,
per-gatherer commits and a `SHUTDOWN COMPACT` at close, in exchange for a warm start that only the
same module's next run could use. On the reporter's numbers that exchange loses even when it pays
out: a warm file run took 21.0 s against 19.3 s cold in memory. In this repository it pays, and
losing it is the cost this item accepts.

Four further changes follow for a consumer. A run that starts warm today no longer does: a rerun
without `clean`, and a module's second and later `generate` or `validate` executions, capture cold
like the first. Measured here, that costs a one-execution rerun 4.7 s on 19.4 s and this
repository's thirteen-execution module 12.1 s on 69.4 s; on the reporter's build the in-memory rerun
was the faster one, so what a consumer pays depends on what its warm start saved. A build goal can
no longer fail on a store it cannot open (a directory it cannot create, a file another process
holds, a file damaged by hand), because it opens none. The diagnostic path changes: a refused
`generate` leaves no store behind to query, so the way to inspect the facts behind a build is
`graphitron:capture`, which exists for that. And the in-memory store costs heap: 574 MB peak after
GC against 314 MB on file on the reporter's build.

## What reads a build goal's store today

Checked against the tree, confirming the issue's reading:

* `AbstractRewriteMojo.runGenerator` (used by `GenerateMojo` and `ValidateMojo` only) and
  `AbstractRewriteMojo.runCapture` (used by `CaptureMojo` only) both open
  `GraphitronModelStore.openAt(ctx.storeDirectory())`, `StoreUse.ONE_CAPTURE`, under the home
  `AbstractRewriteMojo.resolveStoreDirectory` puts at `<build directory>/graphitron-model`.
* `DevMojo` overrides `resolveStoreDirectory` with the per-user cache home and opens its own
  `StoreUse.LONG_LIVED` session store there; its LSP (`StoreAccess`) and MCP readers are handed
  readers off that store and open nothing themselves. `ModulePlan` replaces the module's `generate`
  with the dev round, so no dev session ever reads a build goal's store.
* The only readers of a build goal's file are therefore later runs of a graphitron goal in the same
  module, of two kinds:
  - **the next `mvn` invocation without `clean`**, the warm rerun the reporter measured (21.0 s);
  - **later executions in the same build**, which the issue did not measure.
    `graphitron-sakila-example` binds twelve `generate` executions in one module, eleven of them under
    the module's artifactId as graph name, so executions two to twelve of a cold reactor build are
    warm today: each reopens the file the one before it wrote and skips the classpath entries and
    catalog the previous capture vouched (`ClasspathSourceCapture`, `JooqFactCapture`),
    source-keyed rows being shared across graphs. A consumer binding `validate` and `generate` in
    one module is the same mechanism: the second execution reopens the first's file.
* `GraphitronStore.inMemory()` already describes itself as what a one-shot run should want, and
  `StoreUse` already lets a use say its file is not kept (`POPULATION`). The test population moved
  its stores into memory on the same evidence (R1131 step 15: file I/O 31.6% of `graphitron`'s
  samples on disk, 0.8% in memory, peak heap unchanged).

## Pricing first

Before any code changes, price the arms in this repository, so both kinds of reader are measured
rather than assumed. The arms are switched by a throwaway local patch that makes `runGenerator` open
`GraphitronStore.inMemory()` under a system property, the shape of the issue's spike; it is not
committed.

Method, per the `build-profile` skill: JFR started through `MAVEN_OPTS` with `settings=default`, the
`jfr-maven-extension`'s `MojoEvent` durations read with `mojos.py` (from `--json`), `BUILD SUCCESS`
checked on every run, five interleaved pairs with the warm-up pair discarded, median and spread
quoted. Per run record wall (the `graphitron:generate` events summed), CPU-seconds of the Maven
process, and peak heap after GC (`jdk.GCHeapSummary`), and hash `target/generated-sources/graphitron`
so the arms are shown byte-identical.

Three subjects:

1. **One execution, cold:** `mvn graphitron:generate@rewrite-generate -pl :graphitron-sakila-example
   -Plocal-db -o` with `target/graphitron-model/` deleted before each run. The in-repo analogue of the
   reporter's case.
2. **Eleven executions, cold:** `mvn generate-sources -pl :graphitron-sakila-example -Plocal-db -o`,
   store home deleted before each run. The control for warmth within one build. It also stands in
   for a consumer's `validate` plus `generate` in one module: that is two executions reopening one
   file, the mechanism subject 2 exercises ten times over, so it is not priced separately.
3. **One execution, rerun:** subject 1 with `target/` kept between runs, the file arm warm against
   the in-memory arm. The control for the next invocation without `clean`.

Separately, peak heap under `mvn install -Plocal-db -T 1C`, both arms, so what a parallel reactor
pays for the larger store is recorded (see Open forks, heap).

The decision rule: if subject 1 saves outside the spread and subjects 2 and 3 do not regress beyond
it, the plan below ships as written. If either regresses, the whole item returns to Spec with the
numbers, and Alf and Filip decide between the options under Open forks.

## Pricing result (2026-12-10): subjects 2 and 3 regress

Measured as stated above, on trunk `d74b6ce` with the throwaway switch, by the session that took
the item up. Five interleaved pairs per subject, the first pair discarded; median and [range] of
the other four. `gen` is the summed `graphitron:generate` `MojoEvent` durations, CPU the Maven
process's user plus system seconds, heap the peak `jdk.GCHeapSummary` after GC. Every one of the 31
runs ended in `BUILD SUCCESS`, and `target/generated-sources` plus `generated-resources` (jOOQ's
own output aside) hashed identically on every run, both arms.

[cols="2,1,1,1,1,1,1"]
|===
| Subject | file `gen` (s) | memory `gen` (s) | file CPU (s) | memory CPU (s) | file heap (MB) | memory heap (MB)

| 1. one execution, cold | 44.1 [42.6-46.2] | 35.0 [34.4-37.0] | 111.1 | 93.0 | 727 | 812
| 2. eleven executions, cold | 90.7 [87.8-92.8] | 111.8 [106.0-112.7] | 189.7 | 211.6 | 714 | 911
| 3. one execution, rerun | 24.0 [22.8-24.8] | 32.9 [32.4-33.5] | 67.5 | 85.1 | 306 | 681
|===

Subject 1 saves 9.1 s (21%) outside the spread, as the reporter found. Subject 2 regresses by
21.1 s (23%) and subject 3 by 8.9 s (37%), both outside the spread, so by the decision rule the
item is back in Spec. The `-T 1C` heap reading was not taken, being acceptance evidence for a plan
that no longer ships as written.

Unlike the reporter's consumer (warm file 21.0 s against 19.3 s cold in memory), this repository's
warm start pays well. Where it pays was read off one subject 3 pair's execution samples under
`ModelCapture.capture` (`settings=default`, so a count, not a profile): 465 samples warm on file
against 963 cold in memory. By gatherer, memory against file: `GraphitronAstCapture` 593 against
415, `CodeCapture` 199 against under 3, `GraphQLAstCapture` 50, `ClasspathSourceCapture` 34 against
3, `JooqFactCapture` 26, and `FederationCapture` 25, the last three against under 3 each. So the
warm start's saving is mostly the code gatherer and the graphitron AST anchoring finding nothing
to do, not the classpath and catalog readings this spec named under "What reads a build goal's
store today". That matters to the first option under Open forks: cheaper cold capture would have to
start with `CodeCapture` and `GraphitronAstCapture`.

**Decided (Filip, 2026-12-10): make cold capture cheaper first.** R1255 carried that work (Done
2026-12-15); the decision of 2026-12-14 below replaces its "price again, then ship" step. The numbers the decision was made on: Subject 2 is this repository's own
verification build (`graphitron-sakila-example`) and would cost it about 21 s; subject 3 is a local
rerun without `clean`; subject 1 is a CI build of a one-execution module, the reporter's case.

**Decided (Filip, 2026-12-14): accept the regression R1255 leaves.** R1255 more than halved both
gaps without closing them. Measured on its 4-core sandbox, cold in memory against the file store,
subject 2 now costs +8.5 s across the module's twelve executions (75.4 s against 66.9 s, from 95.5 s
against 72.5 s) and subject 3 +4.7 s (24.1 s against 19.4 s, from 29.3 s against 17.9 s), while
subject 1's saving grew to 7.4 s. What is left is the code gatherer writing about 120,000 classpath
rows into every fresh store, which no plan or statement shape reaches, so this item takes the second
option under Open forks: accept the regression for this repository's twelve-execution fixture.
The acceptance covers both subjects it quotes: subject 3 is one execution rerun without `clean`,
which is any consumer's local build outside `dev` and no property of the fixture, so the Goal states
it as a cost to consumers.

The implementation below was written at take-up and held back, not committed. Its shape (and the
take-up consultation recorded at the end) stands, the decision being to accept the regression.

**Decided (Filip, 2026-12-17): accept subject 2's measured regression, +12.1 s on 69.4 s.** The
acceptance pricing under the implementation handover put subject 2, now thirteen executions, at
+12.1 s [+9.2 to +15.7], over the bound the decision of 2026-12-14 implied on that machine (8.8 s,
or 9.6 s scaled for the thirteenth execution). The Done-gate review left the figure to Filip rather
than read it as accepted; he accepts the measured figure, and the Goal quotes it.

**Signed off (Filip, 2026-12-15): the three questions this spec left open.**

* The candidate text under User documentation is the rule for `mojo-configuration.adoc` § "Where the
  fact store lives", with the page's other edits listed there. The page states it in its own voice
  when this item lands, and that commit's message records the ruling.
* R919 is discarded: the change that lands this item deletes its file and records the discard in the
  changelog, with this item as the reason (Relation to other items).
* Heap takes the recommendation under Open forks: the `-T 1C` peak is a handover reading, not a gate,
  and the manual says the cost in one sentence, as the candidate text does.

## Implementation

* **One composition, one decision.** `runGenerator` and `runCapture` both call
  `GraphitronStore.captured(ctx)`, so "open, then capture" is composed once, and differ only in
  what they do with the store it hands back (`runCapture` closes it at once). `captureModel` stays
  for `DevMojo`'s session rounds only. `captured(ctx)` and `captured(Path, ...)` each branch on a
  null home today (`directory == null` goes to `capturedInMemory`); the branch moves into one
  opener private to `GraphitronStore`, keyed by a nullable home (`null` is `inMemory()`, a path is
  `at(path)`), and both overloads call it, so the branch is stated once. `capturedInMemory`, whose
  only callers are `GraphitronStore` itself, is deleted and its name dropped from `InlineCaptures`'
  arm list. `captured(Path, ...)`'s javadoc states what a null home means.
* **`captured` checks no ownership, and `refuseIfOwnedElsewhere` is deleted.** No production path
  reaches it today: the mojos compose open and capture by hand, and `DevMojo`, whose store is the one
  several modules write, meets a graph name recorded against another directory per partition, with
  a warning (`CompileFacts`, `diagnostics.OwnedGraphPartition`), not with a refusal at the open.
  Routing the mojos through `captured` would make it reachable from `capture` alone, whose
  per-module store has one owner by construction, so it could fire only on a `target/` carried to
  another checkout path (a CI cache restored under another workspace directory) and would blame two
  modules for it. A capture already records the run's base directory on every reading
  (`ModelCapture.writeGraph` upserts `store_graph.base_dir`), so `capture` in that case behaves as
  it does today. Whether the dev store should refuse at its open is not this item's question.
* **Each goal's decision lives in its `resolveStoreDirectory` override, and nowhere else.** The base
  `AbstractRewriteMojo.resolveStoreDirectory` answers `null` (a run that keeps no store);
  `CaptureMojo` overrides it with today's `<build directory>/graphitron-model`, as `DevMojo`
  overrides it with the cache home. The private `buildDirectory` helper becomes package-visible for
  the override. `GenerateMojo` and `ValidateMojo` inherit `null`.
* **`null` has one meaning.** `RunContext.storeDirectory`'s javadoc says today that there is "no
  in-memory fallback behind a null", a sentence from the retired fallback in `openAt`, and that the
  field is populated "from the resolved per-user cache location". It is rewritten: `null` asks for a
  private in-memory store; a named home that cannot be opened fails, as `openAt` does.
* **Dead null handling in `DevMojo` goes.** `DevMojo.resolveStoreDirectory` never returns `null`, so
  the `storeHome != null ? openAt(...) : open(...)` in `execute`, the `storeHome != null` guard on
  the reap report, and the `ctx.storeDirectory() == null` throw in `storeFor` are unreachable and
  are deleted; `DevMojo` keeps opening `openAt(home, StoreUse.LONG_LIVED)` directly.
* **Javadoc and comments describing what is no longer true**, corrected in the same change (prose
  made to match the code, needing no sign-off): `AbstractRewriteMojo.resolveStoreDirectory`;
  `DevMojo.resolveStoreDirectory` ("this is the only override of it"); the `DevMojo.execute`
  comments that say `openAt` falls back to a private in-memory store and that a failure in the open
  is "reworded by openAt's fallback"; `GraphitronModelStore.openAt(Path)`'s "falling back to a
  private in-memory store if another process already holds it" and "Concurrent module builds of one
  workspace share the file" (each module's build store has been its own since they moved under
  `target/`); and the class javadoc's "takes the in-memory fallback".
* **Nothing in `graphitron-model`'s behaviour changes.** `GraphitronModelStore.open`, `openAt`, the
  compaction at the last handle (R914) and `StoreReaper` keep serving `capture` and `dev`.
* A `target/graphitron-model/` left by an earlier version is never read by `generate` again and goes
  with `mvn clean`; a release rotates its stamp segment in any case. Nothing sweeps it.

## User documentation (first-client check)

The rule on `docs/manual/reference/mojo-configuration.adoc` § "Where the fact store lives" changes:
it says all four goals keep a store and there is nothing to configure. Changing a reference page's
rule is a ruling for Alf or Filip to sign off (`roadmap/workflow.adoc`, "Capturing a ruling is a
decision"); the issue asks for exactly this decision. Filip signed off the text below on 2026-12-15:

> Every goal reads a fact store: the database of facts about your schema, your jOOQ catalog and
> your classpath that the generator answers from. Where it lives depends on whether anything reads
> it after the run.
>
> `generate` and `validate` hold it in memory and discard it when the run ends. Nothing reads their
> store afterwards, and a CI build, which starts from an empty `target/`, would pay to write it on
> every run. There is nothing to configure. The store is held on the Maven JVM's heap for the
> length of the run, so a build that runs several Graphitron modules in parallel needs heap for each.
>
> `capture` exists to leave a store behind. It writes one under the module's build directory, at
> `target/graphitron-model/`, removed by `mvn clean`. Run it when you want to query the facts behind
> a build, for instance after `generate` refused a schema.
>
> `dev` keeps its store in your per-user cache, because a session's store is shared: its language
> server and query tools answer from it between builds, so it has to survive a `mvn clean`. That is
> the one case worth a parameter, and `<storeDirectory>` on the `dev` goal is it.
>
> The store never holds anything that cannot be rebuilt from your sources, so deleting it is always
> safe.

Elsewhere on the same page: the `capture` row of the Goals table gains "and leaves it under
`target/graphitron-model/`", and the `storeDirectory` row's closing "why the three build goals have
none" becomes "why the build goals have none". The page's `:description:` names goals and parameter
counts, none of which change, so it stays.

`docs/manual/how-to/dev-loop.adoc`, the paragraph on running builds beside a dev session, quotes a
warning that no code emits any more and describes a cache the build shares with the session, which
it has not since the build goals' stores moved under `target/`. It becomes one sentence: a build in
the same checkout never opens the session's store, so the two do not contend.

`docs/architecture/explanation/fact-model.adoc`, the materialized-views passage: "the fact store is
file-backed and persists warm across builds" becomes "a goal that keeps its store (`dev`, `capture`)
keeps it in a file that persists across runs", which still rules the feature out; and the
`LOCAL TEMPORARY` paragraph's "a store the language server, the MCP server and concurrent module
builds all hold sessions on" drops the module builds, which have not shared a store since each got
its own under `target/`.

## Retired vocabulary

For the Done gate's retirement sweep, over javadoc, comments, `.adoc` and roadmap bodies:

* "could not use the shared fact store for this workspace" (the warning `dev-loop.adoc` quotes).
* The in-memory fallback of `openAt`: "falls back to a private in-memory store", "takes the
  in-memory fallback", "reworded by openAt's fallback", "no in-memory fallback behind a null".
* A build goal's warm start: "All four goals read and write a fact store, which is what lets a run
  start from the previous run's rows", "persists warm across builds", and a build store shared by
  "concurrent module builds" of a workspace.
* "the three build goals" (the `storeDirectory` row).
* `GraphitronStore.capturedInMemory`, and `GraphitronStore.refuseIfOwnedElsewhere` with its message
  "is already recorded in the fact store for".
* `DevMojo.storeFor` and its message "there is no in-memory store to fall back to"; the
  `AbstractRewriteMojo.observation()` hook (added at implementation, see the handover).

## Tests

* **Invoker IT (real Maven):** `graphitron-maven-plugin/src/it/basic-generate/verify.groovy` asserts
  that `target/graphitron-model` does not exist after the run: the goal left no store. The existing
  `capture-only` IT keeps asserting exactly one `store.mv.db` under that home, which pins that
  `capture` still writes one.
* **Four IT assertions become vacuous and are deleted.** `jooq-below-minimum`,
  `plugin-block-mediated-jooq`, `plugin-block-second-jooq` and `plugin-block-transitive-jooq` run
  `generate` and assert `target/graphitron-model` absent as evidence that the refusal ran before the
  store opened. A `generate` never creates that directory now, so the assertion would pass with the
  check moved after the open; their other assertions (the refusal's message, nothing generated)
  stay. The ordering still matters where a file is opened: for `dev` it is pinned by
  `DevMojoTest.aRefusedRealmFailsBeforeTheStoreOpens`; for `capture` it is the first statement of
  `runCapture` and is not pinned by a test today, which this item leaves as it is.
* **Unit tier:** `DevMojoTest.resolveStoreDirectory_isTheUserCacheAndNotTheBuildDirectory` already
  pins `CaptureMojo`'s home against the dev home and keeps passing through the override; a case
  beside it pins that `GenerateMojo` and `ValidateMojo` resolve no home, which is now the value the
  opener behind `captured(ctx)` reads to decide.
* **Compilation and execution tiers, unchanged:** `graphitron-sakila-example`'s twelve executions
  now generate from in-memory stores, and its compile and `GraphQLQueryTest` runs are the evidence
  that output is unaffected on the multi-execution shape.
* **The deleted refusal's pin goes with it.** `PersistentStoreTest.aRunGetsTheStoreItAskedFor`
  ends with a colliding run under another base directory, refused with the `<graphName>` message;
  those assertions are deleted, and the test's file and in-memory halves stay. `capture`'s
  behaviour is unchanged, so nothing new is pinned for it.
* No pipeline-tier test: no relation, rule or defect changes.

## Acceptance evidence

The pricing above, re-run on the implementing branch against trunk for all three subjects and the
`-T 1C` heap reading, quoted in the In Review handover with medians, spreads, CPU-seconds, peak heap
and the generated-sources hashes. Subject 1 shows a saving outside the spread; subjects 2 and 3 show
no regression outside it beyond what the decision of 2026-12-14 accepts: subjects 2 and 3 may
regress by as much as R1255's acceptance result measured (+8.5 s and +4.7 s on its machine, or the
same share of the file store's figure on another), and not by more outside the spread. The reporter's own figure is the consumer evidence and is not
reproducible here; the issue reply asks them to re-measure on the release that carries this.

## Open forks

**If subject 2 or 3 regresses (decided 2026-12-10: the first option, as R1255; decided 2026-12-14,
on what R1255 left: the second, accept it).** The options are to make per-source capture cheaper, so
a cold classpath and catalog reading costs less than the file I/O it replaces (the direction R1131
already takes), or to accept the regression, which falls on a module with several executions and on
a rerun without `clean`. Reading Maven's plan to keep a file when a later execution will reopen it
is not offered: placement would depend on an inferred input, the plan knows nothing of command-line
goals or of the next invocation, and the manual could not explain it. Nor is a JVM-wide in-memory
store shared by a module's executions: nothing tells a mojo which execution is the module's last, so
the store would live until JVM exit, which under `mvnd` is never.

**An opt-in parameter (the issue's option 2).** Not recommended: it contradicts the manual's
"nothing to configure", and the reporter's numbers show in-memory winning on a warm rerun too.

**Heap (decided, Filip, 2026-12-15: the recommendation).** Maven's JVM keeps its default heap, so a consumer
building several Graphitron modules with `-T` pays for each module's store at once, without being
told. Recommendation: the `-T 1C` peak is recorded in the handover but is not a gate, and the manual
says the cost in one sentence (the draft above does). The alternative is to make a bound on that
peak part of the decision rule; that needs a number nobody has stated.

**Warm reruns for build goals later.** R1131 step 14's "Tier 1" (an unchanged reading skips the
anchor phase and the derivation) is stated as the dev loop's precondition, not the build goals'.
If it lands and a build goal should get its payoff, that decision revisits this one with numbers.

## Relation to other items

* **R914** (Done): compaction at the last handle stays for `capture` and `dev`; build goals stop
  paying it.
* **R917** (store too large to service): build goals can no longer meet such a store, so its scope
  narrows to `dev`, `capture` and a pinned `-Dgraphitron.store.directory`. No conflict.
* **R919** (two processes in one checkout both keep a warm store): **discarded in this change,
  signed off by Filip on 2026-12-15.** Its goal is that `graphitron:dev` beside `quarkus:dev`
  "gets a warm start in both". `quarkus:dev` runs the module's `graphitron:generate`, and this item
  rules that `generate` never starts warm, so that goal becomes unreachable by decision rather than
  narrowed. The change that lands this item deletes R919's file and records the discard in the
  changelog with this item as the reason.
* **R937** (compaction on every close): removes every `graphitron:generate` from its exposure,
  leaving `dev`, `capture` and the language-server and MCP shutdowns.
* **R938** (view count at every open): an in-memory open executes the DDL every run, as a cold
  file open does; the reporter's numbers already include it. No change to that item.
* **R1131** (clean build under five minutes): `graphitron-sakila-example`'s `graphitron:generate`
  was 113.5 s of a measured clean build (`build-profile` skill), so subject 2 also prices this item's
  effect on our own verification build.

## Out of scope

The issue's other lever, snapshotting `graphitron_result_rule` once per round in `Results`, is a
capture cost and not a store-backing one. On trunk `Results.derive` already stages the rule's rows
once per depth (`RuleText.fill` into its stage) and fills the levels from the stage, so it appears
to have landed in another form since the issue's commit; re-measure before filing anything.

## Architect consultation

`principles-architect`, consulted by the coordinating session on the first draft (2026-12-10). It
found the direction sound and "nothing in `graphitron-model` changes" correct. Its points and what
was done with each:

1. **The split was stated twice** (`runGenerator` hard-coding `inMemory()` while the resolver
   returned a `null` nothing read, so the unit test pinned a dead value); one opener reading
   `ctx.storeDirectory()`, lifted from `GraphitronStore.captured`, so each goal decides only in its
   resolver. *Adopted:* Implementation, first two bullets; the unit test now pins the value the
   opener reads.
2. **`null` must have one meaning**, and `RunContext`'s javadoc contradicts it (the earlier draft
   wrongly said it already agreed); delete `DevMojo`'s dead null branches and sweep the fallback
   prose in `openAt` and `DevMojo`. *Adopted:* Implementation, bullets three to five; the false
   claim is gone.
3. **Four ITs become vacuous** where they assert the store home absent as evidence of
   check-before-open. *Adopted:* deleted, with the reason, and where the ordering stays pinned (`dev`)
   or unpinned (`capture`) named under Tests.
4. **Price the warm rerun; say whether subject 2 stands in for validate-plus-generate; put heap in
   the rule or say it is not a gate; regress returns the whole item to Spec.** *Adopted:* subject 3
   added; subject 2 stated as standing in, with the reason; heap is an open question for Alf and
   Filip with a recommendation, plus a `-T 1C` reading; the regress branch returns the whole item.
5. **Reading Maven's plan is the weaker fallback.** *Adopted:* removed; the regress options are now
   cheaper per-source capture or accepting the fixture's regression, for Alf and Filip.
6. **R919 is answered, not narrowed**, and should be proposed for discard. *Adopted as a proposal:*
   recorded under Relation to other items for sign-off; R919's file is not touched by this spec.
7. **Prose and retired vocabulary**: the `storeDirectory` row, the page's `:description:`,
   `fact-model.adoc`'s two passages, `openAt`'s "concurrent module builds", and a `Retired
   vocabulary` section. *Adapted:* all adopted except the `:description:`, which names goals and
   parameter counts that do not change, so it stays.

**At take-up** (2026-12-10, the implementing session), on the concrete shape, which was written
but not committed once the pricing returned the item to Spec:

1. **Delete `GraphitronStore.capturedInMemory`** rather than keep it as a delegate: its only
   callers were `GraphitronStore` itself, and a second public name for `captured(null, ...)` is the
   duplicate this item removes. *Adopted:* deleted, its name dropped from `InlineCaptures`' arm
   list; it belongs under Retired vocabulary when this ships.
2. **The mojos call `GraphitronStore.captured(ctx)`** rather than a new public opener, so "open,
   then capture" is composed once: the mojos composed it by hand and skipped
   `refuseIfOwnedElsewhere`, whose javadoc says every owner passes it. *Adopted:* `runGenerator`
   and `runCapture` both go through `captured(ctx)`; the nullable-home opener is private to
   `GraphitronStore`; `captureModel` stays for `DevMojo`'s session rounds only.
3. **`captured(Path, ...)`'s javadoc states null's meaning.** *Adopted.*

**At revision** (2026-12-16, the revising session), on review round 1's second finding:

1. **Delete `refuseIfOwnedElsewhere` rather than let `capture` gain it.** Nothing in production
   reaches it; the one store several modules write, `dev`'s, handles the collision per partition
   with a warning; a per-module build store has one owner and `ModelCapture.writeGraph` already
   records each run's base directory, so the refusal would stop a run with nothing wrong. Making it
   reachable would be a new refusal a consumer meets, a ruling this item never asked for.
   *Adopted:* Implementation, second bullet; Retired vocabulary. The consultation said no test pins
   the refusal; `PersistentStoreTest.aRunGetsTheStoreItAskedFor` does, so its colliding-run half is
   deleted (Tests).

## Reviewer findings

Spec → Ready review (session_01FY5UvvazRzDRMc4qF2FHrW), 2026-12-15: request revisions, questions 1 and 2.

Every symbol, test, IT, doc passage and item the spec names exists as named. Two stale counts are
corrected in this commit: `graphitron-sakila-example` binds twelve `generate` executions now, eleven
under its artifactId.

1. **Question 1: the goal states the gains and not the cost it accepted.** The Goal's consumer
   changes are the cold saving, no store-open failures, `capture` as the diagnostic path, and heap.
   It does not say that a module's next run without `clean`, and a module's second and later
   executions, lose their warm start, though this spec measured that (+4.7 s on 19.4 s for subject
   3, +8.5 s for subject 2) and accepted it. The Goal's "that exchange loses even when it pays out"
   is the reporter's reading; this repository's says the opposite, and a reader of the Goal alone
   cannot tell. The decision of 2026-12-14 is also worded as accepting the regression "for this
   repository's twelve-execution fixture", but subject 3 is one execution rerun without `clean`,
   which is any consumer's local `mvn compile` loop outside `dev`, not a shape of the fixture.
   Satisfied by a Goal that names this cost beside the others, with the numbers, and a decision
   whose wording covers the one-execution rerun (confirmed by Filip if it was not meant to). Whether
   the manual's draft says it is the author's call.

   *Author (2026-12-16):* the Goal names the lost warm start as the first consumer change, with
   both figures and the reporter's contrary reading, and answers the reporter's line with this
   repository's. The decision of 2026-12-14 now says it covers subject 3 as a consumer's rerun, and
   the accepted option under Open forks no longer calls it a fixture shape. The manual draft, signed
   off on 2026-12-15, is unchanged: it states where the store lives and what it costs in heap, and a
   timing that varies by consumer belongs in the release note rather than the reference page.

2. **Question 2: the Implementation section describes the shape the take-up consultation
   replaced.** Implementation's first bullet has `runGenerator` and `runCapture` open through a new
   opener and then capture; the take-up consultation, which the spec says "stands", has them call
   `GraphitronStore.captured(ctx)`, makes that opener private, deletes `capturedInMemory` and keeps
   `captureModel` for `DevMojo` alone. An implementer has to merge the two by hand. The take-up
   shape also carries consequences no plan section states: `capturedInMemory` is missing from
   Retired vocabulary, though point 1 says it belongs there, and its name has to leave
   `InlineCaptures`' arm list; and `capture` gains `refuseIfOwnedElsewhere`, a refusal it does not
   make today. That check is not a no-op on `capture`'s per-module file in every case: a `target/`
   carried to another checkout path (a CI cache restored under a different workspace directory)
   records another base directory for the same graph name, and the run would be refused with the
   message about two modules claiming one name. Satisfied by folding the take-up shape into
   Implementation, adding `capturedInMemory` to Retired vocabulary, and stating under Implementation
   and Tests whether `capture` is meant to gain that refusal and what pins it.

   *Author (2026-12-16):* Implementation's first bullet is now the take-up shape. `capture` gains no
   refusal: `refuseIfOwnedElsewhere`, which no production path reaches, is deleted (Implementation,
   second bullet), with `capturedInMemory`, under Retired vocabulary; Tests deletes the colliding-run
   half of `PersistentStoreTest.aRunGetsTheStoreItAskedFor` that pins it. Recorded under Architect
   consultation, "At revision".

Ready once the Goal states the accepted cost and Implementation is the shape to build.

In Review → Done review (session_01FY5UvrjV4Sv2PhXHdxCZ1R), 2026-12-16: request rework, question 2,
with one retirement-sweep miss.

Question 1 holds. The delivered tree is the Implementation section's shape, with no substitutions:
`runGenerator` and `runCapture` both go through `GraphitronStore.captured(ctx)`, the null-home
branch sits in one private `opened(Path)`, the base `resolveStoreDirectory` answers `null`,
`CaptureMojo` and `DevMojo` override it, and `capturedInMemory`, `refuseIfOwnedElsewhere`,
`storeFor`, `observation()` and `DevMojo`'s dead null branches are gone. `captured` closes the store
when the capture throws, so a refused `generate` drops its in-memory database (`dropOnClose` issues
`SHUTDOWN`) rather than leaving it to `DB_CLOSE_DELAY=-1`, which matters under `mvnd`. The
reference page states the signed-off text verbatim, `dev-loop.adoc` and `fact-model.adoc` follow
it, R919 is deleted with its changelog line, and the user-facing-doc check is clean (no item ids,
phases or slugs in the three `.adoc` changes). No delivered test asserts on generated method
bodies. The verification build, `mvn install -Plocal-db -T 1C` on `f89b24c` plus two roadmap-only
commits, was green apart from one `graphitron-model` failure that this item does not cause and
that passed on rerun: `FactGraphsTest.aNestedReadSeesItsOwnCapture`, which fails when other
classes sharing the population have already captured every document beside
`scenarios/field-key-row`. All 13 invoker ITs passed, `basic-generate`'s new assertion and
`capture-only`'s store among them.

1. **Question 2: the acceptance evidence the spec named does not show subject 2 inside the
   accepted bound, and the handover hands the reading on rather than settling it.** Acceptance
   evidence says subjects 2 and 3 "may regress by as much as R1255's acceptance result measured
   (... or the same share of the file store's figure on another), and not by more outside the
   spread". Subject 2 measured +12.1 s, per-pair [+9.2 to +15.7]. The same-share bound is
   8.5/66.9 of 69.4 s, so 8.8 s, and every one of the four pairs is over it. The handover scales
   the bound to 9.6 s for the thirteenth execution, which is a reasonable adjustment but is not in
   the spec; even under it, the median is 2.5 s over and only the lowest pair falls inside. The
   handover says itself that this "is for the reviewer and for Filip to weigh". The bound
   is the number Filip accepted on 2026-12-14, and the decision rule under "Pricing first" sends a
   regression beyond it to Alf and Filip. A reviewer reading +12.1 s as accepted would be making
   that ruling for them. Subject 1 (-6.4 s, outside the spread) and subject 3 (+3.8 s, inside the
   accepted 24%) hold. Satisfied by either of two things: Filip's ruling on the measured subject 2
   figure (or on the scaled bound), recorded in this body under the decisions with its date,
   which is the expected path since nothing in the code would change; or a re-pricing of subject
   2 whose regression sits within the bound under the spec's own reading. If Filip rules, the Goal's
   "8.5 s on 66.9 s" for the twelve-execution module should give the figure he accepted, since
   the Goal is what a consumer reads.

2. **Retirement sweep: "the three build goals" survives in `graphitron-maven-plugin/pom.xml`.**
   The surefire `systemPropertyVariables` comment says "The three build goals put their store under
   the module's build directory and ignore this". That is a declared retired term, and the
   sentence is false now: `generate` and `validate` put no store anywhere. The conclusion (they
   ignore the property) still holds, so the fix is prose only. In the same file, the invoker
   comment beside it says "each is cloned to its own directory and keeps its store there" and "Every IT
   runs generate or capture, whose store is the module's own build output under the clone's
   target/". That paraphrases the retired mechanism: most of those ITs run `generate`, which keeps
   no store, and only `capture-only` checks where a store goes. A paraphrase in a touched area
   is something the sweep is meant to catch. Not blocking alone; fix it in the same pass as 1.
   Lower priority, since it describes `openAt` and is arguably still true of `capture` and `dev`:
   `GraphitronModelStore`'s class javadoc still says a file's sharing "covers a reactor build's
   modules (they run in the Maven JVM)", which no build goal's store now does.

Corrected in passing: the handover named the execution added since the acceptance figure as
`rewrite-generate-outbox-begin`. That execution existed before. The one `882b51f` added is
`rewrite-generate-outbox-every-mutation`.

Done once Filip's ruling on subject 2 is in this body (or a re-pricing lands within the bound) and
the `pom.xml` comments say what is true.

## Implementation handover (2026-12-16)

Landed in `f4df813` (session_01FY5UvvNjF6Yo1kVv3JwX8d), on the Implementation section's shape. Full
`mvnd install -Plocal-db -T 1C` green on that tree (17:25 wall): all 13 invoker ITs, `DevMojoTest`
with the new `resolveStoreDirectory_isNoHomeForGenerateAndValidate`, `PersistentStoreTest` (12).
One comment-only rewrap in `AbstractRewriteMojo.checkDependencyFloor`'s javadoc was made while the
build ran; it touches no `{@link}`.

**Where to look for completeness.** `basic-generate/verify.groovy` (no `target/graphitron-model`
after `generate`), `capture-only` (one `store.mv.db` under that home), the unit case above, and the
pricing below, whose memory arm left no store directory on every one of its 32 runs.

**Beyond the Implementation section, from the take-up consultation** (`principles-architect`,
2026-12-16, on the code as it stood), each a deletion the section's own bullets imply:

1. *Adopted:* `DevMojo.storeFor`'s `openAt` arm was reached only by two `DevMojoTest` cases whose
   context named a home; they now inject an in-memory `sessionStore` as the other cases do, and
   `storeFor` is deleted (the passes read `sessionStore`). Its sentence on the writers taking turns
   moved onto the field's comment. Two file stores those tests opened and never closed go with it.
2. *Adopted:* `captureModel` moved into `DevMojo`, its only caller, private, and the
   `observation()` hook left `AbstractRewriteMojo`, so no one-shot goal can override a hook the
   `captured(ctx)` path never consults.
3. *Adopted as the spec said:* `RunContext.storeDirectory` keeps its nullable field, javadoc
   rewritten.
4. *Nothing to do:* `StoreUse.ONE_CAPTURE` still names the one-capture statement cache.
5. *Adopted:* stale prose the list missed: `GraphitronModelStore`'s class javadoc (homes, the
   reactor's modules), `SWEPT_HOMES`, `reader`'s "in-memory fallback" paragraph, `fileUrl`'s
   "costs warmth" promise, `stampMatches`; `DevMojo`'s `storeDirectory` parameter and
   `startStoreConsole` javadoc; `checkDependencyFloor`. Also `PersistentStoreTest`'s class javadoc,
   and "concurrent module builds" in two roadmap bodies (`derived-read-cost-is-a-shape-problem`
   loses `.capturedInMemory`, `trace-writer-disabled-for-rest-of-fork` the module builds).
6. *Adopted:* see 5.
7. *Not taken:* moving `openAt(Path)`'s javadoc to the two-argument overload; prose only, and the
   one-argument overload keeps its 30 test callers.

R919 is deleted and its discard recorded in the changelog, as signed off.

### Acceptance pricing

Method as under "Pricing first": JFR `settings=default` through `MAVEN_OPTS`, plain `mvn -o`,
`MojoEvent` durations from `--json`, five interleaved pairs per subject with the first discarded;
median and [range] of the other four. The arms differ only in the local repository the plugin
resolves from: the file arm is trunk at `903a87a` (this item's In Progress commit, the code before
it), the memory arm `f4df813`. CPU is the Maven process's user plus system seconds, heap the peak
`jdk.GCHeapSummary` after GC. All 30 recorded runs ended in `BUILD SUCCESS`, and
`target/generated-sources/graphitron` plus `target/generated-resources` hashed `d493cfb0882b` on
every run of both arms.

[cols="2,1,1,1,1,1,1,1"]
|===
| Subject | file `gen` (s) | memory `gen` (s) | per-pair difference (s) | file CPU (s) | memory CPU (s) | file heap (MB) | memory heap (MB)

| 1. one execution, cold | 26.7 [25.1-28.5] | 20.2 [18.3-22.3] | -6.4 [-7.0 to -6.1] | 73.9 | 60.1 | 638 | 674
| 2. thirteen executions, cold | 69.4 [66.4-71.5] | 81.5 [80.7-82.1] | +12.1 [+9.2 to +15.7] | 142.4 | 157.3 | 681 | 812
| 3. one execution, rerun | 19.9 [17.6-20.5] | 23.6 [22.1-24.2] | +3.8 [+1.6 to +6.6] | 54.6 | 68.7 | 279 | 657
|===

* **Subject 1** saves 6.4 s (24%), every pair on the saving side and well outside the spread.
* **Subject 3** costs 3.8 s (19% of the file figure), inside what the decision of 2026-12-14
  accepts (+4.7 s on 19.4 s, 24%).
* **Subject 2 costs more than the acceptance figure, and this is for the reviewer and for Filip
  to weigh, not settled here.** It costs 12.1 s (17% of the file figure). The decision accepted
  +8.5 s on 66.9 s (13%), which is 8.8 s on this machine's file figure. The module has gained a
  thirteenth `generate` execution since (`rewrite-generate-outbox-every-mutation`, `882b51f`): the warm start
  is lost on every execution after the first, so the accepted figure was for eleven warm
  executions and this measures twelve. Scaled for that, the bound is 9.6 s. That sits inside the
  per-pair spread (+9.2 to +15.7); the unscaled 8.8 s sits just below its low end. The median
  regression is over either bound by 2.5 to 3.3 s. The per-execution cost (about 1 s for each
  warm execution lost) matches subject 3's 3.8 s for one lost warm start only roughly; I found no
  separate cause and did not look for one.
* **Heap under `-T 1C`**, a handover reading and no gate (Filip, 2026-12-15): one
  `mvn install -Plocal-db -T 1C -DskipTests -o` per arm, docs module excluded, all 13
  `generate` executions run in both. Peak after GC: file 2365 MB, memory 1990 MB. A second pair
  taken with the docs module in read 2257 against 2695. The parallel compile dominates the
  reactor's peak, so neither reading shows the stores' heap; the per-subject figures above are
  where it shows (subject 3: 279 against 657 MB).


## Rework handover (2026-12-17)

For the Done-gate review's two findings, by session_01FY5UvwFrn7bp3UwU8kCtw7.

1. **Subject 2:** Filip's ruling is recorded under the decisions above (2026-12-17, accept +12.1 s
   on 69.4 s), and the Goal quotes that figure for the thirteen-execution module. No code changed,
   so the acceptance pricing stands as measured.
2. **Retirement sweep:** `docs(R1248)` rewrites the `graphitron-maven-plugin/pom.xml` comments. The
   surefire comment names `generate` and `validate` (no store) and `capture` (one under the
   module's build directory), all three ignoring the dev pin. The invoker comments say which IT
   checks each goal's placement (`basic-generate` none, `capture-only` one), and the "What it costs"
   paragraph drops its citation of `WarmStartRefreshTest.aSiblingGraphsPartitionSurvivesARefresh`,
   a test that no longer exists. `GraphitronModelStore`'s javadoc no longer has a reactor build's
   modules sharing one file: the class javadoc, `openAt(Path)`, `SWEPT_HOMES` and
   `LOCK_TIMEOUT_MILLIS` now name the connections that share a file (one dev session's writer and
   the readers it mints) and the stores that are files (`capture`'s, one per module, and the dev
   session's).

**Architect consultation** (`principles-architect`, on the first draft of 2): it caught that the
first rewording, "a dev session's modules (they run in its one JVM)", was wrong, since one
`DevMojo` execution serves one module and another module's session is a second process that
`openAt` refuses; it named the four further passages and the dead test citation. All adopted.
Noted and not taken, being outside this item: `openAt`'s failure message names a dev session in
the same checkout as the likely holder, which is wrong for `capture`'s file and is a message change
a consumer sees; and `console(int)`'s javadoc calls several dev sessions in one workspace the
ordinary case, which predates this item.

Retired-vocabulary sweep over javadoc, comments, `.adoc` and roadmap bodies outside this item and
the changelog: no hits.
