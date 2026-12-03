---
id: R1230
title: "A batched child connection restricts its source to the batch parent keys"
status: In Progress
bucket: feature
priority: 3
theme: pagination
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# A batched child connection restricts its source to the batch parent keys

## Goal

A batched child fetch whose batch is keyed on the target's own columns reads only its parents' rows from the target, even when the target is a view with `GROUP BY`. (A *batched child fetch* is a `@splitQuery` field or a child connection, which graphitron resolves with one statement per batch of parents.) Today that statement joins the target to `parentInput`, a `VALUES` table of the batch's keys, and nothing else restricts the target. Postgres cannot push a join condition into a grouping view, so it builds the view's whole result before matching it to the keys. Sikt-no/graphitron#592 measured this at about 2 to 4 s per batch, against about 0.1 s for the same source restricted with `key = ANY(:parentKeys)`. After this item the generated statement also carries that restriction, on the columns the batch is keyed on, and Postgres pushes it into the view. Nothing an author writes changes.

The shape that benefits, from the fixture this item adds: a view counting each actor's films per category, given a synthetic foreign key to `actor` in the jOOQ configuration, reached in one hop. (A synthetic foreign key is a commercial jOOQ feature; the fixture gives the view the same key through a codegen class, see Tests.)

```graphql
type Actor @table(name: "actor") {
    filmCountsByCategory(first: Int, after: String): ActorCategoryFilmCountsConnection!
        @reference(path: [{key: "actor_category_film_count_actor_id_fkey"}])
}
```

For a batch of actors, the page statement and the `totalCount` statement both join `(values (0, 1), (1, 2), ...) as parentInput(idx, actor_id)` to `actor_category_film_count c` on `c.actor_id = parentInput.actor_id`. Each statement then adds `c.actor_id = any(?)`, bound once to the batch's keys, so the view's `GROUP BY actor_id, category_id` runs over the batch's actors only.

**What this does not reach.** A view behind a `condition:` first hop, a view more than one hop from the parent, and a recursive view, where no outer restriction reaches inside the recursion, are all unchanged. Only the author's own method can place the restriction there. That is the second half of #592, filed as R1231. #592 quotes its statement as `(values (idx, key…)) join … join <view>`, with something joined between the keys and the view, so the reporter's own field is probably one of these unreached shapes. This item does not close the issue by itself; it gives the key-joined shape the fast plan and documents how to reach that shape.

## Which batches are restricted: the target lift

Glosses. A child producer's *lift* is how its batched statement restarts from the parent (`docs/architecture/reference/code-generation-triggers.adoc` § Producer). A *target lift* keys the batch on values that are the target's own columns, so the statement starts at the target. A *source lift* keys the batch on the parent's primary key and walks the path from the parent's table. The restriction is exact only for a target lift. There, the columns the `VALUES` table equates to the keys are the target's own columns. Under a source lift they are the parent table's primary key, which never needed restricting, and the target sits behind a condition or further hops.

In the classified model, the two target-lift shapes are:

- `ParentCorrelation.OnLiftedSlots`: the batch key *is* the target's column tuple (`columns()`).
- `ParentCorrelation.OnFkSlots` on a one-hop path: the hop's column pairs with no condition on it, so the target-side columns (`slots().targetSideColumns()`) equal the batch key slot by slot. This is the case for either direction of the foreign key.

`OnFkSlots` on a longer path is a source lift in the store's terms, though not in the classified model's arms. The restriction there would land on the first hop's table, not the target, and a later store-side emitter anchoring the parent's table would drop it. It is excluded so the two sides agree. `OnParentJoin` and `OnLateralArgs` are never target lifts. A multi-table polymorphic child is never one either: the store grants a target lift only to an occurrence with one return type, so a child returning an interface or union over several tables is a source lift whatever each participant's path, and none of its branches is restricted (Filip, 2026-12-03; see Other solutions). One residual divergence: the store also counts a foreign key read off a record a `@service` or write handed over as a source lift, since such a record only guarantees its primary key. The classified side may give that one-hop shape `OnFkSlots`. The restriction is still correct there, because it is redundant (below). It goes away at the store flip if the store keeps that ruling.

The rule is a projection, decided once and not per emitter, and it lives in the model: `KeyRestriction.of(ParentCorrelation, List<JoinStep>)` in `rewrite.model`, a static over the pair the way `ParentCorrelation.checkCarrierInvariant` is. It is not a method on `ParentCorrelation`, because the arm alone cannot see the path's length. It answers `Optional<KeyRestriction>`: the key columns' owner table (`parentKeyOwnerTable()`) and one `Column(target, key)` per key column, in key order, or empty for every other shape. A record rather than `JoinSlot.FkSlot`, which names one cell of a foreign-key pairing and was deliberately relieved of the one-column-both-sides shape `OnLiftedSlots` now carries; the owner rides beside the columns because the binding spells its `DataType` from it. Its javadoc states the target-lift rule and cites the reference page above. `LaunchSource.Correlated.keyRestriction()`, a default method beside `correlation()` and `joinPath()`, delegates to it, and `LaunchSource.PivotAggregate` (the `@pivot` arm, always one hop over `OnFkSlots`) delegates with its one hop.

## Implementation

**Shape of the predicate.** The statement ANDs one `col = any(?)` per key column, each bound to an array of that column's values across the batch. For a composite key this is a superset of the exact tuple set, since it admits cross combinations of the columns' values. That is correct because the restriction is redundant: the `VALUES` join still enforces exact pairing and still supplies `__idx__`, the batch position each row scatters back to. Each per-column restriction is a qualifier Postgres pushes into a view grouped on that column, and it costs one bind per column rather than one per key cell.

**Where it goes: the parent-input join's `ON`, beside the correlation equality.** `BatchedRowsFragments.fromBridgeAndParentJoin` already writes `.join(firstAlias).on(<target col> = parentInput.<key col> ...)`. The restriction is ANDed into that same `ON` whenever `keyRestriction()` is non-empty. Every statement built on that topology reads this one site: the list and single arms of `body`, `discriminatedBody`, and both halves of `windowedPageTail` (the ranked page statement and `countSource`), which `connectionTail` and `discriminatedConnectionTail` build from the same topology. On an inner join, an `ON` qualifier and a `WHERE` qualifier plan the same.

`pivotBody` writes its own `LEFT JOIN` of the attribute table to `parentInput` and gets the restriction in that `ON`. That keeps the null-extended row of a parent with no attribute rows; a restriction in the `WHERE` would drop it, which is why that arm has no WHERE fold. Postgres pushes a qualifier on the nullable side of a left join into that side's scan, so the effect is the same.

`MultiTablePolymorphicEmitter.batchedBranchCorrelationChain`, which writes its own `.join(parentInput).on(...)` per participant branch, is untouched: a polymorphic child is a source lift, so the two renderings of the parent-input join agree by rule rather than by a shared helper.

**Binding.** In `BatchedRowsFragments.declareParentInput`, which both `prelude` and `pivotBody` call, the generated code declares one array local per key column. It fills each from `keys` in the same loop and through the same value extraction as the `VALUES` cells: `k.valueN()` for `Record` keys and `parentKeyCellValue(k.fieldN())` for `Row` keys, per `parentKeyCells`'s fork on `SourceKey.Wrap`. Binding follows `ColumnComparison`'s companion bind rule: the array binds at the array `DataType` of the column the values were read from, `Tables.<OWNER>.<COL>.getDataType().getArrayDataType()` on `parentKeyOwnerTable()`, so a converter-backed key goes through its converter as its `VALUES` cell does. The comparison is minted by `ColumnComparison`, which gains a membership entry beside `equalityAgainstValue`. It emits `target.eq(DSL.any(array))` when the two columns' Java types agree. When a consumer's converter makes them diverge, it emits the same comparison with the array field coerced onto the target column's array `DataType`. The rendered SQL is the same either way.

**Every target-lift target, not only views.** The restriction is redundant by construction, so it cannot change a result. On an ordinary table it gives the planner a constant qualifier it can use for an index or a bitmap scan. Gating it on the catalog's table kind would add a fork that protects nothing.

## Tests

Behaviour is rows and round trips. `docs/architecture/how-to/testing.adoc` bans assertions on the text of the SQL generated code sends, and code-string matching on generated source. A restriction that is redundant by construction cannot show in rows, so the item's rows-level tests pin only that nothing changed. The goal's own claim, that the view is computed for the batch only, is a planner effect, and it is pinned as rows visited (last bullet).

- **Fixture.** `graphitron-sakila-db`'s `init.sql` gains the view `actor_category_film_count` (`select fa.actor_id, fc.category_id, count(*) as film_count from film_actor fa join film_category fc on fc.film_id = fa.film_id group by fa.actor_id, fc.category_id`). The module's jOOQ codegen configuration gives it a synthetic primary key on `(actor_id, category_id)` through `<syntheticObjects>`, and a foreign key `actor_category_film_count_actor_id_fkey` from `actor_id` to `actor`. A synthetic foreign key is in jOOQ's commercial distribution only, and the reactor builds on open-source jOOQ so no contributor or CI run needs a licence; so `graphitron-fixtures-codegen` gains a `PostgresDatabase` subclass that adds the key while jOOQ reads the database, declared by a database property in the same configuration. The generated `Keys` constant is the one a commercial synthetic key produces, which is the consumer's shape, since a view is only column-keyed through synthetic keys. `graphitron-sakila-example`'s schema gains `Actor.filmCountsByCategory` as in the Goal. Expect the catalog change to move fact documents or tests that enumerate the catalog's tables; those move with it. In the web sandbox an `init.sql` change triggers the jOOQ-catalog cascade described in `.claude/web-environment.md`.
- **Rows over the view** (execution tier, `graphitron-sakila-example`, beside the `splitQueryConnection_totalCount_*` cases in `GraphQLQueryTest`). A query reaching several actors (through whichever root list field the fixture schema offers) selecting `filmCountsByCategory(first: 2) { totalCount edges { node { categoryId filmCount } } }` returns each actor's own first page and count, checked against counts computed from `film_actor` and `film_category` directly, in the existing `QUERY_COUNT` round trips: root, one page statement, one count statement.
- **Composite key, exactness.** A batched child whose batch is keyed on two of the target's columns returns exactly its own rows, so the per-column superset never leaks a cross-combination row into a parent's result. The batch must hold two parents whose key columns cross (parents `(a1, b1)` and `(a2, b2)` where target rows `(a1, b2)` exist). Use an existing sakila composite-key target-lift field if one exists; otherwise the fixture view's synthetic primary key, through a lifted re-fetch, is the nearest. The implementer names it.
- **Converter-diverged key.** The `org_code_domain` fixture (one end of a foreign key converter-backed, the case `ColumnComparison` exists for) still compiles and returns the same rows through a batched target-lift child. This exercises the coerced membership spelling.
- **Pivot.** The existing batched `@pivot` execution case still returns one record of null slots for a parent with no attribute rows.
- **Arm coverage at the unit tier.** A test of `keyRestriction()` over `OnLiftedSlots`, one-hop and two-hop `OnFkSlots` (including one keyed on the hop's target-side primary key, the parent-holds-foreign-key direction), `OnParentJoin` and `OnLateralArgs`. This pins the target-lift boundary as a decision rather than an accident.
- **Rows visited, the goal's evidence.** A unit test of the generated rows method, `@ExecutionTier`, called directly for a batch of two actors. It runs the statement the method sends under `EXPLAIN (ANALYZE, FORMAT JSON)` and asserts that the scan of `film_actor` beneath the view's aggregate visited only those actors' rows, not the table. The statement is captured from the method's `ExecuteListener` context with its binds. Precedent: `graphitron-lsp`'s `SurfaceScanCountTest` and `DiagnosticsStatementCountTest` capture a statement and assert on `EXPLAIN ANALYZE` rows visited. The assertion is on the plan's row counts, never on the statement's text. That a planner effect may be pinned this way is ruled (Filip, 2026-12-03) and recorded in `testing.adoc` § Execution tier, "Rows the database visited".

## User documentation

- `docs/manual/reference/directives/splitQuery.adoc`: the opening paragraph describes the batched statement as a `VALUES`-keyed join. Add that when the batch is keyed on the target's own columns (one hop with no condition), the statement also restricts those columns to the batch's keys, so a view grouped on them is computed for the batch's parents only.
- `docs/manual/explanation/batching-model.adoc` § "When you should care": add a bullet, *A batched child over a view is slow.* A view with `GROUP BY` is restricted to the batch only when the field reaches it in one hop keyed on columns: a real or synthetic foreign key, named with `key:`. Behind a `condition:`, or past the first hop, Postgres computes the whole view per batch. Give the view a synthetic foreign key in the jOOQ configuration and reference it directly. Synthetic foreign keys are in jOOQ's commercial distribution; without one a view is reached through a condition, and the batch is restricted only by what the condition method does with the keys.

## Other solutions we've considered

- **Restrict in the hoisted `where` local**, the Backlog note's first placement. It reaches the connection arms but not the list, single or pivot arms without more edits, and in the pivot's `WHERE` it would drop the null-extended row. The parent-input join's `ON` is the one site every topology shares.
- **A row `IN` list for composite keys.** It is exact rather than a superset, but costs one bind per key cell, and an `OR` of conjunctions is a weaker pushdown candidate than one qualifier per grouping column. Exactness buys nothing because the `VALUES` join is exact already.
- **Restrict the first hop's table on longer `OnFkSlots` paths too.** It would help an index on that table but never the view at the end of the path. It would also make the classified side disagree with the store's lift, and a store-side emitter would drop it.
- **Render the target as a `LATERAL` subquery carrying the correlation.** This would reach `condition:` first hops too, since the condition's reference to the parent becomes a qualifier inside the subquery. It forces a per-parent nested loop on every batched child, including plain tables where the hash join over `VALUES` is the better plan, and still misses recursive views.
- **Only for views**, reading the table kind off the catalog. Rejected above: the restriction is redundant, so the fork protects nothing.
- **Restrict a polymorphic child's single-hop branches** (`ParticipantCorrelation.KeyTupleWhere`), the reviewed spec's first placement. Each such branch is one foreign-key hop keyed on columns, so the restriction would be correct, but the store calls the whole child a source lift (one return type is a condition of a target lift), so a store-side emitter would drop it, the reason two-hop `OnFkSlots` is excluded. No fixture or report has a polymorphic child over a grouping view. Should one appear, it starts in the store, with a lift per participant. (Filip, 2026-12-03.)

## Roadmap entries

- R1229 (skip the page query when no rows are selected) is the other half of the same report and is independent of this item.
- The author-visible half, handing the batch's keys to a `@condition` or `@reference` condition method so the author can restrict a condition-joined, multi-hop or recursive view, is R1231. Per `code-generation-triggers.adoc` § Bind, the keys there are a value graphitron fills into the call's parameters (the store states a call's fills in `graphitron_occurrence_call_parameter`), beside the jOOQ context. They are not a new injection arm in `ArgCallEmitter`. That item owes the `@condition` reference page.

