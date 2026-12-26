---
id: R1303
title: "Whether a capture finished is stated, not worked out from two timestamps"
status: Backlog
bucket: bug
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-26
last-updated: 2026-12-26
---

# Whether a capture finished is stated, not worked out from two timestamps

## Goal

A reader of the fact store (the generator, the language server, the MCP server) can always tell a finished capture from one that stopped partway, whatever the clock did meanwhile. A *capture* is one reading of a schema and its classpath into the store. Today a capture that never finished can be read as finished, and its half-written facts answered as if they were whole.

The store records when each capture last started and last completed, in `store_graph_progress`, and nothing records which start a completion belongs to. Readers infer it: a capture is unfinished where `last_completed` is null or earlier than `last_started`. Both are wall-clock readings, so the inference fails in two ways:

- the clock is set back between one capture's completion and the next one's start, and the next one looks finished from the moment it starts;
- the two fall on the same instant at the precision the column keeps, with the same result.

## Where it is inferred

`Progress.interrupted`, `StoreReader.unfinished`, `ModelCapture.recordFailure` and `SchemaLifecycle.read` each compare the two columns, as does the generated column `store_graph_progress.time_spent_ms`. `StoreReader` and `ModelCapture` also use `last_started` to decide which gatherers ran in the current capture.

## What is known

Found by reading the code during a trial of another store engine that kept milliseconds, where `StatusUnfinishedCaptureTest` failed in one run and passed in another. Equal timestamps are the likely cause and were not proven to be. It has not been seen on H2, whose column keeps microseconds.

## To settle in the spec

What states it: for example, a number per capture that the completion repeats, or the completion cleared at the start. The second loses the time of the last good reading, so whether anything reads that comes first.
