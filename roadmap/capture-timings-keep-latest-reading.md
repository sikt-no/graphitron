---
id: R1218
title: "A graph keeps only its latest capture's timings"
status: In Review
bucket: bug
priority: 1
theme: dev-loop
depends-on: []
created: 2026-11-30
last-updated: 2026-11-30
---

# A graph keeps only its latest capture's timings

## Goal

A graph's capture timings, `store_graph_write`, `store_graph_write_stage` and `store_graph_read`, hold
its latest capture's rows alone, so a store under `graphitron:dev` stops growing by one capture's
worth of timing rows every round. Today every finished capture adds its rows and nothing removes the
old ones: one fact document recaptured 31 times held 7,923 `store_graph_write` and 8,680
`store_graph_write_stage` rows, 28% of the store's 59,245 rows, growing by 251 and 280 a round
(measured 2026-11-30, `scenarios/condition-list-filter`). That is live data, so compaction does not
reclaim it.

## Plan

The timings are a record of the graph's latest reading, not a history: their readers, MCP status and
the dev loop through `WriteTimes.slowest`, name the latest capture's slowest statements and read no
earlier capture. A finished capture replaces the graph's rows whole, in one transaction, which is the
relation's sweep; `captured_at` stays as a column and leaves the keys. `slowest` stops selecting the
latest capture, there being only one.

The one reader of earlier captures is `StageWriteGateTest`, which reads every fact document's stage
writes, a stepped scenario's earlier steps included, to hold each stage to the relations
`meta_stage_write` declares. That is a question about the code rather than about the store's history,
so the test population gathers each step's stage writes as the step finishes and the gate reads that
union; production keeps one reading per graph.

Landed on Alf's go 2026-11-30, built green (resume from graphitron-model on 510a0ed159, invoker 13/0); Spec→Ready review waived, In Review→Done review owed.
