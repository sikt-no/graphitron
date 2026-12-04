---
id: R1192
title: "A fan-out worker releases its connection lease when it finishes"
status: Spec
bucket: architecture
priority: 4
theme: runtime-connection
depends-on: [derived-read-cost-is-a-shape-problem]
created: 2026-11-16
last-updated: 2026-12-04
---

# A fan-out worker releases its connection lease when it finishes

## Goal

A fan-out over a request's tenants holds a tenant's connection only while something still reads on it.
A *fan-out* is a field marked `@tenantFanOut`, whose query runs once per tenant the request may see, in
parallel, each on that tenant's own connection. Today Graphitron releases every connection when the
operation ends, so a field fanned out over N tenants holds N connections from the consumer's pools
until the whole response is built, even after every tenant's query has returned. When this lands, a
tenant's connection goes back to its pool as soon as that tenant's query is done, wherever nothing below
the fanned field reads on that tenant's connection afterwards. A consumer with many tenants, sis among
them, stops holding a connection per tenant for the rest of each request.

In sakila's multitenant schema, `{ filmsEverywhere { title actors { actorId } } }` reads each tenant's
films and their actors in one statement per tenant, so each tenant's connection is released when its
statement returns. `{ filmsEverywhere { title inventories { inventoryId } } }`, whose `inventories` is a
`@splitQuery` child that runs its own statement on the tenant's connection after the fan-out has
returned, keeps today's behaviour: the connections are released when the operation ends.

The cost is one sentence of the connection contract. Today Graphitron promises the consumer's
`ConnectionSource` that it asks for a connection at most once per key in a request. After this item it
promises at most one connection per key *held at a time*: a key needed again after its connection was
released (a second fanned field over the same tenants, or a field naming one of those tenants after the
fan-out) is asked for again. Nothing in the contract's types changes, and a refused key is still never
asked twice. Filip signed the change off on 2026-12-04 (*Open questions*); the pages state it when
this item lands (*Docs*).

## What R1119 left for this item

R1119 (signed voucher handover) is In Progress, but what this item builds on has shipped: the connection
contract, `ConnectionSource.acquire(ConnectionKey)` returning a `Lease` that Graphitron releases exactly
once, in slice 8c.2 (`e3a3ecf`), and the fan-out domain on the source, `ConnectionSource.of(acquire,
tenants)`, in slice 8c.3 (`abe204f`). What R1119 still owes, connection-typed fields below an `@accept`
type (slice 8e.3), is in accepting builds only, and `@accept` is refused in a `<tenantColumn>` build, so
vouched keys and fan-out never meet. The `depends-on:` edge to R1119 is therefore dropped. The edge this
item does need is to R876's open node "A @tenantFanOut scatter is stated as a connection outcome"
(*Implementation*, the store fact).

## How it works today

The carrier (`OwnedConnections`, emitted by `ConnectionRuntimeClassGenerator`) holds one entry per
distinct connection key in an operation, minted on first use in `entryFor` and released in
`releaseAll()`, which the connection instrumentation calls when the operation ends. A fanned field calls
`fanOutRows` (root) or `fanOutBatchRows` (a fanned child of an untenanted parent), which call
`scatter`: one worker per tenant on the runtime's bounded fan-out executor, each worker taking its
tenant's connection through `dslFor(key)` and running the per-tenant statement. The dispatch thread
blocks in the join until every worker finishes or the deadline passes. Each returned row is stamped with
`ConnectionKey.forTenant(tenant)` as its `localContext`, and a field below with a fetcher of its own (a
`@splitQuery` child, a child `@service`) reads on that handed-down key after the scatter has returned
(`TenantFanOutExecutionTest.splitQueryChildBelowTheFannedField_batchesPerTenantAndRoutesEachBatchToItsSource`,
`sessionBoundServiceUnderFanOut_readsTwoDistinctHandlesInOneOperation`).

A worker that misses the deadline is not stopped: its key goes into the carrier's `timedOutTenants`
set, `entryFor` refuses the key from then on, and `releaseAll` aborts its connection through JDBC rather
than releasing it. A worker enlists its connection on the mutation field scope that dispatched it
(`SCATTER_FIELD`, `MutationFieldScopeEmitter`), and `PinnedConnection.release()` rolls back any
transaction still open on the connection.

## Implementation

### The store fact: which producer's key a child inherits

Whether a tenant's connection is read after its worker finishes is a build-time fact. The store already
states, per producer (a field with a fetcher of its own), the connection it runs on:
`graphitron_occurrence_connection` with outcome `ROUTED`, `INHERIT` or `UNSCOPED`. A fanned read has no
row there today; R876's open node gives it one, an outcome of its own beside the three (named `SCATTER`
here), owned by the occurrence-routes stage, which removes the fan-out exemption from
`graphitron_occurrence_connection_rule.sql` and `RootQuery.Reason.TENANT_FAN_OUT`. This item takes that
node, or waits for it; it states the outcome nowhere else.

On top of it, a subtype relation states, per inheriting producer, the producer whose key it inherits:
`graphitron_occurrence_connection_inherit`, keyed on `(graph_name, coordinate)` and referencing the
connection row on `(graph_name, coordinate, outcome)` with `outcome = 'INHERIT'`, as
`graphitron_occurrence_connection_part` is keyed on the `ROUTED` rows. Its grain: "this producer runs on
the key that producer minted." It is derived in the occurrence-routes stage's anchoring, a depth at a
time (a child's origin is its parent producer's when the parent is itself `INHERIT`, and the parent
otherwise), as a rule of its own rather than another branch of the connection rule, and with no common
table expression. It owes an owner in `meta_relation`, a grain sentence, and a mark and sweep, per
`fact-model.adoc`.

The question this item asks, "does any producer inherit the key this fanned field mints", is then an
`EXISTS` over that relation in the fanned emitter's own query; the store holds the finer fact and the
reader collapses it.

### The carrier: a worker's lease, released when its worker finishes

`scatter` takes whether its workers' leases are read after the scatter (the fact above, passed by the
fanned emitter through `fanOutRows` and `fanOutBatchRows`). Where they are not:

* a worker releases, in its `finally`, the entry it minted itself; an entry that existed before the
  scatter started (a field divined the tenant earlier in the operation) is left for `releaseAll`;
* a key whose connection is enlisted in a mutation field scope that has not settled is released at the
  settle, not by the worker, since releasing would roll back the field's transaction;
* the entry is removed from the carrier's map before its release, so a later need for the key mints a
  fresh entry, which is the contract change of the Goal;
* the release goes through `PinnedConnection.release()`, so the exactly-once flag, the rollback of an
  open transaction and the eviction on a failed settle are unchanged. A failed release is held and
  surfaced with `releaseAll`'s, which already rethrows the first failure after attempting them all.

Where the leases are read after the scatter, nothing changes: they are released at the operation's end.

### Stragglers: one path, and the quarantine set goes

A worker that misses the deadline aborts its own connection when it finishes, in both cases above. A
timed-out tenant delivers no rows, so nothing below the fanned field reads its key and the abort is
safe even where the other leases outlive their workers. The quarantine becomes state on the carrier
entry (the entry is marked timed out by the join and aborts itself when its worker returns, or is
aborted by `releaseAll` if the worker is still running then), and `timedOutTenants` and the abort arm of
`releaseAll` that reads it go. A worker that never returns is still aborted at the operation's end.

With the contract change, a later field that needs a timed-out tenant's key gets a fresh connection
where `entryFor` refuses the key today. That is a behaviour change, and the first-client docs say it.

### Where the emitter change goes

Today `fanOutRows` and `fanOutBatchRows` are called only from the classified-model path
(`RootLauncherRenderer.fannedBody` and `BatchedRowsFragments`, through `TenantStrategy.Fanned`, which
`LauncherCommands.tenancyOf` builds). Adding the flag to `TenantStrategy.Fanned` would extend the
command tier that R876 is retiring. The flag is read where the `SCATTER` outcome is read, in the
store-side root emitter (`RootReadEmitter`) and its batched-child counterpart, once R876's node has moved
fan-out there. If this item has to land before that move, it says so here at Ready and takes the
`TenantStrategy.Fanned` change as the minimal one, named for deletion with the command tier.

### Docs

The contract sentence changes in three places: `docs/architecture/reference/runtime-extension-points.adoc`
("a lease is taken once per key", and § "Per-tenant routing", "leases one connection per distinct
divined tenant within an operation"), `docs/manual/how-to/tenant-scoping.adoc` §2 ("one per distinct
tenant the operation actually touches"), and the `ConnectionSource` javadoc and `ConnectionRuntimeClassGenerator`'s
class javadoc ("never twice for one key in one request"). `docs/manual/reference/directives/tenantFanOut.adoc`
gains one sentence on when a fanned field's connections are released. The commit that changes the
contract is a `feat!`. Its message is the ruling's record, per `roadmap/workflow.adoc` ("Capturing
a ruling is a decision"): the ruling's words, Filip's sign-off, the passages changed above, and this
item. The pages change in their own voice, with no name or date.

## First-client docs draft

For `tenant-scoping.adoc` §2: "Connections are taken lazily, when a field first needs one, and Graphitron
holds at most one connection per key at a time. A connection is released when the operation ends, or,
for a tenant a `@tenantFanOut` field reads, as soon as that tenant's query returns when nothing below the
fanned field reads on it (a `@splitQuery` child or a child `@service` does). A key needed again after its
connection was released is asked of your source again, so `acquire` may see one key more than once in a
request, never while it holds a lease for it. A tenant you refuse is remembered for the rest of the
request and never asked again."

For `tenantFanOut.adoc`: "Each tenant's connection goes back to its pool as soon as that tenant's query
returns, unless a field below the fanned field reads on it, in which case it is held until the operation
ends."

## Tests

* Unit tier: the carrier is emitted code, so a test compiles `OwnedConnections` and drives `scatter` with
  a stub source that records each `acquire` and release in order: a worker's lease released before the
  join returns when the flag says nothing reads after; held to `releaseAll` when it does; an entry
  minted before the scatter left alone; a lease enlisted in an unsettled mutation scope released at the
  settle; a straggler aborted when it returns and never released twice; a key acquired again after its
  early release. `testing.adoc` § "Unit tier" says where it goes.
* Pipeline tier: a fact document claims the `SCATTER` connection row for `Query.filmsEverywhere` and
  `Language.films` and the inherit-origin rows for `Film.inventories` and the child `@service` below a
  fanned field, and no inherit-origin row naming a fanned producer for the projected `Film.actors`.
* Execution tier: `TenantFanOutExecutionTest`'s source counts acquires and releases per key. The
  projected query (`filmsEverywhere { actors }`) sees each tenant released before the operation ends,
  observed from a field resolved after the fan-out; the split query (`filmsEverywhere { inventories }`)
  and `Language.films` with a split child see today's single acquire and release per tenant at the end;
  two fanned fields over the same domain in one query see two acquires per tenant, never two held at
  once; the timeout test sees the straggler's connection aborted.

## Retired vocabulary

* `timedOutTenants`, the carrier's quarantine set of timed-out tenant keys.
* "never twice for one key in one request" and "once per key" as statements of the connection contract.

## Open questions

* **The contract change: ruled, taken (Filip, 2026-12-04).** "At most one lease per key per request"
  becomes "at most one lease per key held at a time". Signed off in the session that specced this item.
  Until it lands the candidate lives here, since the pages describe what the runtime does and the
  runtime still leases once per key per request. The passages it changes are listed under *Docs*;
  none states a rule it contradicts beyond those. Keeping once-per-request would mean knowing,
  when a worker finishes, whether anything later in the operation could name its key, which depends on
  the selection and is not something the store can hold. The change is safe by construction: if the
  store fact were wrong, a child would acquire again, never read on a released lease, so a wrong answer
  costs a connection and never correctness. A consumer source that counted on one ask per key (a
  per-request cache of leases, say) is what breaks, so the landing commit is a `feat!` whose
  `BREAKING-CHANGE:` footer says so; the ready-made `ConnectionSources.mounting` is unaffected.
* **Whether the outlives case is worth a second step.** Where a child reads on the key, nothing improves.
  Releasing when the fanned field's value completes (instrumentation field completion) would help it,
  but under `fanOutBatchRows` one scatter serves every parent in the batch, so it needs a count per key
  across parents. Left out of this item; a successor if sis's schemas fan out mostly over split children.

## Other solutions we've considered

* **Release at the worker's end and keep "one acquire per key per request".** The item's first filing.
  Both cannot hold where a child reads on the key after the scatter, so one of them had to give.
* **Deciding the lifetime in the emitter, from the field's selection.** The selection is per request;
  what can be known at build time is whether any producer below inherits the key, and that is a store
  fact with a second reader (R876's routing), so it belongs in the store.
* **The lease outlives its worker as the stored fact, at the fanned field's grain.** Names the runtime's
  question rather than a fact, and is coarser than the fact underneath it, which is per inheriting
  producer.

## Reviewer findings

### Round 1 (session_01FY5Uvt2HP4ee5ry9FJrMCS, 2026-12-04): revisions requested

The carrier half is well grounded: every symbol, test and passage the spec names exists as named, the contract change is signed off and recorded where `workflow.adoc` says it should be, and releasing a worker's lease through `PinnedConnection.release()` extends the shape already in the tree. Two findings fail question 1 and question 2 on the store fact, which decides when the carrier releases, and a third fails question 2 on the straggler path.

1. **The stored fact is per field, so the Goal's examples do not follow from it (question 1).** An object field's occurrence is kept per field, not per path (`graphitron_occurrence_connection_rule.sql`: "an occurrence being kept per field rather than per path"; `tenant-row-routes.graphqls` claims coordinates such as `Film.language`). `Film` in `multitenant.graphqls` declares `inventories` (`@splitQuery`), `mountedPrincipal`, `servedBy` and `servedByHolder` (`@service`), and `stock: FilmStock`, whose fields include `@splitQuery` children. Every one is an `INHERIT` producer below every `[Film]` field, so "does any producer inherit the key this fanned field mints" is true for `Query.filmsEverywhere` and `Language.films` whatever the request selects. Under the plan, `{ filmsEverywhere { title actors { actorId } } }` holds every tenant's connection to the operation's end, the execution test the spec names for it fails, and no fanned field in the tree improves. The Goal promises a per-request outcome ("wherever nothing below the fanned field reads on that tenant's connection"); the mechanism delivers a per-schema one. Satisfied when the Goal says which fanned fields improve under a build-time fact (those whose type reaches no producer of its own, if that is the rule), the examples and tests use a field that does (sakila has none today), and the spec says whether sis's fanned types fall in that class, since sis is the named beneficiary. If the author wants the per-request outcome instead, the plan has to say how the fanned fetcher reads the selection against the stored producers, and why that is not the "deciding the lifetime from the selection" this spec rejects under *Other solutions we've considered*.

2. **`graphitron_occurrence_connection_inherit` cannot be keyed on the inheriting producer alone (question 2).** Its grain, "this producer runs on the key that producer minted", names one origin per row, but `Film.inventories` is one occurrence reached under `Query.films` (`ROUTED`), `Query.filmsEverywhere` and `Language.films` (fanned) and other producers of `Film`, each minting a different key. The reach is also cyclic (`Film.inventories` to `Inventory.film` to `Film`), and an object field's occurrence has no `parent_coordinate`, so "a depth at a time" has no depth to step on: the parent producer is found through the types the fields return. Satisfied when the plan states the relation's real grain and key (inheriting producer and origin producer together, or whichever the author settles on), how its derivation reaches a fixed point over a cyclic type reach without a common table expression or says why one is needed, and its grain sentence restated against that key. If no finer fact can be keyed, the rejection of the fanned-field-grain fact under *Other solutions we've considered* needs revisiting rather than standing as written.

3. **A straggler that has not minted its entry has nowhere to carry the timed-out mark (question 2).** The scatter runs on a bounded pool, so when the join's deadline passes a worker can still be queued or inside `computeIfAbsent`, and there is no entry for the join to mark. Today `timedOutTenants` covers that worker: `entryFor` refuses its key before minting and again after the pin. With the set gone and the contract letting a later field mint the key afresh, the late worker either mints a connection nothing marks, or, if a later field has minted the key in the meantime, `computeIfAbsent` hands it that field's entry and a pool thread runs on a connection the dispatch thread holds, which `scatter`'s single-owner rule forbids. The `RejectedExecutionException` arm of `scatter` also quarantines through `timedOutTenants`, and the plan does not say what replaces it there. Satisfied when the plan says where the mark lives for a worker with no entry yet (per-worker state checked before and after minting, say), that a timed-out worker never adopts an entry minted after its deadline, and what the rejected-submit arm does in place of the set.

Verdict: stays in Spec.
