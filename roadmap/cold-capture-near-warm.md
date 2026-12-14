---
id: R1255
title: "A cold capture costs close to what a warm one does"
status: Ready
bucket: dx
priority: 4
theme: dev-loop
depends-on: []
created: 2026-12-10
last-updated: 2026-12-14
---

# A cold capture costs close to what a warm one does

## Goal

A capture into an empty fact store costs close to what a capture into the previous run's store
costs, so a build gains little by keeping its store between runs. The *fact store* is the H2
database a run captures the schema, the jOOQ catalog and the classpath into before the generator
reads it. A *cold* capture starts from an empty store; a *warm* one reopens the store an earlier run
left and skips what it can vouch is unchanged. Today the gap is large on this repository: one
`graphitron:generate` execution of `graphitron-sakila-example` rerun without `clean` takes 24.0 s
warm against 32.9 s cold, and the module's eleven executions take 90.7 s when executions two to
eleven start warm against 111.8 s when every one starts cold. Closing that gap is what lets R1248
hold `generate` and `validate` stores in memory without making either case slower; the item is
done when R1248's subjects 2 and 3, re-measured cold in memory, show no regression outside the
spread against the file store.

Nothing changes in what a capture writes: the rows of a cold capture and a warm one are the same,
as they are today, with one pre-existing exception this item found and does not change: a held
entry reopened beside a new one keeps `code_throwable_supertype` rows a single reading does not
write, on the staged path as on the insert path (R1260). What changes is how a cold store gets there. The two subjects regress for
different reasons, measured below. One execution rerun (subject 3) loses most to the anchor phase
planning its statements against tables no analysis has reached, which a warm store never does
because H2 keeps the last run's statistics across a reopen. Eleven executions (subject 2) lose
almost all of it to the code gatherer writing the whole classpath's code rows into every one of
eleven fresh stores, where on file executions two to eleven find them already written.

## Where the gap is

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

### The three misplanned statement families are fixed underneath their readers

Subject 3's lever. First find what each plan turns on, then fix the stored relation it misplans
on. Do not add a statistics mechanism to the pipeline until this has been tried.

* **Name the statements.** `EntryDefects.fill` runs all of a stage's entry-defect rules into one
  stage table, so first split its 337 samples by rule (`RuleText` names the rule; time each rule's
  fill cold in isolation, as the `store-performance` skill does). R1131's item 17 ranked
  `occurrence-producers`, `occurrence-depth-defects` and `occurrence-builds` as the widest entry-defect
  rules to *plan*; whether the same rules are the ones that *execute* badly cold is to be measured,
  not assumed. `OccurrenceProducers.writeResults` and `GraphitronCodeReferences.overloads` are
  already single statement families.
* **Compare executed plans, cold against analysed.** Capture `graphitron-sakila-example`'s main
  graph cold into an in-memory store, stop before the anchor phase (or capture with the anchor
  phase and re-run the statement), and take `EXPLAIN ANALYZE` of each named statement once with no
  statistics and once after `ANALYZE`. Compare the text with `scanCount` removed, per fact-model.adoc
  ("Compare the executed plan, and compare its text rather than a reduction of it"); a bare
  `EXPLAIN` renders the wrong plan on this schema.
* **Fix the relation the plan flips on.** The expected remedy is the one fact-model.adoc records
  for the reference-step hop table: a key on the relation the reader joins, leading with the
  columns it joins on, which took most of the same no-statistics cliff there. Where the flip is a
  column the default selectivity misprices, declare a selectivity for it only if the model's shape
  bounds its distinctness, as `GraphPartition.DECLARED_SELECTIVITY` does for `graph_name`: a
  subtype-identifying column (a `stage`, a `kind`, an `origin`) qualifies, a value read off a
  representative capture does not. The declaration's own javadoc rules that out ("Correcting it to
  a measurement is how the cliff it exists to remove comes back").
* **Re-measure the arm.** The single-execution subject cold in memory, against the per-stage probe
  arm above as the ceiling, both on the same machine and base. If the fixes reach the probe's arm
  within its spread, this part is done.
  If a residual remains spread over many statements that no key reaches, stop and take it to the
  open fork below rather than adding the cadence back.

### A slice whose parent row this reading inserted is inserted, not staged and merged

Subject 2's main lever and part of subject 3's. Today the first-reading insert reaches one grain,
the graph. fact-model.adoc justifies always staging a relation keyed by no graph by what it may
hold: it "holds what other graphs' readings wrote". That reason fails wherever the slice's parent
row is new, so the rule is stated once, over every parent a slice hangs on: **a slice whose parent
row this reading inserted holds nothing to prune or merge, so its first write inserts.** The store
has three such parents, each keying relations by a foreign key with `ON DELETE CASCADE`:

* the graph (`store_graph`), as today;
* the source (`store_source`): a classpath entry's or a catalog source's rows, `code_class`,
  `code_method`, `code_class_exit` and the rest of the code family among them;
* the ordered classpath (`code_classpath`): `code_classpath_entry` and `code_classpath_class`,
  which the code anchor stages write and which neither the graph's flag nor a source's reaches.

No third flag beside the graph's: one decision, made at each parent's insert and carried for the
reading as `RuleText.firstReading` carries the graph's today (run-scoped configuration data, not a
relation and not a new column, since statistics and first writes are facts about this run, not
about any corpus). The graph's existing decision becomes one case of it.

* **Decided where the parent row is inserted.** `ModelCapture.writeGraph` for the graph, as today.
  `ClasspathSourceCapture` and `JooqFactCapture` write the source row and this graph's claim; a
  source whose row the reading inserts (rather than finds) has no rows in any relation keyed by it.
  Sessions share sources (fact-model.adoc: one source "is one set of facts whoever reads it"), so a
  source's decision is the source's, never the graph's. The first write of a relation's slices of a
  new parent inserts, and a second owner's slice merges: `store_class_file` is split between owners
  by `read_by`, and a name row can share a key with a census row, so the census inserts a new
  source's files and the name rows merge as before. Likewise the classpath row where the code
  gatherer inserts it. (Corrected at implementation from "the first write of each owner's slice
  inserts", on the architect's take-up advice.)
* **Where it applies.** `CodeCapture.Staged.replace` (140 samples in subject 3,
  1,647 across subject 2's eleven), the code anchor stages that write `code_classpath_class` and
  `code_class_exit` (570 against 74 in subject 2), and the catalog's and the classpath reading's own
  source-keyed writes in `JooqFactCapture` and `ClasspathSourceCapture`, wherever they stage through
  `RuleText`. `EntryVersions.moving` and `EntryVersions.move` still run: a new entry gaining
  versioned rows is exactly what they record. Sized from subject 3's split of `Staged.replace`
  (stage fill 61, merge 74), the insert removes a little over half of it; the stages' share is to
  be measured. `addAbsent` is out of scope (architect, take-up): it serves `handleSlots`, which
  reads only entries the reading found unchanged, so it never writes a new parent's slice.
* **Prose owed in the same change.** fact-model.adoc's paragraph "A graph's first reading skips the
  prune and the merge wherever they could do nothing" is restated as the rule above, with its
  sentence "A relation keyed by no graph, a classpath entry's or a catalog source's, holds what
  other graphs' readings wrote and always stages" replaced by the source and classpath cases and
  the reason they hold. The `RuleText.firstReading` javadoc ("The slices keyed by no graph, a
  classpath entry's, a catalog source's, write through the overloads that take no graph and are
  never affected") and `CodeCapture`'s class javadoc ("Staged rather than marked: a reading states
  every row of the entries it opened, prunes what they no longer declare and merges the rest") are
  corrected to match. These change no rule an author sees and no ruling, so they need no sign-off.

## Open forks

**If both parts land and subject 2 still regresses (for Alf and Filip).** What is left is a cost
of store lifetime, not of the code family: eleven stores each write the same 120,000 rows, which
the model is built to share ("one classpath entry or one catalog source is one set of facts
whoever reads it", fact-model.adoc). R1248 has already weighed store lifetime: it refuses a JVM-wide
store shared by a module's executions, with its reason, and it names the remaining option, to
accept the regression for an eleven-graph fixture "whose shape few consumers share". That is the
fork the numbers go to. Cutting what the code arms admit would cut warm captures and every
consumer's to fix a cost of this fixture's shape; if it is ever asked, it is a separate question
and comes after R1248's, under two constraints: an admission must depend on the entry alone, never
on which graph read it, and the refusal that names an undeclared sibling to declare reads
`code_class` rows of that entry.

**If the key fixes leave a residual no key reaches (for Alf and Filip, not planned by default).**
The alternative is to give a cold anchor phase statistics between stages: analyse the tables
written since the last analysis before each stage, in the writer's session. H2 commits the
transaction as a side effect of `ANALYZE`, so the anchor stages would become commit points inside
`GraphitronAstCapture`'s transaction. That is the cadence fact-model.adoc records as retired with
the derivation gatherer's steps, and it strains the ruling in the same page that "Each gatherer
commits its own family as one consistent boundary" (Alf, 2026-11-27). In its favour: a failed
gatherer's earlier commits already stand, the reader guard keeps readers off an unfinished graph,
and a failed first reading makes the next reading stage. Whether stage commits inside one gatherer
still meet "each gatherer should be consistent" is a candidate ruling, and the passage to change
would be that paragraph. Two conditions if it is taken: the predicate is asked of the gatherer's
own tables at capture start, as the retired cadence did, not of whether the graph is new (a new
graph in a store holding others has useful statistics already); and no anchor stage may commit
rows keyed by no graph ahead of the record of reading that vouches for them
(`docs/architecture/explanation/modeling-discipline.adoc`, "A record of reading commits after what
it vouches for").

## Tests

* **`FirstReadingInsertTest`** today holds every relation keyed by graph to the same rows whether
  the reading inserts or stages. It is extended to every relation keyed by source or by classpath:
  a capture whose sources and classpath are new to the store, run with `RuleText.ALWAYS_STAGE` and
  without, writes the same rows into every such relation. Plus the case the decision is easy to get
  wrong in: a second graph capturing into a store that already holds the sources stages them, and
  the store's rows equal what a single graph's capture leaves. This is the test that carries
  subject 2, so it is the one the reviewer should read first.
* **A plan claim for each fixed statement.** Whatever key or declaration fixes a statement is held
  where the store already holds plan expectations: `RulePlanGateTest` (or what R1131 item 45 makes
  of it) refuses a rule probing by `graph_name` alone; a statement this item fixes gets the same
  kind of check on its cold plan, so the cliff cannot come back unnoticed. The implementer chooses
  the cheapest place to state it; it is not a new timing test.
* Nothing here changes generated output; the existing compilation and execution tiers and the
  generated-sources hash in the acceptance runs are the check that it does not.

## Acceptance evidence

R1248's pricing, all three subjects, re-run on the implementing branch with R1248's throwaway
in-memory switch: subjects 2 and 3 cold in memory show no regression outside the spread against
the file store, `target/generated-sources` hashing identically in every run. Quoted in the In
Review handover with medians, spreads and CPU-seconds, beside the same subjects on trunk. The
single-execution split above, re-taken, shows which of the two parts bought what. Subject 2 is
also run once from `mvn clean generate-sources`, for information rather than as the gate: it is the
CI case, without the module's earlier compile output on the classpath.

If the two parts land and subject 2 still regresses, the handover says so with the remainder split
by gatherer, and the open fork on the code family's volume goes to Alf and Filip with those numbers;
this item does not grow a third part on its own.

## Acceptance result (2026-12-11): both gaps more than halved, neither closed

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

**The goal is not reached.** Subject 2's regression in memory fell from 23.0 s to 8.5 s and subject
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
  either: only writing fewer rows or keeping the store does. Per the plan this goes to Alf and
  Filip as the open fork on the code family's volume, with these numbers, and this item does not
  grow a third part.

## Other solutions we've considered

* **Statistics between stages, as the plan.** Measured as the probe above: it buys most of the
  gap, but its first cost is a ruling on gatherer consistency and its second is an analysis per
  stage. Three statement families carry about 85% of what it buys, so a fix under those three is
  tried first; the cadence is the open fork.
* **Selectivities recorded from a representative capture and declared at store creation.** No
  commits and deterministic plans, but they are population numbers: right for one schema, a
  maintained artifact, and exactly what `GraphPartition`'s declaration is written to refuse.
* **Rules that plan well with no statistics at all.** R876's "every rule view is simple" goes
  there, and R1131 item 17 handed it the widest rules. It is the larger program and another item's;
  this item's key fixes are narrower and do not conflict with it.
* **Fewer classfiles read cold** (a prefilter in `ClassfileCensus`, or reading only what the schema
  names). Not where the cost is: the census's own frames are a handful of samples. `CodeCapture`'s
  cold cost is writing rows, which the second part addresses.

## Relation to other items

* **R1248** (Spec) depends on this. When this lands, R1248's pricing is run again; if subjects 2
  and 3 no longer regress, R1248 ships as written.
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
3. **Precondition: the body does not yet show what shipped.** Both Implementation subsections still
   read as plans for future work ("Name the statements", "Compare executed plans", "Re-measure the
   arm"). In the same revision as finding 1, reduce each to a one-line "shipped at" note (part 1:
   `d35be32`, `2999cc1`; part 2: `9f182f6`, `f961f3a`, `76c59d1`), name its residual (`member_fill`;
   the code family's row count), and keep only the work still to do as plan.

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
