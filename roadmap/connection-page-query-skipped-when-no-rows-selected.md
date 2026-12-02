---
id: R1229
title: "A connection whose selection asks for no rows runs no page query"
status: In Progress
bucket: feature
priority: 3
theme: pagination
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# A connection whose selection asks for no rows runs no page query

## Goal

A connection field selected only for its count (or its facets) issues no statement for its rows. Today a client asking `child(first: 0) { totalCount }` pays for two statements: the *page query* (the statement that fetches the connection's rows) runs first, every time, and only then the `totalCount` count. On a source Postgres cannot narrow early, such as a view with `GROUP BY` or recursion, both statements evaluate the source in full. Reported in sikt-no/graphitron#592 against 10.0.0-RC56: 100 parents, each selecting `child(first: 0) { totalCount }` on an `@asConnection @splitQuery` child over such a view, took 2 to 4 s. After this item that request runs the count alone.

Against the sakila example's `Film.actorsConnection` (a child connection whose type declares `edges`, `nodes`, `pageInfo` and `totalCount`):

```graphql
# Before: the root, the batched page query, the grouped count (three statements).
# After: the root and the grouped count (two).
{ filmById(film_id: ["1", "2"]) { actorsConnection(first: 1) { totalCount } } }

# Unchanged: the page query still runs, since nodes reads rows.
{ filmById(film_id: ["1", "2"]) { actorsConnection(first: 1) { totalCount nodes { actorId } } } }
```

Nothing an author writes changes, and no answer changes: `totalCount` and facets read their own sources, so they report what they report today.

## Which selections skip

The rule is about what the client selected on the connection, not about `first`. A connection field reads its page unless every field selected directly on it is the count field, the facets field, or `__typename`. Selecting `edges`, `nodes` or `pageInfo` reads the page; so does any field on an author-declared connection type that fills none of the connection positions (positions are the roles graphitron assigns a connection type's fields: `EDGES`, `NODES`, `PAGE_INFO`, `TOTAL_COUNT`, `FACETS`, stored per field in `graphitron_field_position`). Reading positions rather than names means a declared connection whose count field is not called `totalCount` skips just the same.

`first: 0` alone is deliberately not the trigger. `pageRequest` asks for `limit = pageSize + 1` rows, so `first: 0` still fetches one row per parent, and that row is what answers `pageInfo { hasNextPage }`.

The page request itself still runs before the guard, so its argument checks (a negative `first`, an unreadable cursor, `first` with `last`) surface on a count-only selection exactly as they do today.

## Implementation

**The connection class answers the question.** `ConnectionsEmitter` renders each generated connection class from `ConnectionsQuery.Connection`, whose `fieldPositions` is the store's field-to-position map (the store states the same split in `graphitron_producer_candidate_rule.sql`: the count and facets run on request, the rest of a connection reads the page its producer made). Each class gains a static `readsPage(DataFetchingEnvironment env)`: false when every field in `env.getSelectionSet().getImmediateFields()` is one of this type's page-free fields, or is `__typename`; true otherwise. The page-free names are baked in as literals, so the method knows nothing the class was not already rendered from. A class with no page-free field renders `readsPage` as `return true`, which is the honest answer and keeps every call site uniform.

Which fields are page-free is the store's decision, read rather than restated. `graphitron_producer` already gives a connection's count field a `COUNT` producer and its facets field a `FACETS` producer, and every other connection field none (it reads the page its producer made). `ConnectionsQuery.read` reads, per connection type, the fields whose producer is `COUNT` or `FACETS` into `Connection.pageFreeFields`, and `readsPage` bakes those names in. `register` keeps its own switch: choosing a member is emit vocabulary, and `register` is already ruled for retirement (`emitter-conventions.adoc` § "Return types"), so nothing new is tied to it. *(In-progress plan edit: the signed-off plan put one Java position mapping inside `ConnectionsEmitter`, shared with `register`; the pickup consultation, below, showed that mapping restated the candidate rule's arms. Behaviour is unchanged.)*

**One spelling of the guard.** `ConnectionConstruction` gains `readsPage(ClassName helper, FieldConnection connection)` returning the expression `Connections.<Type>.readsPage(env)` (through `classOf`), beside `build` and `empty`, so the six producers below spell the guard one way and the class they call it on is the class they build. Beside it, `fetchPage` owns the whole guarded statement (declare the local, fetch when the page is read, else `dsl.newResult()`), so each producer's edit is one call replacing its fetch. The empty branch is an empty `Result` flowing into `build`, never `ConnectionConstruction.empty`, whose count is hardwired to 0.

**The six producers.** Each keeps its page request, ordering and count wiring as they are, and makes the page fetch conditional, an empty result when the guard says no rows are read. The emitted form is statements, not a ternary, so the query stays breakpointable: declare the result local, then `if (<guard>) { <fetch as today> } else { <local> = dsl.newResult(); }` (or the site's equivalent empty `Result`). An empty result already flows through every downstream step: the scatter leaves each parent an empty bucket, `trim` and the page flags read an empty list, and the polymorphic stage 2 dispatch is guarded by `byType.containsKey`. The count and facets closures are untouched, since neither reads the page.

- `BatchedRowsFragments.windowedPageTail`, the one home for the plain batched binder (`connectionTail`) and the discriminated one (`discriminatedConnectionTail`): the `flat` fetch over `ranked`. The `countSource` declaration and the `scatterConnectionByIdx` call stay as they are, so each parent still gets its `BatchCounts` slot.
- `RootLauncherRenderer.connectionBody` (anchor and routine-chain roots) and `RootLauncherRenderer.discriminatedConnectionBody`: the `result` fetch.
- `RootReadEmitter.connectionPage`: the `result` fetch.
- `MultiTablePolymorphicEmitter.buildStage1ConnectionBlock` (the root polymorphic connection's stage 1) and `buildBatchedConnectionRowsMethod` (the batched one): the `stage1` fetch. With `stage1` empty, `byType` stays empty and no per-typename statement runs, so stage 2 needs no guard of its own.

**Editing emitters on the walk.** Five of the six sites render from the classification walk (launcher commands and `rewrite.generators`), which `docs/architecture/explanation/pipeline-overview.adoc` § "The strangler frame" says is replaced rather than extended, except where it has to be. This item takes that exception, and says so: the reported case runs through `BatchedRowsFragments`, none of the five is near its flip, and skipping them leaves the bug shipped. The exception is kept minimal: each walk-side edit is the one call into `ConnectionConstruction.readsPage` around the existing fetch, and the predicate itself lives in the store-rendered connection class and `ConnectionConstruction`, both of which outlast the flip. The execution tests below are written against the query, not the emitter, so they carry over to each flip unchanged.

**The batched premise.** A batched rows method reads the selection off the batch's first environment, which is the premise it already rests on for `first`, `after` and the ordering argument. Every child loader's name starts from the field's path keys plus the declaring type (`FrameEmitter.loaderName`; the runtime's `loaderName`, `handedDownLoaderName` and `entityLoaderName`, rendered by `ConnectionRuntimeClassGenerator`, start the same way, and the last one's javadoc states the consequence), and the path keys are response keys, so two aliased occurrences with different selections never share a batch, and occurrences that do share one are one merged field with one selection set. No per-batch union over key contexts is needed.

## Tests

Execution tier, in `GraphQLQueryTest` beside the existing `_isLazyOnSelection` cases, counting statements with the class's `QUERY_COUNT` listener:

- Batched child connection: `filmById(film_id: ["1", "2"]) { actorsConnection(first: 1) { totalCount } }` runs two statements (root and grouped count) and reports the same counts as today.
- Root connections: `{ filmsOrderedConnection(rating: PG) { totalCount } }` runs one statement and reports 2. `RootReadEmitter.connectionPage` and `RootLauncherRenderer.connectionBody` both render root connections today; the implementer reads the generated `QueryFetchers` to find which one this field reaches and adds a count-only case for a sakila root reaching the other (and the discriminated root body, if one is reachable).
- Polymorphic connections: `searchConnection(first: 1) { totalCount }` at the root and `Address.occupantsConnection { totalCount }` under a parent each run only the count, values unchanged.
- Control: a selection with `pageInfo { hasNextPage }` and no `edges` or `nodes` still runs the page query, and `first: 0` with `pageInfo { hasNextPage }` still answers it from the over-fetched row.
- Argument checks survive the skip: `actorsConnection(first: -1) { totalCount }` surfaces the same client error `splitQueryConnection_negativeFirst_surfacesClientErrorThroughAsyncArm` asserts for `nodes`.
- Aliases never share a batch: one request selecting `a: actorsConnection(first: 0) { totalCount }` and `b: actorsConnection(first: 1) { edges { node { actorId } } }` on the same films returns the right edges under `b` and the right counts under `a`, with one page statement (for `b`) and one grouped count (for `a`). This pins the batched premise above.

`splitQueryConnection_totalCount_isParentScoped` pins three statements for a `totalCount`-only selection; it drops to two and its `as(...)` text changes with it.

Unit tier (`docs/architecture/how-to/testing.adoc` § "Unit tier"): `readsPage` is new emitted code, so a test compiles the emitter's output with `EmittedCodeHarness.compileFilesStrictly` (as `OrderByHelperEmitterTest` does) and calls `readsPage` on a stubbed environment for each selection: count only, facets only, `__typename` beside the count, `edges`, `nodes`, `pageInfo`, an author-added field filling no position, and a fragment spread carrying only the count. It covers a connection whose count field is not named `totalCount`, and one with no page-free field (always true). The existing pipeline-tier `ConnectionsEmitterTest` keeps pinning registration, now read off the shared position mapping.

## Documentation

- `docs/manual/how-to/connections.adoc` § "`totalCount` is lazy and orthogonal": a bullet saying a selection of only `totalCount` (and `facets`) runs the count without the page query, and that `first: 0` with `pageInfo` still fetches one row per parent. The "Issued as a separate `SELECT count(*)`" bullet and the closing performance paragraph ("doubles the round trip count") are reworded to match, and § "Child connections", which describes the batch query as always running, says it runs when the selection reads rows.
- `docs/manual/reference/directives/asConnection.adoc`: the sentence describing the emitted SQL gains the same fact, so the reference page states the rule the reference check reads at the Done gate.

## Principles-architect consultation

Consulted at pickup, on the draft design. What it raised and what the plan does with it:

- *Guarding all six sites extends walk emitters.* Agreed as the right scope under the strangler frame's exception; the plan now names the exception and keeps each walk-side edit to one call (§ "Editing emitters on the walk").
- *A separate page-free set in `readsPage` would restate the position decision `register` already makes.* Adopted: one position mapping serves both.
- *A ternary around a multi-line query cannot be breakpointed.* Adopted: the guard is emitted as `if`/`else`.
- *New emitted code owes a unit-tier compile test; the batched premise owes an alias test; the discriminated root owes a count.* Adopted in § Tests.
- *`connections.adoc` describes the page query as always running in three places.* Adopted in § Documentation.
- *Open question for Alf and Filip:* nothing under `docs/architecture/` rules on eliding a producer's whole statement on the selection. The nearest are `emitter-conventions.adoc` § "Selection-aware queries" and `code-generation-triggers.adoc` § "Producer" (the count and facets run only when a client asks). Whether that page should also say that a page nothing reads is not fetched is theirs to decide; the plan does not depend on the answer.

### At implementation pickup

Consulted again when the item was taken up. What it raised and what the implementation does with it:

- *The shared position mapping restates the store's producer decision and ties `readsPage` to `register`, which is ruled for retirement.* Adopted: page-free fields are read from `graphitron_producer` (§ Implementation above).
- *The exception for the walk emitters still holds; `RootLauncherRenderer.connectionBody` now reaches the faceted roots.* The execution test for that body uses `filmsFaceted`.
- *R1230 edits the same `windowedPageTail` and polymorphic batched branch.* Noted; the edits do not conflict in design, so whichever lands second rebases.
- *Do not spell the empty branch with `ConnectionConstruction.empty`; one helper is better than six spellings.* Adopted as `fetchPage`.
- *The unit test should read a fact document.* Partly: `ConnectionsEmitterTest` pins `pageFreeFields` off `scenarios/connection-positions`; `ConnectionReadsPageTest` writes its connections out, because it needs shapes no store holds (a page-free field not named `totalCount`, which positions keyed by name cannot produce).

## Other solutions we've considered

- **Skip on `first: 0`.** Narrower than the selection rule, and wrong where `pageInfo { hasNextPage }` is selected, for the over-fetch reason above. A refinement that also skips when `first: 0` and only `edges`/`nodes` are read (the page would be empty anyway) is possible later; the reported case does not need it.
- **A flag or name set on `FieldConnection`, threaded to each producer.** Equivalent at runtime, but it copies into every call site a fact the connection class is already rendered from, and two sites could disagree about it. The class owns the positions, so it owns the predicate.
- **A runtime helper on `ConnectionHelper` taking the page-free names.** Same split of knowledge as the previous option, with the names travelling as call arguments.
- **Fold the count into the page query (`count(*) over (partition by __idx__)`).** Saves a statement when both are selected but changes the count's cursor independence and the page's plan; out of scope here, and R1230 attacks the cost of the remaining count from the other side.

R1230, which restricts the count source to the batch's parent keys, addresses the other half of the same report.
