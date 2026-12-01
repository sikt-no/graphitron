---
id: R1212
title: "A multi-table child list returns each parent's rows in no defined order"
status: In Progress
bucket: bug
priority: 3
theme: codegen-correctness
depends-on: []
created: 2026-11-27
last-updated: 2026-12-01
---

# A multi-table child list returns each parent's rows in no defined order

## Goal

A child field (one with a parent row) that returns a list of a multi-table interface or union
gives each parent its rows in the order the manual promises: on the participants' primary-key
columns, position by position, then on the participant's type name. That is the order every other
multi-table read already delivers when nothing is declared; today this one shape delivers no order
at all.

In the sakila example, `Address.occupants: [AddressOccupant!]!` over
`union AddressOccupant = Customer | Staff` reads, for address 2 (customers 2 and 5, staff 2):

```
Customer 2 (Patricia), Staff 2 (Jon), Customer 5 (Elizabeth)
```

Key 2 ties across the two participants and the type name breaks it; key 5 follows. Today the same
read returns whatever order PostgreSQL produces, which in practice is every customer before every
staff member (the union's branch order) and in principle can change with the plan.

No rule changes. `docs/manual/how-to/sort-results.adoc` § Sort across polymorphism already states
this order for every multi-table field, child fields included; the fix brings the code in line with
the page, so no manual or reference page is edited.

## Background

A multi-table interface or union is one whose participants (its implementing or member types) each
sit on their own table. Graphitron reads one in two stages: stage 1 is a `UNION ALL` of one
`SELECT` per participant projecting the type name (`__typename`) and the primary-key columns
(`__pk0__ .. __pkN__`); stage 2 selects each participant type's full rows by those keys. A child
list of this kind is batched: one DataLoader call carries every parent in the batch, stage 1 joins
each branch to `parentInput` (a `VALUES` table of the batch's parent keys, each tagged with its
batch position `__idx__`), and the rows are scattered into one bucket per parent by `__idx__`.

`MultiTablePolymorphicEmitter.buildBatchedListRowsMethod` builds that stage-1 union and calls
`.fetch()` with no `ORDER BY`. Stage 2 writes each typed record into `result[outerIdx]`, the slot
its stage-1 row came from, and the scatter walks `outerIdx` ascending, appending to the bucket
`parentIdxByOuter[outerIdx]` names. So stage-1 order is the only thing that decides the order
within a bucket, and stage 1 has none.

The implicit order is chosen per call site in the emitter today, with different answers:

* root list: `buildMainFetcher`, `keyOrderReferences(pkArity, true)` (keys, then type name);
* inline single-valued child: `buildScalarPerParentFetcher`, `keyOrderReferences(pkArity, false)`;
* batched child connection: `buildBatchedConnectionRowsMethod`, first key column then type name,
  whose truncation to the first column is R1074;
* batched child list: no order (this item).

The defect went unnoticed because the execution tests over child multi-table lists
(`GraphQLQueryTest`'s `addressOccupants_*` cases) compare with `containsExactlyInAnyOrder` or group
by type, and `MultiTableOrderingExecutionTest` covers root fields only.

## Implementation

All in `graphitron/src/main/java/no/sikt/graphitron/rewrite/generators/MultiTablePolymorphicEmitter.java`:

* `buildBatchedListRowsMethod`: emit `.orderBy(<keyOrderReferences(participantPkArity, true)>)`
  between the last union branch and `.fetch()`. This is the root list's fallback order, through
  the same helper, so the two arms cannot drift apart in what they mean by "key order". The list
  arm already projects the full key arity (`batchedListBranchProjection`), so the order covers
  every key column; it does not share R1074's truncation.
* No `__idx__` sort key. The order within a parent is what the contract is about, and the scatter
  already separates parents while keeping relative order, so a leading `__idx__` is redundant and
  would suggest in the generated code that batch position is part of the order. The cost is that
  correctness rests on the scatter preserving stage-1 order within a bucket: state that in a
  one-line comment at the scatter loop, next to the code that keeps it true.
* Update the stage-1 comment ("No windowed CTE ...") and the javadoc of
  `buildBatchedListRowsMethod` and `emitBatchedListMethods` to say stage 1 is ordered on the key
  slots then `__typename`, the order the scatter carries into each bucket.
* Leave the stage-1 assembly where it is rather than folding it onto `buildStage1Block`. The
  batched list uses its own projection (`batchedListBranchProjection`, which adds `__idx__`) and
  correlation (`batchedBranchCorrelationChain`, the join to `parentInput`); folding would add
  parameters to a walk-fed builder the store-fed child flip replaces, and that flip is where the
  shared seam should be chosen.

`keyOrderReferences` here is a walk-fed stand-in for an order the store already models:
`graphitron_occurrence_order` holds one row per list occurrence and participant table it reads,
including the `PRIMARY_KEY` default a list with no `@defaultOrder` falls back to. When the batched
child fetcher is emitted from the store (the derived-read-cost Mikado node "A batched child's
fetcher is emitted from the store"), this arm reads its order from that relation the way the
multi-table root flip does, and this call goes. The scenario below pins the store half so that
flip can rely on it.

## Tests

The authoritative test calls the generated rows method directly, so the batch is fixed by the test
rather than by DataLoader dispatch (the precedent is
`ConnectionProducersExecutionTest.thePolymorphicBatchedProducerBuildsOneConnectionPerParent_andCountsTheBatchInOneStatement`,
which does the same for the connection arm over the same union).

* New fact scenario `graphitron-model/src/test/resources/facts/scenarios/multitable-child-list.graphqls`:
  `union Occupant = Customer | Staff` and `type Address @table(name: "address") { occupants: [Occupant!]! }`,
  with a reachable root, described as a batched child list over a union whose rows a test reads
  per parent. `connection-producers.graphqls` and `as-connection.graphqls` already carry the
  union, but their subject is connections, and the list here would sit in them only as a contrast.
  The scenario states an `@expectEquals` over `graphitron_occurrence_order` for
  `Address.occupants`: one `DEFAULT` row per participant table, `order_kind` `PRIMARY_KEY`, at
  `customer_pkey` and `staff_pkey`. If the store writes no such rows, that is a separate defect:
  record it as a `defects/` document and file a Backlog item rather than widen this one; the
  emitter fix does not depend on it.
* New execution test in `graphitron/src/test/java/no/sikt/graphitron/rewrite/generated/`
  (`MultiTableChildListExecutionTest`), calling
  `no.sikt.graphitron.generated.facts.multitable_child_list.fetchers.AddressFetchers.rowsOccupants`
  with keys `[row(3), row(2), row(1), row(4)]` over the shared database, and asserting per bucket
  with `containsExactly`:
  * address 3: Staff 1, Customer 3 (key order against branch order);
  * address 2: Customer 2, Staff 2, Customer 5 (the type-name tiebreak at key 2, and interleaving);
  * address 1: Customer 1, Customer 4;
  * address 4: empty.

  Keys out of ascending order pin that buckets follow the keys list, not the sort. Against today's
  emitter this fails in practice, since the customer branch comes first.
* `graphitron-sakila-example` `GraphQLQueryTest`: tighten the existing assertions rather than add
  another request-level test of the same behaviour.
  `addressOccupants_returnsCustomersAndStaffForAddress` asserts the occupants' first names
  `containsExactly("Mike", "Linda")` in place of the group-by-type check, and
  `addressOccupants_perBranchWhereScopesToAddress` asserts `containsExactly("Mary", "Barbara")` and
  `containsExactly("Mike", "Linda")` in place of `containsExactlyInAnyOrder`.

Composite keys on the child list stay unpinned by a test: no seeded composite-key union has a
parent table (`paged_a` and `paged_b` hang off nothing). The order loops over the full key arity
through the helper the root path already proves over composite keys
(`MultiTableOrderingExecutionTest.connection_overCompositeKeys_pagesInKeyOrder_forwardAndBackward`).
R1074 needs a composite-key child fixture for the connection arm; a list sibling on that fixture is
the natural place to pin this arm's composite order once it exists.

## Out of scope

* Declared orderings on a child multi-table field. `@defaultOrder` and `@orderBy` there stay
  refused at build time (`ORDERING_ACROSS_PARTICIPANTS`), as the manual says.
* The batched child connection's first-column truncation: R1074.
* The inline single-valued child's order (keys without the type name). It returns the first
  stage-1 row, so on a key tie across participants which one it returns is undefined; whether that
  shape should order on the type name too, or refuse more than one row, is its own question.
