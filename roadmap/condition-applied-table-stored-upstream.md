---
id: R1221
title: "Where an occurrence's @condition is applied is decided in two rules"
status: Backlog
bucket: cleanup
priority: 4
theme: classification-model
depends-on: []
created: 2026-11-30
last-updated: 2026-11-30
---

# Where an occurrence's @condition is applied is decided in two rules

## Goal

Which table an occurrence's `@condition` call is applied at is stored once, upstream of the condition candidates, and both rules that need it read it. Today `graphitron_occurrence_condition_candidate_rule` picks the overload by that table, and `graphitron_occurrence_filter_condition_rule` (added for the item that made a row input's `@condition` over a `@reference` path work) decides it again: the same three-arm `bound_table` union, and the same node-id fallback for an id no path reaches, which is applied to the row table itself. Two spellings agree only while a test notices drift, and `facts/scenarios/condition-node-id-on-rows-table.graphqls` is the one document that pins the fallback today.

The fact depends on the row table the call is read under, not only on `(coordinate, bound)`, so it is not at `graphitron_occurrence_condition`'s grain. A relation keyed by occurrence, bound and row table, written before the candidates, would carry it. The filter-condition rule's second arm would then become an equality, and the emitter's `NODE_ID` check that picks the `!= null` guard (`ConditionEmitter`, the unpaired-call loop) could read which arm a row came from instead of working it out again in Java. Raised by principles-architect at that item's take-up and again at its handover.
