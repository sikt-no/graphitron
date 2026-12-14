---
id: R1267
title: "The faceted connections graphitron admits and refuses are a stored fact"
status: Backlog
bucket: architecture
priority: 5
theme: pagination
depends-on: []
created: 2026-12-14
last-updated: 2026-12-14
---

# The faceted connections graphitron admits and refuses are a stored fact

## Goal

The store states once, per faceted connection producer (an occurrence whose connection fills a `facets` field), which of two sets it falls in: *admitted*, a connection graphitron generates facets for, or *routine-read*, one a `@routine` reads, at the root or as a step of its path, which is refused. The facet defect rules read that relation rather than each spelling the sets out. Nothing changes for a schema author: the same connections are generated and the same codes raised. What changes is that the set has one statement, so widening what graphitron admits is one edit. Lifting `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` is that kind of widening, and R1228's faceted-root node names it.

## Current state

The two rules R1246 placed under `occurrence-depth-defects/` spell the sets out in their arms: `graphitron_occurrence_facet_carrier_entry_defect_rule.sql` (`FACETED_CONNECTION_UNSUPPORTED`, `FACETED_ROUTINE_CONNECTION_UNSUPPORTED`) and `graphitron_occurrence_facet_reference_entry_defect_rule.sql` (`FACET_REFERENCE_WITHOUT_PRIMARY_KEY`, `FACET_REFERENCE_UNDER_CONDITION_OVERRIDE`). The admitted predicate appears three times across them: a `SELECT` producer, at the root of `Query` or a child, no `graphitron_join_path_step_routine` row, no participant recognized by `TABLE`, and a `graphitron_tabletype` element. The rules stay two because every rule is at most one `UNION` deep, and they repeat the predicate rather than share it because a rule uses no common table expression. `docs/architecture/explanation/fact-model.adoc` gives both rulings, and the same page names the remedy: "A set several arms of one rule read, or several rules re-spell, is a fact more than one reader builds on, stored by the stage that owns it."

## Open questions for the spec

- Which stage owns the relation. It reads `graphitron_join_path_step_routine`, which occurrence-depths writes, and the defect rules that read it run in occurrence-depth-defects, so it sits between them. R876's "A connection's facets are a producer of their own" may be its natural home, so that node should be settled first.
- Its grain and shape: one row per faceted connection producer with its set as a column, or one relation per set. The primary key arm also needs the element's table.
- Whether `FacetsQuery`, which reads every faceted producer today, should read it too.
