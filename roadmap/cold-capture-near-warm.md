---
id: R1255
title: "A cold capture plans as a warm one does and inserts what it reads first"
status: In Review
bucket: dx
priority: 4
theme: dev-loop
depends-on: []
created: 2026-12-10
last-updated: 2026-12-15
---

# A cold capture plans as a warm one does and inserts what it reads first

## Goal

A capture into an empty fact store plans its statements as well as a capture into the previous
run's store does, and writes the rows of a source or classpath it is the first to read with plain
inserts. Together these take more than half off what a cold capture costs over a warm one. The *fact
store* is the H2 database a run captures the schema, the jOOQ catalog and the classpath into before
the generator reads it. A *cold* capture starts from an empty store; a *warm* one reopens the store
an earlier run left and skips what it can vouch is unchanged. On this repository, with the store held
in memory as R1248 proposes, the extra cost of a cold `graphitron-sakila-example` build over a warm
one on file falls from 23.0 s to 8.5 s across the module's twelve `graphitron:generate` executions,
and from 11.4 s to 4.7 s for one execution rerun without `clean` (Acceptance result below).

What is left is the code gatherer, the capture step that reads the classpath's classfiles, writing
about 120,000 rows into every fresh store, where a store kept on file writes them once. No query plan
or statement shape reaches that; only writing fewer rows or keeping the store would. **Decided
(Filip, 2026-12-14): accept that remainder.** R1248 takes its option to accept the regression for
this repository's twelve-execution fixture, whose shape few consumers share, and holds `generate` and
`validate` stores in memory on these numbers. The open forks this item sent to Alf and Filip are
closed by that decision: the code family's volume is not cut, and the statistics cadence between
anchor stages was never needed, since the key fixes alone brought the misplanned statements to a
warm store's figures.

Nothing changes in what a capture writes: the rows of a cold capture and a warm one are the same,
as they are today, with one pre-existing exception this item found and does not change: a held
entry reopened beside a new one keeps `code_throwable_supertype` rows a single reading does not
write, on the staged path as on the insert path (R1260). What changes is how a cold store gets there. Before this item the two subjects regressed for
different reasons, measured below. One execution rerun (subject 3) loses most to the anchor phase
planning its statements against tables no analysis has reached, which a warm store never does
because H2 keeps the last run's statistics across a reopen. Eleven executions (subject 2) lose
almost all of it to the code gatherer writing the whole classpath's code rows into every one of
eleven fresh stores, where on file executions two to eleven find them already written.

## Where the gap is

Measured before this item, on trunk as it stood; the premise the two parts below were built on.

### Subject 3: one execution, rerun

Measured 2026-12-10 on trunk `304935c` by the session that specced this item, in a 4-core sandbox,
so the absolute figures are lower than R1248's workstation figures and only the ratios carry over.
Subject: R1248's subject 3, `mvn graphitron:generate@rewrite-generate -pl :graphitron-sakila-example
-Plocal-db -o`, the `graphitron:generate` `MojoEvent` duration read with the `build-profile` skill's
`mojos.py`, JFR at `settings=default`, arms interleaved, the first round discarded, median and
[range] of the other seven. Every run ended in `BUILD SUCCESS`. The arms were switched by
throwaway probes that are not committed (a property-gated `GraphitronStore.inMemory()` in
`AbstractRewriteMojo.runGenerator`, as R1248 priced with, and the two `ANALYZE` probes below).

[cols="3,1,1"]
|===
| Arm | `generate` (s) | against warm

| cold, store in memory | 25.0 [23.2-27.7] | +7.1
| cold in memory, whole-store `ANALYZE SAMPLE_SIZE 1000` before every anchor stage | 20.8 [20.3-21.2] | +2.9
| cold in memory, one `ANALYZE` of the changed tables just before `GraphitronAstCapture` | 22.5 [19.6-24.3] | +4.6
| warm, the previous run's file store | 17.9 [17.1-19.3] |
|===

Statistics during the anchor phase are worth about 4 s of the 7 s gap even when the probe pays a
whole-store analysis forty times over. One analysis at the gatherer boundary is not a substitute:
its runs fall in two groups, about 19.7 s and about 23.5 s, so a plan chosen from statistics on the
base facts alone, with every derived table still empty, flips from run to run.

Where the samples go, one run per arm at `settings=profile` (a count of execution samples under
`ModelCapture.capture`, attributed to the first graphitron caller outside `RuleText` and the sink;
single runs, so differences of a few dozen are noise):

[cols="3,1,1,1"]
|===
| Caller | cold | cold, analysed per stage | warm

| `EntryDefects.fill` (the entry-defect rules) | 337 | 89 | 112
| `OccurrenceProducers.writeResults` | 95 | 1 | 2
| `GraphitronCodeReferences.overloads` | 33 | 0 | 1
| the probe's own `ANALYZE` | 0 | 172 | 0
| `CodeCapture`, all of it | 247 | 278 | 6
| of which `CodeCapture.Staged.replace` (stage fill 61, merge 74) | 140 | 136 | 0
| `GraphQLAstCapture` | 112 | 83 | 0
| `ClasspathSourceCapture` | 49 | 75 | 9
| `FederationCapture` | 35 | 33 | 1
| `JooqFactCapture` | 25 | 42 | 3
| H2 planning, every caller | 152 | 153 | 172
| total | 1437 | 1212 | 726
|===

Three readings follow.

* **The largest part is three statement families planned without statistics.** `EntryDefects.fill`
  spends the same on planning in every arm (55, 52 and 58 samples) and three times as much
  executing cold, so the cold plan is a different plan, not a slower planning of the same one.
  This is the hazard `docs/architecture/explanation/fact-model.adoc` names in its paragraph on the
  retired per-stage cadence: "The anchor phase's stages run inside their gatherer's transaction
  with no such cadence, so the hazard measured here is theirs to price wherever one of them reads
  what an earlier one wrote on a cold store." This item prices it.
* **The second part is the code gatherer writing into an empty store as though it held rows.**
  `CodeCapture.Staged.replace` stages every row and merges the stage into a slice that holds
  nothing. A graph's first reading already skips that (fact-model.adoc, "A graph's first reading
  skips the prune and the merge wherever they could do nothing"), but a relation keyed by a
  classpath entry or a catalog source "always stages", because it may hold another graph's rows.
* **What is left is reading the inputs:** classfiles, documents, the catalog. Warm skips it because
  each source is vouched unchanged; cold has to do it, and this item does not claim it.

**What is not here.** H2 planning is the same cold and warm (152 against 172 samples): both arms are
a fresh JVM and a fresh session, so both plan every statement once. That cost leads a test capture
(R1131's work-queue item 44, "H2 planning statements cold in each new store, 29 to 44% of capture
samples") and stays R1131's. This item claims only what a warm store skips or plans better.

### Subject 2: eleven executions, cold

R1248's subject 2, `mvn generate-sources -pl :graphitron-sakila-example -Plocal-db -o` with the
store home deleted, the eleven `graphitron:generate` `MojoEvent`s summed. Two runs an arm only, and
the file arm alone moved 13 s between its two runs, so these say which way, not how much:

[cols="3,1,1"]
|===
| Arm | run 1 (s) | run 2 (s)

| file store, executions two to eleven warm | 86.6 | 73.0
| every execution cold in memory | 94.9 | 84.7
| every execution cold in memory, analysed before every anchor stage | 96.3 | 90.2
|===

Statistics buy nothing here. One profiled run an arm (`settings=profile`, samples under
`ModelCapture.capture` summed over the eleven) says where it goes instead: 6221 samples in memory
against 3780 on file, and the whole difference is the code gatherer.

[cols="3,1,1"]
|===
| Caller | memory | file

| `CodeCapture`, all of it | 2839 | 389
| of which `CodeCapture.Staged.replace` | 1647 | 163
| of which the code anchor stages (`GraphClasses.naming`, `GraphClasses.derive`, `ClassExits.write`, `CodeCapture.deliveryOf`) | 570 | 74
| `ClasspathSourceCapture` | 319 | 69
| `JooqFactCapture` | 196 | 38
| `GraphitronAstCapture` | 2492 | 2688
| of which `EntryDefects.fill` | 916 | 922
|===

What the code gatherer writes, counted in the store one cold execution left: 8,542 classes (one
`store_class_file`, `code_class` and `code_classpath_class` row each), 35,160 `code_method` rows,
30,138 `code_method_parameter`, 13,337 `code_read_slot` and 8,907 `code_service_method` rows, about
120,000 rows in all, the same for every execution of the module because its classpath is the same.
On file the second execution finds every entry unchanged and writes none of it; in memory every
execution writes all of it again, so the first-reading insert below is subject 2's main lever and
statistics are subject 3's.

Two features of this module inflate the count against a consumer's, and are recorded so the
acceptance runs can be read: every module of the reactor is read as a sibling whether declared or
not (`AbstractRewriteMojo`'s classification, by design, so an author can name an undeclared
sibling's class and be told to declare it), which here puts `graphitron-model` (2,136 classes),
`graphitron` (711) and `graphitron-lsp` (144) into the example's capture; and R1248's protocol
deletes only the store home, so the module's own `target/classes` from an earlier compile (2,176
classes) is read too, where a `clean` CI build reads an empty directory. Neither is this item's to
change.

## Implementation

Both parts are shipped; no work remains under this item. Its acceptance evidence is the result below
and the tests named under Tests.

* **The three misplanned statement families are fixed underneath their readers: shipped at
  `d35be32`, `2999cc1`.** The cliff was `code_classpath_class` read through `classpath_id`, which an
  unanalysed store priced as nearly unique, so rules read a whole classpath's classes where they
  meant to seek a graph's handful. `GraphPartition.CLASSPATH_COLUMN` declares it at
  `GraphPartition.DECLARED_SELECTIVITY` beside `graph_name`, on a bound the model's shape gives (a
  classpath is named by at most one graph each, and one no graph names is deleted). The type-backing
  accessor rule names the visible class in the backing's join, so either join order seeks the
  classpath's key; fact-model.adoc records both. Residual: `member_fill`, a three-column key into
  `sql_table` whose distinctness the model does not bound, so nothing is declared for it.
* **A slice whose parent row this reading inserted is inserted, not staged and merged: shipped at
  `9f182f6`, `f961f3a`, prose at `76c59d1`.** The rule over every parent a slice hangs on (the graph,
  a source, an ordered classpath) is fact-model.adoc's, with `RuleText.firstReading`'s and
  `CodeCapture`'s javadoc corrected to match. The decision is carried two ways, not as one run-scoped
  decision with the graph's as one case of it. The graph's stays `RuleText.firstReading`'s run-scoped
  configuration data, decided by `ModelCapture.capture` at capture start. A source's or classpath's
  is the set of parents a writer's own insert reports as new. The catalog and the ordered classpath
  use theirs inside the transaction that inserted the rows: `JooqFactCapture.register`'s set reaches
  `prunedAndMerged`, and `GraphClasses.enter`'s reaches `derive`. The classpath reading uses its set
  for its own class files, then hands it across its commit to the code gatherer, which narrows it
  with a read in its own transaction to the entries that still hold no row of the relations it
  inserts into (`CodeCapture.unwritten`, `Level.inserting`) before `CodeCapture.Staged.replace`
  inserts them. `RuleText.insertable` is where `RuleText.ALWAYS_STAGE` turns the parents' decisions
  off; `ModelCapture.capture` reads the same switch for the graph's. The reason for two carriers is
  ownership. No other capture writes under a graph, so the graph's decision can hold for the whole
  reading and cross every gatherer's commit unchecked. A source or classpath is shared by every
  graph that reads it (fact-model.adoc), so another graph's capture can write under one between two
  transactions, and a decision about it holds only inside the transaction that made it or once it
  is confirmed again in the next. Nothing records "first" as a relation or a
  column either way. A reading of new parents beside held ones merges them all, the new parents'
  rows matching nothing, and prunes only the held ones. `addAbsent` is untouched: it serves
  `handleSlots`, which reads only entries the reading found unchanged.

## Tests

* **`FirstReadingInsertTest`** holds every relation keyed by graph, by source or by classpath to
  the same rows whether the reading inserts or stages (`RuleText.ALWAYS_STAGE`). Its three
  source-grain cases: a capture whose sources and classpath are new to the store; a second graph
  over sources the store already holds, which stages them and leaves the rows one graph left; and a
  reading opening a new entry beside a held one. This is the test that carries the second part.
* **`RulePlanGateTest`'s "a cold store reads no classpath partition the analysed store does not"**
  replans every rule reading a classpath-keyed relation on a created store's statistics and refuses
  any read of a classpath partition the analysed plan does not make, so the first part's cliff
  cannot come back unnoticed. `PartitionSelectivityTest` holds the declaration to every base table
  carrying either partition column.
* Nothing here changes generated output; the existing compilation and execution tiers, and the
  generated-sources hash in every acceptance run, are the check that it does not.

## Acceptance evidence

The acceptance result below: R1248's three subjects measured on trunk before this item and on the
implementation, store on file and in memory, with medians, spreads and CPU-seconds. It shows the
restated goal: the cold-in-memory regression of subjects 2 and 3 more than halved, and the
single-execution split showing the three statement families at the warm store's figures cold and
`Staged.replace`'s remaining cost being the insert itself. It also shows the remainder the decision
under Goal accepts, split by gatherer.

## Acceptance result (2026-12-11): both gaps more than halved

Measured as R1248 states its method, by the implementing session, in a 4-core sandbox: trunk
`a6e58f1` (before this item) beside the implementation (`cf451b1`, whose code is trunk's at
`fba5a2a`), each in its own worktree and local repository with R1248's throwaway in-memory switch.
Five interleaved quads per subject (trunk file, trunk memory, branch file, branch memory), the first
quad discarded; median and [range] of the other four. `gen` is the summed `graphitron:generate`
`MojoEvent` durations, CPU the Maven process's user plus system seconds, heap the peak
`jdk.GCHeapSummary` after GC. Every one of the 60 runs ended in `BUILD SUCCESS`, and
`target/generated-sources/graphitron` plus `generated-resources/graphitron` hashed identically on
every run of every subject, both trees and both arms. The module runs twelve `generate` executions
here, R1248's eleven plus one since.

[cols="2,1,1,1,1,1,1,1"]
|===
| Subject | tree | file `gen` (s) | memory `gen` (s) | file CPU (s) | memory CPU (s) | file heap (MB) | memory heap (MB)

| 1. one execution, cold | trunk | 30.3 [28.9-33.2] | 26.7 [22.2-27.5] | 74.5 | 67.8 | 816 | 621
| 1. one execution, cold | R1255 | 26.5 [23.1-27.5] | 19.1 [17.7-19.5] | 74.6 | 55.3 | 622 | 499
| 2. twelve executions, cold | trunk | 72.5 [69.8-74.8] | 95.5 [88.0-100.4] | 148.9 | 180.9 | 825 | 921
| 2. twelve executions, cold | R1255 | 66.9 [63.0-69.4] | 75.4 [73.1-81.0] | 142.9 | 148.4 | 699 | 759
| 3. one execution, rerun | trunk | 17.9 [17.0-18.5] | 29.3 [24.0-31.3] | 50.6 | 74.7 | 267 | 660
| 3. one execution, rerun | R1255 | 19.4 [18.4-20.8] | 24.1 [21.3-24.8] | 53.7 | 68.1 | 227 | 580
|===

**Neither gap closed; both more than halved.** Subject 2's regression in memory fell from 23.0 s to 8.5 s and subject
3's from 11.4 s to 4.7 s, both still outside the spread (subject 3's ranges miss by 0.5 s). Subject
1's saving grew from 3.6 s to 7.4 s, and the cold file store got faster too (subject 1 by 3.8 s,
subject 2 by 5.6 s), since a file store's first execution is as cold as a memory one. Subject 2 from
`mvn clean generate-sources`, one quad for information: trunk 75.4 s file against 85.3 s memory,
R1255 66.6 s against 72.5 s.

**What each part bought, and what is left.** Execution samples under `ModelCapture.capture`, one run
an arm at `settings=profile` (stack depth 512), counted where the caller is on the stack:

[cols="3,1,1,1,1,1"]
|===
| Caller | S3 trunk memory | S3 R1255 memory | S3 R1255 file (warm) | S2 R1255 memory | S2 R1255 file

| `EntryDefects.fill` | 354 | 119 | 124 | 626 | 650
| `OccurrenceProducers.writeResults` | 123 | 3 | 4 | 12 | 15
| `GraphitronCodeReferences.overloads` | 31 | 1 | 1 | 0 | 1
| `CodeCapture`, all of it | 333 | 219 | 4 | 2303 | 269
| of which `CodeCapture.Staged.replace` | 178 | 97 | 0 | 1220 | 128
| `GraphClasses` | 46 | 27 | 1 | 353 | 33
| `ClasspathSourceCapture` | 84 | 75 | 7 | 249 | 71
| `JooqFactCapture` | 52 | 41 | 5 | 163 | 33
| `GraphQLAstCapture` | 126 | 89 | 0 | 128 | 439
| `FederationCapture` | 53 | 29 | 0 | 43 | 19
| total | 1813 | 1047 | 792 | 4851 | 3223
|===

* **Part 1 is done.** The three misplanned families are at the warm store's figures cold
  (`EntryDefects.fill` 119 against 124, `writeResults` 3 against 4, `overloads` 1 against 1). The
  cliff was `code_classpath_class` read through `classpath_id` priced as nearly unique; the
  declaration took it, and one rule needed its class named off a second table (fact-model.adoc
  records both). `member_fill` is the one residual, a three-column key into `sql_table` the model
  does not bound.
* **Part 2 did what it could.** `Staged.replace` no longer stages, prunes or merges a new entry:
  of its 1220 samples across subject 2's twelve executions, 1181 are `RuleText.insert` itself, the
  rows being written. Subject 3's 97 are the same, 93 of them the insert.
* **The remainder is the code family's volume.** Subject 2's gap is the code gatherer writing
  about 120,000 rows into every one of twelve fresh stores (`CodeCapture` 2303 against 269,
  `GraphClasses` 353 against 33, `ClasspathSourceCapture` 249 against 71, `JooqFactCapture` 163
  against 33), where the file store writes them once. Subject 3's remaining 255 samples are the
  same writes and the document reading a warm store skips. No key or statement shape reaches
  either: only writing fewer rows or keeping the store does. This is the remainder the decision
  under Goal accepts.

## Other solutions we've considered

* **Statistics between stages, as the plan.** Measured as the probe above: it buys most of the
  gap, but its first cost is a ruling on gatherer consistency and its second is an analysis per
  stage. Three statement families carry about 85% of what it buys, so a fix under those three is
  tried first. The fixes reached the warm store's figures, so the cadence was not needed: it would
  have made the anchor stages commit points inside `GraphitronAstCapture`'s transaction, the cadence
  fact-model.adoc records as retired, against the ruling there that each gatherer commits its own
  family as one consistent boundary.
* **Selectivities recorded from a representative capture and declared at store creation.** No
  commits and deterministic plans, but they are population numbers: right for one schema, a
  maintained artifact, and exactly what `GraphPartition`'s declaration is written to refuse.
* **Rules that plan well with no statistics at all.** R876's "every rule view is simple" goes
  there, and R1131 item 17 handed it the widest rules. It is the larger program and another item's;
  this item's key fixes are narrower and do not conflict with it.
* **Fewer classfiles read cold** (a prefilter in `ClassfileCensus`, or reading only what the schema
  names). Not where the cost is: the census's own frames are a handful of samples. `CodeCapture`'s
  cold cost is writing rows, which the second part addresses.
* **Cutting the remainder rather than accepting it** (not taken, decided 2026-12-14). Writing fewer
  code rows per store would cut warm captures and every consumer's to fix a cost of this fixture's
  shape. If it is ever asked, fact-model.adoc's rule that "binds what a row says, not which rows a
  capture writes" applies: admission may follow any graph's code references but never the reading
  graph's alone, a row says only what its entry says, and the refusal that names an undeclared
  sibling to declare reads that entry's `code_class` rows. Keeping one store for a module's executions is the JVM-wide store R1248 refuses, with its
  reason: nothing tells a mojo which execution is the module's last.

## Relation to other items

* **R1248** (Spec) depends on this, and takes its option to accept the regression this item leaves
  (decided 2026-12-14); its body records the decision and the figures it accepts.
* **R1131** (In Progress): cold H2 planning (its item 44) is common to cold and warm captures and
  stays R1131's; this item claims none of it. Its item 17 (the widest entry-defect rules) handed
  the rules' shape to R876; this item's key fixes sit underneath those rules and are measured
  against their execution, not their planning.
* **R876**: "No view reads a view, and every rule view is simple" is the long-run answer to plans
  that depend on statistics. Nothing here pre-empts it.

## Architect consultation

`principles-architect`, consulted at take-up (2026-12-10) on a first design with two parts: a
per-stage analysis in a first reading, and the source-grain first-reading insert. Its points and
what was done with each:

1. **Find what the three statements' plans turn on before choosing a mechanism.** Most of the gain
   sits in three statement families, the probe cost 172 of the roughly 400 samples it saved, and on
   the hop table a key leading with the join columns took most of the same cliff. *Adopted:* the
   first plan section is now that diagnosis and a key fix; the per-stage analysis moved to Open
   forks.
2. **Selectivities from a recorded capture contradict `GraphPartition`'s basis.** *Adopted:*
   rejected under Other solutions; a declaration is allowed only where the model's shape bounds a
   column's distinctness, and only if the plan comparison shows a flip on such a column.
3. **Per-stage commits bring back a retired cadence and strain a ruling.** *Adopted:* the cadence
   is an open fork for Alf and Filip, naming the paragraph it would change and the
   record-of-reading constraint.
4. **"First reading" is the wrong predicate for statistics:** a new graph in a populated store has
   them. *Adopted:* the open fork states the predicate as the gatherer's own tables at capture
   start.
5. **The source-grain insert extends the first-reading shape cleanly, and owes prose and a test.**
   Decide per source at its claim, per owner's slice. *Adopted:* the second plan section, its prose
   list and the `FirstReadingInsertTest` extension.
6. **No relation or key records "first".** Statistics are engine state, not a fact, and carrying a
   decision for one run as `RuleText` does is the existing shape. *Adopted.*

**After subject 2 was priced** (same day, the same consultation resumed on the reweighted draft):

7. **The subject 2 residual is a cost of store lifetime, not of the code family:** the rows are
   one set of facts per source by design, and R1248 already weighed store lifetime and named the
   accept option. *Adopted:* the open fork now points at R1248's accept option; an admission cut is
   recorded only as a later, separate question with the two constraints it named (decided per
   entry alone; the undeclared-sibling refusal reads `code_class`).
8. **The code anchor stages write relations keyed by an ordered classpath, a third grain neither
   flag reaches; state one rule over every parent rather than adding a third flag.** *Adopted:* the
   second plan section is now that rule over graph, source and classpath, and the test extension
   covers classpath-keyed relations.

Nothing in this design dissolves an existing mechanism: the end-of-capture analysis, the skip of it
on an unchanged reading and `GraphPartition`'s declaration all stay.

**Before handover** (2026-12-11, on the implementation):

9. **Drop the catalog's mixed branch rather than test it:** a reading of new sources beside held
   ones can merge them all, a new source's rows matching nothing, so `RuleText` need only ask
   whether every parent is new. *Adopted:* the per-parent insert and the merge's parent arm are
   gone; the catalog prunes its held sources and merges all of them.
10. **The accessor rule's added equality is a reader rewrite the page does not name.** *Adopted:*
    fact-model.adoc names a key bound through one join order only among the rewrites that change a
    plan, and the cold-classpath paragraph says one rule needed it; the predicate moved into the
    backing's join, which plans the same with no forward reference. Whether the twenty rule files
    restating the graph's-classpath join want that fact stored once is left to R876 or Alf and
    Filip.
11. **Keep the plan claim scoped to the classpath column.** *Adopted* as built; generalising it
    over every declared column was not tried.
12. **Write the second-owner exception once.** *Adopted:* the code gatherer's confirmation asks
    `Level.inserting`, which alone names the class files as a second owner's slice.
13. **File the throwable-ancestry quirk and say so in the goal.** *Adopted:* R1260, and the goal
    names it. `FirstReadingInsertTest`'s new-beside-held case compares inserting against staging,
    so the quirk is not pinned as expected.

**On the 2026-12-14 revision** (the restated goal and the as-built design; the agent's definition
run by a general-purpose agent, the agent type not being offered in the revising session):

14. **Nothing to delete and nothing retired extended; the two carriers match fact-model.adoc's rule
    as amended at `76c59d1`, and "decide once" governs model facts, not a writer's insert-or-stage
    mechanism.** Shipped code is not worth changing. A small alignment for whichever change next
    touches `ModelCapture`: let `writeGraph` return its insert outcome, so all three grains decide by
    "this reading inserted the parent row". *Recorded, not done:* no change of this item's.
15. **State ownership as the reason for two carriers, not timing.** *Adopted* in Implementation.
16. **The code family's set crosses a commit and is confirmed by a read, not used by its own writer.**
    *Adopted:* Implementation says so.
17. **R1248 must record the decision, not only this item.** *Adopted:* R1248 records it, restates its
    acceptance rule against R1255's figures and marks the open fork decided.
18. **The admission constraint was stricter than fact-model.adoc's rule.** *Adopted:* Other
    solutions now quotes the page's rule (admission may follow any graph's references, never the
    reading graph's alone).
19. **No page change is owed by this item.** Accepting the remainder is a priority decision about
    R1248, not a model rule. The page's "file-backed and persists warm across builds" is R1248's to
    change when it lands.

**At handover** (2026-12-15, on trunk `f001465`, no code changed by the handing-over session):

20. **Nothing on the current tree undercuts the item, and the body needs nothing more for the Done
    reviewer.** Every symbol Implementation and Tests name resolves where the body says, and
    fact-model.adoc's first-reading and cold-classpath paragraphs still state the delivered rules.
    It asked for the history after `2999cc1` on the delivered paths and for the verification
    build's trunk hash to be named, so round 1's build on `c6748e6` is not read as covering this
    tree. *Done:* two commits touch those paths since, `0150330e` (R1228, `intent_` prose in
    fact-model.adoc) and `a48ddb17` (the page's store-fed emitter half), neither in what this item
    delivered. The full verification build (`mvn install -Plocal-db -T 1C`) passed on `f001465`,
    `FirstReadingInsertTest` (5), `RulePlanGateTest` (7) and `PartitionSelectivityTest` (2) among
    it.

## Reviewer findings

### Round 1: In Review → Done, rework (session_01FY5Uvuaqjff2w57LS6sx8Y, 2026-12-14)

1. **Question 2 fails: the goal's own completion test is not met, and the body says so.** The Goal
   ends "the item is done when R1248's subjects 2 and 3, re-measured cold in memory, show no
   regression outside the spread against the file store". The acceptance result has subject 2 at
   +8.5 s and subject 3 at +4.7 s in memory, both outside the spread, under the heading "The goal is
   not reached." A Done verdict on that goal paragraph would record an outcome the paragraph says
   did not happen, which is the revive test in `roadmap/workflow.adoc` met on the day it lands. The
   plan's fallback ("this item does not grow a third part on its own", the open fork to Alf and
   Filip) limits what the implementer may do next. It does not make the unmet goal met. R1248 still
   depends on this item, and its body records only the 2026-12-10 decision to make cold capture
   cheaper first, with nothing on the numbers this delivery produced.
   *What would satisfy it:* Alf and Filip decide the open fork "If both parts land and subject 2
   still regresses", with the numbers above, and the decision is recorded here or in R1248. Then
   either (a) they accept the residual, and the goal is restated as what the two parts deliver: both
   regressions more than halved, the three misplanned statement families at the warm store's figures
   cold, and the first-write insert over source and classpath parents, held by
   `FirstReadingInsertTest` and `RulePlanGateTest`; or (b) they ask for more work under this item.
   Both are changes to the goal or plan, so the item reopens to Spec (Ready → Spec, which needs no
   reviewer) and gets a fresh sign-off before it comes back to In Review. This finding asks for no
   new code.
   > *Response (2026-12-14):* Filip decided on option (a), accepting the residual. The goal is
   > restated as what the two parts delivered, with the decision recorded in the Goal and in R1248.
   > The item reopened to Spec for a fresh sign-off.
2. **Question 1, a design change the body does not record.** The plan says "No third flag beside the
   graph's: one decision ... carried for the reading as `RuleText.firstReading` carries the graph's
   today (run-scoped configuration data ...). The graph's existing decision becomes one case of
   it." What shipped is two mechanisms. The graph's decision is still `RuleText.firstReading`, held
   in configuration data. The source and classpath decisions are sets of inserted parents that each
   writer gets back from its own parent insert and passes as arguments (`RuleText.insertable`, the
   `inserted` overload of `RuleText.merge`, `Staged.replace`'s new parameter, `GraphClasses.derive`'s
   flag). The only thing the two share is the `ALWAYS_STAGE` switch. This can be the better design:
   the decision stays next to the insert that makes it, and `CodeCapture` re-checks it in its own
   transaction. But it is a different design from the approved one, so the plan body should state it
   and say why, instead of keeping the original sentence.
   > *Response (2026-12-14):* Implementation now states the two carriers, each by its call sites,
   > and gives the reason: a graph has one owner, but sources and classpaths are shared, so their
   > decision holds only inside the transaction that made it or once confirmed again.
3. **Precondition: the body does not yet show what shipped.** Both Implementation subsections still
   read as plans for future work ("Name the statements", "Compare executed plans", "Re-measure the
   arm"). In the same revision as finding 1, reduce each to a one-line "shipped at" note (part 1:
   `d35be32`, `2999cc1`; part 2: `9f182f6`, `f961f3a`, `76c59d1`), name its residual (`member_fill`;
   the code family's row count), and keep only the work still to do as plan.
   > *Response (2026-12-14):* Both parts are now "shipped at" notes with their residuals. The open
   > forks are closed by the decision, and Tests and Acceptance evidence name what was delivered.
   > No work remains under the item.

Checked and passing, so the next pass need not repeat it: the full verification build
(`mvn install -Plocal-db -T 1C`) on trunk at `c6748e6`. The delivered code otherwise matches the
spec. `classpath_id` is declared in `GraphPartition` on a bound the model's shape gives (at most
one classpath per graph), which passes the spec's own test for a declaration. Each parent's insert
decision comes from the outcome of that insert, and `CodeCapture` confirms it inside its own
transaction. Dropping the catalog's mixed branch (architect point 9) is recorded above. The
`RulePlanGateTest` cold-classpath case and the three new `FirstReadingInsertTest` cases are the
evidence the Tests section named. No delivered test asserts generated method bodies as strings. The
`docs/` changes are contributor-facing and contain no roadmap markers. The item declares no retired
vocabulary.
