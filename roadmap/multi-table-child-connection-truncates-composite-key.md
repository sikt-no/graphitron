---
id: R1074
title: "A multi-table child connection pages and dispatches on the first column of a composite participant key"
status: In Review
bucket: bug
priority: 3
theme: codegen-correctness
depends-on: []
created: 2026-10-20
last-updated: 2026-12-23
---

# A multi-table child connection pages and dispatches on the first column of a composite participant key

## Goal

A child field (a field read once per parent row) that returns an interface or union whose
implementations live on tables of their own, wrapped as a connection, pages on each
implementation's whole primary key. Under such a field, an implementation keyed on `(k1, k2)`
returns each of the parent's rows once, in key order then type name, and a cursor resumes where
the previous page stopped, exactly as the same field at the root of the query already does and as
the manual already says (`polymorphic-types.adoc`, `sort-results.adoc`). Today the shape passes
the build and then fails or misreads at request time: the generated child connection projects,
orders, seeks and hands on only the key's first column, while the per-type lookup that follows
reads the whole key.

The example, over the sakila fixture's composite-key implementations (`paged_a`, `paged_b`,
keyed on `(k1, k2)`) and a parent table that groups them by `k1`:

```graphql
interface PagedItem { name: String! }
type PagedA implements PagedItem @table(name: "paged_a") { k1: Int! @field(name: "K1") k2: Int! @field(name: "K2") name: String! @field(name: "NAME") }
type PagedB implements PagedItem @table(name: "paged_b") { k1: Int! @field(name: "K1") k2: Int! @field(name: "K2") name: String! @field(name: "NAME") }

type PagedGroup @table(name: "paged_group") {
    k1: Int! @field(name: "K1")
    items(first: Int, after: String, last: Int, before: String): [PagedItem!]! @asConnection(defaultFirstValue: 2)
}
```

Group 1 holds `A(1,1)`, `A(1,2)`, `B(1,1)`, `B(1,3)`, `B(1,10)`. After this item,
`pagedGroups { items { edges { node { name } } } }` pages group 1 as `A-1-1, B-1-1 | A-1-2,
B-1-3 | B-1-10`, with `(1,10)` after `(1,3)` and the `(1,1)` tie broken by type name, while groups
2 and 3, loaded in the same batch, each get their own one-row page.

## Implementation

Terms: *stage 1* is the narrow `UNION ALL` over the participant tables (one branch per
implementation, called a *participant*) that decides the page; its rows carry `__typename` and
the key columns `__pk0__ .. __pkN__`. *Stage 2* is the per-type lookup that hydrates each page row
from its table by that key. The *batched* arms serve child fields through one DataLoader call per
batch of parents, each branch joined to the batch's parent keys (`parentInput`) and tagged with
the parent's index `__idx__`.

The defect sits in one method, `MultiTablePolymorphicEmitter.buildBatchedConnectionRowsMethod`,
and the projection it calls. Its siblings already read the whole key: the batched list arm
(`buildBatchedListRowsMethod`, projecting through `batchedListBranchProjection`) and the root
connection arm (`buildRootConnectionFetcher`, whose ordering-less form types its key fields by
`firstParticipantKeyTypingColumns(participants, arity)` and orders on `keyAndTieLocals(arity)`).
Stage 2 (`buildPerTypenameSelect`) is shared by all three and builds its `KeyedValues` from the
participant's whole key, reading `cols[j]` for every key position; on the connection arm the
binding it receives holds only `__pk0__`, so a composite key reads past it.

The fix makes the connection arm read the key the way its siblings do, deleting the first-column
special case rather than adding a composite branch:

* Branch projection: the connection arm projects through `batchedListBranchProjection` (renamed
  to say it serves both batched arms if the implementer finds the name misleads), so
  `batchedBranchProjection` is deleted.
* Key fields: `declareKeyFields(ctx, firstParticipantKeyTypingColumns(participants, arity))` with
  `arity` the first participant's key arity. The store's `PARTICIPANT_KEYS_DIFFER_IN_ARITY` and
  `PARTICIPANT_KEYS_DIFFER_IN_TYPE` refuse participants whose keys differ in length or binding at
  any position, child fields included, so typing every position by the first participant is sound.
* Order and cursor columns: `orderBy` and `extraFields` from `keyAndTieLocals(arity)`, as the root
  ordering-less arm builds them.
* The ranked select projects every key field, not `key0` alone.
* The stage-1.5 binding reads every `__pk<i>__` into `pks`, inline, as the root and list arms do.
  No shared helper is extracted: this emitter's multi-table child reads are retired by the store
  load (R1274 landing 7k, R1228 L5), so a new abstraction here would be deleted with it.
* The comment above the key-field declaration ("This arm reads only the first key column
  throughout") and the method's javadoc sketch (`(typename, pk0, idx)`) are updated to the
  whole key.

A child connection over single-column keys emits the same order and cursor columns as today
(`key0, tieField`), so its cursors are unchanged. A composite-key child connection had no
working cursor to keep.

Nothing else in the tree still describes the gap: the validator method the Backlog body pointed
at, `GraphitronSchemaValidator.validateMultiTableParticipants`, is gone, and its participant-key
checks are stored defects now. No reference page changes; the manual already states the rule
this item makes true.

## Tests

The durable part of this item is the execution test, since the emitter code it touches is on its
way out. The assertions are written about results only (no generated-body strings, no SQL text),
so a store-loaded child connection passes them unchanged; R1274's 7k keeps this test green.

* Fixture (`graphitron-sakila-db/src/main/resources/init.sql`): a parent table
  `paged_group (k1 integer PRIMARY KEY, label varchar(50) NOT NULL)` with rows `1, 2, 3`, created
  before `paged_a` and `paged_b`, and a foreign key from each of their `k1` columns to it. The
  comment above the block says the parent exists to put the composite-key participants under a
  child connection. Before relying on the new FKs, check the existing readers of these tables do
  not change: `GraphQLQueryTest`'s `pagedItemsConnection_*`, `MultiTableOrderingExecutionTest`,
  `MultiTableOrderingLoweringTest`, and `facts/defects/node-key-columns.graphqls`; a second path
  between the tables can change what the catalog reads.
* Schema (`graphitron-sakila-example/src/main/resources/graphql/schema.graphqls`): `PagedGroup`
  as in the Goal, plus a root `pagedGroups: [PagedGroup!]!`.
* Execution tests, beside the `pagedItems` cases (`GraphQLQueryTest` or
  `MultiTableOrderingExecutionTest`, whichever the implementer finds holds the root composite-key
  cases more naturally), each reading all three groups in one request so the DataLoader batch
  carries several parents:
  * a forward walk of group 1 at `first: 2` returns `A-1-1, B-1-1`, then `A-1-2, B-1-3`, then
    `B-1-10` with `hasNextPage` false, while groups 2 and 3 return `A-2-1` and `B-3-1` alone;
  * a backward walk at `last: 2` returns the same rows in the same order per page, ending with
    `hasPreviousPage` false;
  * `totalCount` reads 5, 1 and 1 for the three groups.

The first run of these tests on the unfixed emitter is expected to fail at request time; the
implementer records how it failed in the In Review handover, which confirms the defect as
described above (the Goal's description of today's behaviour was read from the emitter, not run).

In the web sandbox, the `init.sql` change needs a re-seed of the local database before the
sakila-example tests run; R1062's first build failed on exactly that (see
`.claude/web-environment.md`).

## Out of scope

* Author orderings (`@defaultOrder`, `@orderBy`) on a multi-table child connection. The batched
  connection arm takes no lowered ordering today; whether such an order is honoured, refused or
  silently dropped is a separate question this item does not answer.

## Other solutions we've considered

* *A build-time refusal of composite participant keys on child connections*, as an interim. The
  manual says the shape is valid, and a defect raised on a valid schema is a regression rather
  than a known gap (`docs/architecture/explanation/defects-as-facts.adoc`). The fix is smaller
  than the refusal would be.
* *Leave the walk alone and name this case in R1274's 7k*, which deletes the arm. 7k is several
  landings away, and until it lands a consumer with this shape gets a failing field. The fix
  deletes a method rather than adding one, and its test carries forward to 7k as acceptance, so
  little of the work is thrown away.

## Implementation handover

Landed in `fix(R1074): a multi-table child connection pages on its participants' whole key`,
as planned with no departure. `buildBatchedConnectionRowsMethod` now types its key fields with
`firstParticipantKeyTypingColumns(participants, arity)`, orders and builds cursors on
`keyAndTieLocals(arity)`, projects every key field in the ranked select and binds every
`__pk<i>__` into `pks`. The first-column projection is deleted. The list arm's projection, which
now serves both batched arms, took over the name `batchedBranchProjection`, and its javadoc says
so.

* **How the unfixed emitter failed.** With the fixture, schema and tests in place and the emitter
  untouched, both walks failed on their first request. Every group's `items` returned "An error
  occurred", and the server log showed `ArrayIndexOutOfBoundsException: Index 1 out of bounds for
  length 1`: stage 2 read `pks[1]` past the one-column binding. The defect is the one the Goal
  describes. It failed outright rather than returning wrong rows. `totalCount` passed before the
  fix, since the count never reads the key.
* **Tests.** `MultiTableOrderingExecutionTest`: `childConnection_overCompositeKeys_pagesEachParentInKeyOrder_forward`
  and `_backward` each read all three groups in every request. Group 1 walks `A-1-1, B-1-1 |
  A-1-2, B-1-3 | B-1-10` forward, and the same rows backward at `last: 2`. Groups 2 and 3 each
  return their one row on the first page (forward, both report `hasNextPage` false).
  `childConnection_overCompositeKeys_countsEachParent` reads 5, 1 and 1. The assertions read
  results only.
* **Census.** `EmissionCensusTest` gained `PagedGroup` (projection units), `Query.pagedGroups`
  (root reads), `PagedGroupOrders#tableKey` and `Query.pagedGroups tableKey` (orders), and
  `PagedGroup.items` under `TABLE_PARTICIPANTS`. The last one hands this coordinate to the store
  load as acceptance.
* **Fixture.** `paged_group` with an FK from each participant's `k1`. The existing readers of
  `paged_a` and `paged_b` (`pagedItems*`, `MultiTableOrderingLoweringTest`,
  `node-key-columns.graphqls`) are unchanged in the full build.
* **Architect.** Consulted on take-up. It found nothing that works against the store load.
  Besides the projection, the only further deletion it found was the "reads only the first key
  column" comment, which this commit drops. It predicted the census additions above and confirmed
  that execution-tier tests are enough, since no new unit is emitted. None of its points needed a
  change to the design.

## Reviewer findings
