---
id: R1230
title: "A batched child connection restricts its source to the batch parent keys"
status: Backlog
bucket: feature
priority: 3
theme: pagination
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# A batched child connection restricts its source to the batch parent keys

## Goal

A batched child connection's page query and count read only the rows of the batch's parents, even when the target is a view Postgres cannot push a join into. Today both statements join the target to `parentInput`, a `VALUES` table of the batch's parent keys, each tagged with its position `__idx__`. When the target is a view with `GROUP BY` or recursion, the planner builds the view's whole visible set before joining it to the keys. Reported in sikt-no/graphitron#592: about 2 to 4 s per batch against about 0.1 s for the same source restricted with `key = ANY(:parentKeys)`.

## Two halves

**Generator-side restriction (the first deliverable).** Where the hop from parent to target is keyed on columns (a foreign key, or an `@reference` resolved to key columns), the generator already knows which target columns carry the parent key. It can add a redundant predicate on those columns, `target.fk = ANY(?)` bound to the batch's keys for a single-column key and a row `IN` for a composite one, to the hoisted `where` that both the page query and the count source share. Postgres pushes a qualifier on a grouping column into a `GROUP BY` view, so this fixes that case with no change to what an author writes. The `VALUES` join stays: it still supplies `__idx__`.

**Author-visible keys (the second, open question).** The generator-side predicate cannot help when the join is condition-only (no columns to restrict) or when the view is recursive, since no outer qualifier reaches inside a recursive CTE. Only an author's method can place the restriction there, which needs the batch's parent keys handed to the `@condition` (or `@reference` condition) method, for example as a `Field<K[]>` or `Collection<K>` parameter, as the reporter asks. That is an authoring-surface change with its own design questions (parameter shape, composite keys, what the method may assume about the keys' order and the `__idx__` pairing) and may deserve its own item once the first half lands. R11 (`DSLContext` on `@condition` methods) walks the same parameter-injection path in `ArgCallEmitter` and is the natural neighbour.

## Notes for the Spec

- Where the predicate goes: the batched rows method's hoisted `where` local in `BatchedRowsFragments` (read by `windowedPageTail` for both the ranked page and the count source), and the polymorphic batched path in `MultiTablePolymorphicEmitter`, which joins each participant branch to `parentInput` the same way.
- Binding: one array bind per batch rather than one parameter per key, so statement text is stable across batch sizes.
- Coverage: an execution-tier case over a `GROUP BY` view fixture that asserts the restriction appears in the rendered SQL on both statements, plus the existing batched connection cases staying green.

R1229, which skips the page query when no rows are selected, addresses the other half of the same report.
