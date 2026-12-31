---
id: R1305
title: "A capture runs no statements for what the schema does not use"
status: Backlog
bucket: architecture
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-26
last-updated: 2026-12-26
---

# A capture runs no statements for what the schema does not use

## Goal

What a capture costs follows what the schema uses. A capture is one reading of a consumer's schema,
catalog and classpath into the fact store. Today it sends the same statements whatever the schema
holds, so a schema of a few types pays for every directive graphitron knows. When this lands, a part
of the capture whose input is absent costs one check instead of its statements, on a first capture
and on a recapture alike, and every build and `graphitron:dev` round gets the difference.

## Kept, 2026-12-31

Not discarded, against the finding's own recommendation: there may still be something of value here, so the item lies as it is until the walk is dissolved and what is left of it is cleared away (Alf, 2026-12-31). It is not to be taken, re-measured or discarded before then.

## Finding: the saving does not pay for the mechanism

Spiked and measured on 2026-12-26, on a 4-core sandbox. The code is on the branch
`spike/capture-skips-absent-input`, commit `542e8d589`, one commit on trunk's `d61cfc711` and not for
trunk: `RuleInputs` is the scanner, `RuleText` asks it, `WriteTimes` holds the memo, and
`-Dgraphitron.skip` takes `off`, `on`, `check` (run what would be skipped and refuse a row) or `all`
(skip the housekeeping too). The recommendation is to discard this item; that is Alf's and Filip's to
decide.

**The cost is planning, not the number of statements.** In a first capture of `ScaledSchemaFixture` at
4 units in a warm JVM, about 1,900 ms, preparing rules that then yield no row takes about 1,300 ms.
The two thousand housekeeping statements, emptying, pruning and merging stage tables, take about
60 ms together, and skipping those as well gained nothing measurable.

**What the spike did.** A rule file's text says which relations it needs rows in: an arm needs every
relation it joins inwardly or tests with a conjoined `EXISTS` or `IN`, and a rule needs one arm. A
scanner read that from each of the 503 rule files, a memo fed by the capture's own writes said which
relations hold rows of the graph, and a rule that could yield nothing was not run. Prunes and merges
still ran, so deletion on a recapture needed no care of its own. No family declared anything.

**It is correct.** With every rule that would be skipped run anyway and refused if it yielded a row,
all 815 tests over the fact documents passed. With the skip on, `graphitron-model`'s 1,498 tests
passed and sakila generated the same files.

**It saves little where anyone waits:**

| | off | on |
|---|---|---|
| `ScaledSchemaFixture`, 4 units, no jOOQ catalog, warm JVM, fresh store | 1,890 ms | 1,107 ms |
| the `occurrence` document with a catalog, warm JVM, fresh store | 2.8 to 3.4 s | 2.5 to 2.6 s |
| two documents, cold JVM, the store a build opens, three runs each | 8.1 to 9.9 s | 7.6 to 8.6 s, 5 to 6% less |
| the same, dev rounds after the first two | 0.3 to 0.7 s | 0.3 to 0.7 s |
| sakila's generation, two runs each | 103 s, 103 s | 99 s, 98 s |
| `FactExpectationTest` with `FirstReadingInsertTest` | 467 s | 471 s |
| `graphitron`'s test compile with `generate-test-schemas`, two runs each | 155 s, 156 s | 158 s, 163 s |
| `graphitron-model`'s suite, one run each | 421 s | 397 s |

The first row is the only large saving, and its fixture reads no catalog, so most rules have no input.

**Why so little.** Planning the rules that yield nothing is 1.4 to 1.9 s of a cold capture, and the skip
recovers about 0.5 s of that, since over half of those rules do have rows in every relation they need
and still match none. More than half of the capture is spent outside statements. A long-lived store
keeps its statements, so its later rounds plan nothing anyway.

**What it would cost.** A scanner whose misreading silently drops facts, and for a defect rule that
means accepting an invalid schema. The architect, consulted, called the design sound but asked for a
permanent run-everything mode, a cross-check of the scanner against jOOQ's parser, a memo of its own
class, and a change to the plan gate in `RulePlanGateTest`, which plans only the statements a capture
ran and would lose the skipped ones silently.

**What is worth looking at instead** is what a build pays before the schema matters. Measured on
2026-12-27, `graphitron:generate` over a 188-line schema takes 18 s in a JVM of its own: Maven 3.1 s,
creating the store 2.2 s, reading the classpath 6.3 s, the catalog and the Federation library 1.2 s,
deriving graphitron's facts 4.0 s and generating 1.5 s. It does so on every build, changed or not,
because the goal's store is in memory and dies with it.

*Corrected 2026-12-27:* the cold figures first given here, 0 to 3%, were taken through the test
harness's store, which also checks every rule's columns, a check no consumer runs.
