---
id: R1303
title: "Whether a capture finished is stated, not worked out from two timestamps"
status: In Review
bucket: bug
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-26
last-updated: 2026-12-31
---

# Whether a capture finished is stated, not worked out from two timestamps

## Goal

A reader of the fact store (the generator, the language server, the MCP server) can always tell a finished capture from one that stopped partway, and where that one stopped, whatever the clock did meanwhile. A *capture* is one reading of a schema and its classpath into the store. Today a capture that never finished can be read as finished, and its half-written facts answered as if they were whole.

What a developer sees after the change is what they see today when the clock behaves: the same answers, the same `status` fields, the same times. The one visible difference is in the `graphitron:dev` log, where the line naming the slowest statements comes right after the capture rather than after the whole round.

## Shipped

Shipped at `b9acba105`, as planned. What the plan left to the implementer:

- **The clock cases fail on the old code.** `StoreReaderTest`, `InterruptedCaptureTest` and `CaptureCommitsAsItGoesTest` were run before the change: both instants failed in the first two, and so did the failure recorded with the completions in its future, and the withheld report.
- **The report's own start** is `Progress.startedOutsideCapture`.
- **`WriteTimes` leaves the position out**, as the round 1 note asked, and `WriteTimesTest` holds it to that.
- **A capture's time.** All the progress writes of one capture together take 0.7 to 0.8 ms once warm. `FactExpectationTest` took 490 s inside the parallel full build, where earlier builds of this machine range from 330 to 530 s, so it says nothing either way.
- **Verification.** The full build was green on the tree before a last rebase; the incoming R876 change touches other rules of graphitron-model, and that module's capture, gate and guard tests were run again on the rebased tree.

The architecture consultation before review found prose that still told the old story, in `StoreReader`, `WriteTimes`, the failure relation's comments and `fact-model.adoc`: all corrected.

## What is wrong today

A capture is run by *gatherers*, each reading one kind of input and committing its own work, one after another. `store_graph_progress` holds one row per gatherer and one for the capture as a whole, with two wall-clock times: when it last started and when it last completed. Nothing in it says which start a completion belongs to, so every reader works it out by comparing the times. Three questions are answered that way, and each can be answered wrongly.

**Did it finish?** `last_completed` null or earlier than `last_started` is taken as unfinished. Shown with rows written into a store and read through `StoreReader`: a capture started at the same instant the previous one completed is answered as finished, and so is one started after the clock was set back an hour. Asked by `StoreReader.unfinished`, `Progress.interrupted`, `ModelCapture.recordFailure` and `SchemaLifecycle.read`, and by the generated column `time_spent_ms`.

**Where did it stop?** The gatherers whose `last_started` is not before the capture's are taken as this capture's, and the latest of them as the stopping point. Asked by the first three of the same readers. This is wrong without any clock trouble too: the diagnostics report (`ReportFacts`) keeps a progress row of its own and is written after the capture, so when a capture stops with no failure row to say why, and the round then withholds its report, the answer names `report` as the place the capture stopped. Shown the same way.

**Did this round capture?** `DevMojo.reportSlowestStatements` compares `last_completed` with a time taken when the round began. The caller already knows: `captureModel` returns only when the capture finished.

The times themselves stay. `status` reports when a capture last started and last completed, and `SchemaLifecycle` reads that a capture has ever completed. They stop being compared.

## Implementation

**A `finished` column on `store_graph_progress`.** `BOOLEAN NOT NULL`: false from the moment a start is written, true once the completion is, in the same statement as the time beside it. A row says whether its latest start was completed, and no reader compares anything. With it:

- `CHECK (NOT finished OR last_completed IS NOT NULL)`.
- `time_spent_ms` becomes the difference where the row is finished and the completion is not earlier than the start, else null: a clock set back during a reading leaves its length unknown.

**A new relation, `store_graph_capture_position`: the gatherer a graph's latest capture last started.** One row per graph whose latest capture has started a gatherer. For example, a capture stopped in the jOOQ catalog reading leaves a row naming `jooq`.

- Columns `graph_name` (the key) and `gatherer_name`, both not null; the pair references `store_graph_progress` with `ON DELETE CASCADE`, so whether that gatherer finished is one join away and is not stated twice.
- `Progress.started` for the capture deletes the row, in the transaction that already deletes the last failure and writes the start. That deletion is its sweep. `Progress.started` for a gatherer writes the row in one transaction with the gatherer's start. A completion leaves it alone.
- Gatherers run in sequence, so the last one started is the one that was running, or the one the capture stopped after.
- It is a relation rather than a column because it is a fact about a graph's capture, not about each gatherer: as a column of the progress table it would be null on every gatherer's row. Three readers ask it, which is when the store's rules say a derived fact is stored rather than worked out again.
- Declared in `meta_relation` beside `store_graph_capture_failure`, owner `capture`, with its comments, and registered `UNSHADOWED` in `RelationRegistrationGateTest`. It joins the bookkeeping `FirstReadingInsertTest` leaves out.

**The report does not move the position.** `ReportFacts` writes its row through a start of its own on `Progress`, for a writer that runs outside a capture. That start sets the row unfinished and touches neither the position nor the failure.

**The readers:**

- `StoreReader.unfinished`: a capture row that is not `finished` is the refusal; `stoppedAt` is the failure row's gatherer, else the position's. The private `open` goes, and so does the grouping of gatherer rows by time.
- `Progress.interrupted`: the capture rows not `finished` and without a failure row, each recorded at its position, or at `capture` where it has none. It can be one insert from a select.
- `ModelCapture.recordFailure`: the position, where that gatherer's row is not `finished`; otherwise `capture`, the failure having come between two gatherers.
- `SchemaLifecycle.read`: the report is withheld where its row is not `finished`. Availability keeps reading that `last_completed` is there, which compares nothing.
- `DevMojo`: `reportSlowestStatements` loses its time argument and its query of the progress table. `runGeneratorPass` and `classpathPass` call it as soon as `capturedGenerator` returns. A round whose capture threw does not reach it, which is what the comparison was for.

**No migration.** A store file is named by a hash of its DDL, so a changed schema starts a new file.

**Prose that says otherwise:** the comments on `store_graph_progress` and its columns; its `meta_relation` row, which also calls it "Reporting only" though `StoreReader` refuses reads by it; the javadoc of `Progress`, `StoreAnswer.Unfinished`, `StoreReader.unfinished` and `SchemaLifecycle`; and in `docs/architecture/explanation/fact-model.adoc` the paragraph opening "No reader assumes deletion is deferred", whose account of how the store says where a capture stopped gains the position. That is a description of what is built and not a new rule: the rule there, that the store states whether a capture is running, whether the last completed and how far one that did not came, is what this change delivers.

## Tests

The clock needs no seam: a case moves a row's `last_completed` forward after a completion, which is what a clock set back before the next start leaves behind, and sets it equal to the next start for the other.

- `StoreReaderTest`: after a completed capture, a second one started with each of the two instants is `Unfinished` and its query does not run. Its hand-written progress rows go through `Progress`, with the times set afterwards where a case needs fixed ones, so no case states a row the writer never writes.
- `InterruptedCaptureTest`: the same two instants, still recorded as interrupted at `jooq`; and a capture whose gatherers all finished, recorded at the last of them.
- `CaptureCommitsAsItGoesTest`: the second reading fails in the `graphitron` gatherer with the first reading's completions in its future; the failure names `graphitron`. Its helper reads `finished` rather than `time_spent_ms`. One case fails between two gatherers and names `capture`.
- A capture left unfinished with no failure row, followed by `ReportFacts.withhold`: the answer names the gatherer the capture stopped in, not `report`.
- `DevMojoTest`: the withheld report is asserted by `finished`. A round that does not parse logs no slowest statements after one that did.
- `StatusUnfinishedCaptureTest` passes with the second start at the instant of the completion.

Each clock case fails on today's code, which the implementer shows once before changing it.

## Done when

- No code compares `last_started` with `last_completed` except the DDL of `time_spent_ms`, and none compares either with another time. A search for the two column names shows it.
- The cases above pass.
- A capture's time is unchanged. The change adds one small write per gatherer, about ten in all, so the full build's `FactExpectationTest` time is enough to look at.

## Not in this item

`store_graph.last_captured` and the instants rows are marked with also come from the clock: `ModelCapture.capture` says two readings sharing one could not tell each other's rows apart. That is a question of which rows a sweep deletes, with other readers and another remedy. If it is worth taking up it is an item of its own.

## Other solutions we've considered

- **Clearing `last_completed` at the start.** No new column, but `status` loses the time of the last good reading, `SchemaLifecycle` can no longer tell a graph once captured from one never captured, and where the capture stopped is still worked out from times.
- **Numbering every start within a graph**, with the completion repeating the number it belongs to. One device answers whether a row finished, which gatherers ran since the capture began, and in which order, with no new relation. It keeps three queries working out where a capture stopped, and "since the capture began" still includes the report. It is the alternative to take if the new relation is unwanted.
- **A number per capture, repeated on its gatherers' rows.** The report can start twice under one capture, so a second start would read as finished.
- **A relation of captures.** A history nobody reads.

The architecture consultation (`principles-architect`) judged a first draft that numbered the starts. It asked for the stored position in place of the numbering, a plain `finished` in place of the pair of numbers, and that the report be kept out of the stopping point; all three are in the plan. The position against the numbering is Alf's and Filip's to settle if they see it otherwise.

## Reviewer findings

### Round 1: Spec → Ready, signed off (session_01WkW2JEZqRj9FUcokgxUXox, 2026-12-31)

Both questions pass. One thing for the implementer, not blocking:

- **`WriteTimes` keeps a list of its own.** `WriteTimes.UNCOUNTED` names the bookkeeping relations whose statements are not timed, `store_graph_progress` and `store_graph_capture_failure` among them. The plan registers `store_graph_capture_position` in `RelationRegistrationGateTest` and `FirstReadingInsertTest` but does not name this list. Left out of it, the position's writes are counted in `store_graph_write` under each gatherer and the relation is analysed as one the capture changed, and none of the planned cases would show it.
