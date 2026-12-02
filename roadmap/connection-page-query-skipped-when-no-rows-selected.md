---
id: R1229
title: "A connection whose selection asks for no rows runs no page query"
status: Backlog
bucket: feature
priority: 3
theme: pagination
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# A connection whose selection asks for no rows runs no page query

## Goal

A connection field whose selection reads no rows (no `edges`, no `nodes`, no `pageInfo`) issues no page query. A client asking `child(first: 0) { totalCount }` then pays for the count alone. Today the generated fetcher always runs the windowed page query first, so on a view with `GROUP BY` or recursion, where Postgres cannot push the parent keys in, the source is evaluated in full twice. Reported in sikt-no/graphitron#592 against 10.0.0-RC56: 100 parents, each selecting `child(first: 0) { totalCount }` on an `@asConnection @splitQuery` child, took 2 to 4 s.

## Where it happens

Glosses: the *page query* is the statement that fetches a connection's rows; the *count source* is the separate, cursor-independent derived table that `totalCount` counts, which already runs lazily, only when `totalCount` is selected.

- Batched child connections (`@splitQuery`, DataLoader-backed): `BatchedRowsFragments.windowedPageTail` always emits `flat = dsl.select().from(ranked).where(__rn__ <= page.limit()).fetch()`, then hands the flat result, the count source and the connection builder to `scatterConnectionByIdx`. Nothing reads the selection.
- Root connections (`RootLauncherRenderer`) and the polymorphic connection paths (`MultiTablePolymorphicEmitter`, root and batched over `pagesTable`) have the same unconditional fetch.

## Notes for the Spec

- The skip predicate is about the selection, not about `first`. `first: 0` alone is not enough: `PageRequest` derives `limit = pageSize + 1`, so `first: 0` still fetches one row per parent, and that row is what answers `pageInfo { hasNextPage }`. The safe rule is: skip when the connection's selection names none of `edges`, `nodes` or `pageInfo`. Whether `pageInfo` with only `hasPreviousPage` or the cursors can also skip is a refinement for the Spec to weigh, not a requirement.
- When skipped, each parent gets an empty bucket and the count slot is wired as today, so `totalCount` is unaffected.
- The batched path computes one `PageRequest` for the whole batch from one environment. The Spec should confirm that a DataLoader batch cannot mix parents whose selections differ on this point, or else decide per batch conservatively (fetch if any parent needs rows).
- Coverage: an execution-tier case asserting no page statement for a `totalCount`-only selection on a batched child and on a root connection, beside the existing `_isLazyOnSelection` count assertions in `GraphQLQueryTest`.

R1230, which restricts the count source to the batch's parent keys, addresses the other half of the same report.
