---
id: R1278
title: "The store states whether a routine answers at most one row"
status: Backlog
bucket: architecture
priority: 5
theme: classification-model
depends-on: []
created: 2026-12-17
last-updated: 2026-12-17
---

# The store states whether a routine answers at most one row

## Goal

A `@routine` write is judged by the same payload cardinality rule as every other write. Today it can't be, because the store does not say how many rows a routine answers. The rule, ruled 2026-12-17 and recorded on R1228's node "An UPDATE's fetcher is emitted from the store", is this: a write payload's data field holds a single value where the write answers at most one row, and is a list where it can answer several. A list over a write that answers at most one row is `LIST_OVER_ONE_VALUE`; a single value over a write that can answer several is `MANY_KEYS_INTO_ONE`. Routine writes stay outside the rule until this fact exists.

When this lands, a routine's row count is a stored fact read off the catalog, and the rule judges routine writes too. A routine write whose payload's cardinality disagrees with what its routine answers is then refused at build, not at run time.

## Starting points

* **What is captured today.** `sql_routine` captures a routine's `routine_type` (`FUNCTION` or `PROCEDURE`). A table-valued function also has a `sql_table` row with `table_type` `FUNCTION`. `graphitron_routine_result` names the function a field's path ends on, but not how many rows it returns. Nothing distinguishes a function returning `SETOF film` or `TABLE (...)` from one returning a single `film` row or a scalar.
* **Where the fact comes from.** It is a corpus fact, from the jOOQ catalog or the database's own metadata (PostgreSQL's `proretset`). Check first whether jOOQ's generated code already tells the shapes apart: a table-valued function is generated as a `Table`, other functions as a `Routine`. If it does, the fact may follow from what is captured, as a derived relation rather than a new capture. Settle which at Spec, against `modeling-discipline.adoc`.
* **Readers.** The routine-write arms of the two defect rules above, plus whatever else reads routine cardinality: the routine-read rules and `ROUTINE_RETURN_NOT_OBJECT`, for instance. Check those at Spec.
