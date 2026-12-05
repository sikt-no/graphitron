---
id: R1192
title: "A fan-out worker releases its connection lease when it finishes"
status: In Progress
bucket: architecture
priority: 4
theme: runtime-connection
depends-on: [derived-read-cost-is-a-shape-problem]
created: 2026-11-16
last-updated: 2026-12-05
---

# A fan-out worker releases its connection lease when it finishes

## Goal

A fan-out over a request's tenants holds a tenant's connection only while something still reads on it.
A *fan-out* is a field marked `@tenantFanOut`, whose query runs once per tenant the request may see, in
parallel, each on that tenant's own connection. Today Graphitron releases every connection when the
operation ends, so a field fanned out over N tenants holds N connections from the consumer's pools
until the whole response is built, even after every tenant's query has returned. When this lands, a
tenant's connection goes back to its pool as soon as that tenant's query is done, unless the request
selects a field below the fanned field that reads on that tenant's connection afterwards. What decides
it is the request, not the schema: a fanned type that declares such fields (sakila's `Film` declares
four, and more through its `stock` nesting) still releases early in every request that leaves them
out. A consumer with many tenants, sis among them, stops holding a connection per tenant for the rest
of each such request. A fan-out reached below a mutation field is the exception: there each tenant's
connection carries the field's transaction, and it is held to the operation's end as today.

In sakila's multitenant schema, `{ filmsEverywhere { title actors { actorId } } }` reads each tenant's
films and their actors in one statement per tenant and selects nothing that reads afterwards, so each
tenant's connection is released when its statement returns. `{ filmsEverywhere { title inventories {
inventoryId } } }` selects `inventories`, a `@splitQuery` child that runs its own statement on the
tenant's connection after the fan-out has returned, and keeps today's behaviour: the connections are
released when the operation ends.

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

### The store fact: which producers read on a key handed down, and which mint their own

Whether a tenant's connection is read after its worker finishes depends on what the request selects, so
it is settled at runtime, against what the build states about each producer (a field with a fetcher of
its own). The store already states the connection each producer runs on, at that grain:
`graphitron_occurrence_connection` with outcome `ROUTED`, `INHERIT` or `UNSCOPED`. A fanned read has no
row there today; R876's open node gives it one, an outcome of its own beside the three (named `SCATTER`
here), owned by the occurrence-routes stage, which removes the fan-out exemption from
`graphitron_occurrence_connection_rule.sql` and `RootQuery.Reason.TENANT_FAN_OUT`. This item takes that
node, or waits for it; it states the outcome nowhere else.

That relation is all this item reads, and it adds none. Two sets of coordinates per graph fall out of
it: the readers, every producer whose outcome is `INHERIT`, which runs on the key its parent row hands
down; and the minters, every producer whose outcome is `ROUTED`, `UNSCOPED` or `SCATTER`, whose rows carry
a key of their own. A producer declared on an interface is stated per implementing object type, through
`graphitron_type_member`, since the selection names object types. A store read beside
`ConnectionKeyShape.read` and `SessionIdentityRows` in `no.sikt.graphitron.emit` reads the two sets, and
`ConnectionRuntimeClassGenerator` emits them as two constant sets on the carrier, once per graph, in a
multi-tenant build only, since only there does the carrier scatter.

No reach is stored. An occurrence is kept per field, not per path, and the type graph has cycles
(`Film.inventories` to `Inventory.film` to `Film`), so any relation keyed on types or on occurrences
answers "could this field read on the fanned key" coarser than the request's own selection does: the
selection is a tree of paths, and walking it sees where a minter cuts a path off.

### The selection check

Before the scatter, `fanOutRows` and `fanOutBatchRows` walk the fanned field's selection
(`env.getSelectionSet()`, from its immediate fields down through each `SelectedField`'s own selection
set; graphql-java has already applied `@skip` and `@include`). A selected field whose object type and
name form a reader coordinate means some tenant's lease is read after the scatter, and the walk stops
there. A selected field that is a minter is not descended into: what is below it runs on its key, not
the fanned one. Anything else, an inline projection or a nesting type, is descended into. Where a
`SelectedField` names several object types, a reader under any of them counts, and the walk descends
unless it is a minter under every one. The walk is emitted on the carrier with the two sets, so the
fanned fetchers and the emitters that write them do not change.

Under `fanOutBatchRows` the environment is the batch's: the loader is named by response path and
declaring type, so every parent in one batch shares one sub-selection.

The walk errs in one direction only. It reads what is selected, not what will run, so a selected
reader holds every tenant's lease even for a tenant whose rows never reach it (no films, or a null
parent on the way down); that holds a connection longer than needed and never lets a field read on a
released one. A field outside the fanned
field's subtree that names one of its tenants is not a reader of the fanned lease: it asks the source
again, which is the contract change of the Goal.

### The carrier: a worker's lease, released when its worker finishes

`scatter` takes whether its workers' leases are read after the scatter, which `fanOutRows` and
`fanOutBatchRows` answer by the selection check above. A scatter dispatched under a mutation field
(`dispatching`, the field scope `scatter` already captures for `SCATTER_FIELD`, is not null) releases
nothing early whatever the check answers: its workers enlist their connections in the field's
transaction, which the field's settle ends, and under `ROLLBACK_ONLY` that transaction is the
operation's, which later fields read (`runtime-extension-points.adoc` § "Transactions on the
owned-connection path"). Holding there also keeps every key-indexed ledger of the field scope
(`field.opened`, `brokenKeys`) correct as it stands, since no entry enlisted in a field leaves the
map before `releaseAll`. Where the leases are not read after the scatter and no mutation field
dispatched it:

* a worker releases, in its `finally`, the entry it minted itself; an entry that existed before the
  scatter started (a field divined the tenant earlier in the operation) is left for `releaseAll`;
* the entry is removed from the carrier's map before its release, so a later need for the key mints a
  fresh entry, which is the contract change of the Goal;
* the release goes through `PinnedConnection.release()`, so the exactly-once flag, the rollback of an
  open transaction and the eviction on a failed settle are unchanged. A failed release is held and
  surfaced with `releaseAll`'s, which already rethrows the first failure after attempting them all.

Where the leases are read after the scatter, or a mutation field dispatched it, nothing changes: they
are released at the operation's end.

### Stragglers: one path, and the quarantine set goes

A worker that misses the deadline aborts its own connection when it finishes, whether or not the other
leases outlive their workers: a timed-out tenant delivers no rows, so nothing below the fanned field
reads its key. Today `timedOutTenants`, a set of tenant keys, carries the quarantine, and `entryFor`
refuses a key in it before minting and after the pin. A set of keys cannot carry it once a key may be
minted again, so the mark moves onto what timed out: the connection, once a worker has one, and the
worker itself before that.

`scatter` gives each worker a slot, a small state the join and the worker settle by compare-and-set:
running, bound to the entry the worker runs on, timed out, or done.

* A worker resolves its entry through the carrier's one `computeIfAbsent`. Where it mints, the mapping
  function binds the slot after the pin; if the join has already timed the slot out, the function aborts
  what it pinned and returns null, so the map records nothing and a later field asking for the key mints
  its own. Where the entry already existed, the worker binds the slot to it after the lookup and, if the
  slot has timed out, returns without running.
* A worker whose slot timed out before it resolved never resolves: it returns without acquiring. Only
  the dispatch thread mints outside a scatter, and it is blocked in the join until the deadline, so no
  entry minted after a worker's deadline is ever one that worker runs on.
* At the deadline the join times out each slot still running or bound. A bound slot's entry is marked
  timed out (a volatile flag on the carrier's `Entry`), removed from the carrier's map (a conditional
  remove of that entry), so a later field mints the key afresh, and put in the carrier's set of
  stragglers.
* The entry's flag is the one mark: everything that asks whether a connection timed out reads it. The
  slot's timed-out state covers only a worker that has not bound an entry yet, and the straggler set is
  an ownership list, the entries out of the map that still owe an abort, which nothing reads as the
  mark.
* A straggler aborts its entry through `PinnedConnection.abort()` when its worker returns, and the entry
  leaves the set; `releaseAll` aborts every entry still in the set. The exactly-once flag on
  `PinnedConnection` already makes the two safe against each other.
* The `RejectedExecutionException` and `InterruptedException` arms of `scatter` time out the slots of
  the workers already submitted, by the same path.

A worker that never returns is still aborted at the operation's end.

#### A straggler under a mutation field

`MutationFieldScopeEmitter` emits the field scope into the same carrier, and it reads the quarantine
too. Each reader moves onto the entry:

* the field's ledger records the connection it opened on: `enlist` sets the `Entry` on the key's
  `Opening` when it reserves it, and `settleField`, `afterRollback` and the abort that
  `abortTimedOutForFailureMessages` emits read the opening's entry where they look the key up in the
  carrier's map today (`entries.get(key)`, `entries.remove(key)`). The scope settles the connection it
  opened, whatever the map holds for the key by then;
* `enlist` refuses an entry marked timed out where it refuses a timed-out key today, and refuses a key
  whose reserved `Opening` holds an entry marked timed out. Since no entry enlisted in a field leaves
  the map early, that is the only way a field can meet a second connection for one key, so one field
  never holds two, as today; the field is already failing, since its settle rolls back;
* `settleField` reads the opening's entry's mark where it reads `timedOutTenants` today, for the
  scope it neither probes nor ends and the cause that fails the field, so a field whose fanned
  tenant timed out still rolls back and never reports a write the abort discards;
* `afterRollback` reads the field's own opening's entry's mark to put its failure messages on a fresh
  connection, as it does for a timed-out key today.

A later top-level mutation field opens its own scope, so it mints the timed-out tenant's key afresh,
which is the contract change of the Goal; within the field that saw the timeout the key stays refused.

`timedOutTenants` goes, with every reader: `scatter`'s three adds (the join's timeout, the
`InterruptedException` arm and the `RejectedExecutionException` arm), `entryFor`'s two checks,
`releaseAll`'s abort arm, `enlist`'s check, `settleField`'s three and `afterRollback`'s one.

With the contract change, a later field that needs a timed-out tenant's key gets a fresh connection
where `entryFor` refuses the key today. That is a behaviour change, and the first-client docs say it.

### Where the change goes

The fanned fetchers do not change: `fanOutRows` and `fanOutBatchRows` keep their signatures, and the
check reads the carrier's own constants. So nothing passes through `TenantStrategy.Fanned`, which
`LauncherCommands.tenancyOf` builds for `RootLauncherRenderer.fannedBody` and `BatchedRowsFragments`, and
the command tier R876 is retiring is not extended. The change is in the emitted carrier, in
`ConnectionRuntimeClassGenerator` and the field scope `MutationFieldScopeEmitter` emits into it, and in
the one new store read that feeds it. R876's node "A @tenantFanOut scatter is stated as a connection
outcome" had not landed when this item started, so it was taken here, on the architect's advice:
the connection rule states `SCATTER`, the marker exemptions in it and in the route-defect rule go, and
the store read classes `SCATTER` as a minter with no read of the marker. Only the batched child's
emission still reads the marker, an open R876 node of its own. The store read names a producer by
its element's own coordinate: an implementing object type redeclares an interface's field, so the
interface expansion the Tests section names has no row to expand and was left out. The fact
document's child service is `Film.servedBy` rather than `Film.mountedPrincipal`, which needs a session
configured; the execution tier keeps `Film.mountedPrincipal`.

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
for a tenant a `@tenantFanOut` field reads, as soon as that tenant's query returns when the request
selects nothing below the fanned field that reads on it (a `@splitQuery` child or a child `@service`
does) and the fanned field is not below a mutation field. A key needed again after its
connection was released is asked of your source again, so `acquire` may see one key more than once in a
request, never while it holds a lease for it. A tenant you refuse is remembered for the rest of the
request and never asked again."

For `tenantFanOut.adoc`: "Each tenant's connection goes back to its pool as soon as that tenant's query
returns, unless the request selects a field below the fanned field that reads on it (a `@splitQuery`
child or a child `@service`), or the fanned field is below a mutation field, where the connection
carries the field's transaction; in those cases it is held until the operation ends."

## Tests

* Unit tier: the carrier is emitted code, so a test compiles `OwnedConnections` and drives `scatter` with
  a stub source that records each `acquire` and release in order: a worker's lease released before the
  join returns when nothing reads after; held to `releaseAll` when something does; an entry minted
  before the scatter left alone; a scatter dispatched under a mutation field held to `releaseAll` though
  nothing reads after; a key acquired again after its early release. The straggler cases each get one:
  a slot timed out before its worker resolved never acquires; one timed out while its worker is pinning
  leaves no entry in the map, so a later `dslFor` of the key mints its own connection; one timed out
  while bound is marked, removed from the map at the join and aborted when its worker returns, or by
  `releaseAll` if it has not; a rejected submit times out the submitted slots; nothing is released and
  aborted both. Under a mutation field, a straggler rolls the field back with its cause and its scope is
  neither probed nor ended; the field refuses a fresh connection for the timed-out key, a later
  top-level mutation field mints the key afresh and settles it as its own; and the failure messages of
  a field whose own connection timed out go on a fresh one. The selection
  walk gets its own, called with a stub selection: nothing selected releases; a reader selected
  directly, or below a projection or a nesting type, holds; a reader selected only below a minter
  releases; a reader under one of several object types holds; a reader skipped by `@skip` releases.
  `testing.adoc` § "Unit tier" says where it goes.
* Pipeline tier: a fact document claims the `SCATTER` connection rows for `Query.filmsEverywhere` and
  `Language.films`, where R876's node does not already claim them, and the `INHERIT` rows for
  `Film.inventories` and `Film.mountedPrincipal`. A test of the new store read, built on that document,
  pins the two sets: the readers hold `Film.inventories` and `Film.mountedPrincipal` and not
  `Film.actors`, which is no producer; the minters hold the two fanned fields and a `ROUTED` producer;
  an interface-declared producer appears once per implementing object type.
* Execution tier: `TenantFanOutExecutionTest`'s source counts acquires and releases per key. The
  projected query (`filmsEverywhere { actors }`) sees each tenant released before the operation ends,
  observed from a field resolved after the fan-out, and so does `Language.films { title }` under the
  batched path; the split query (`filmsEverywhere { inventories }`), a child `@service`
  (`filmsEverywhere { mountedPrincipal }`) and `Language.films { inventories }` see today's single
  acquire and release per tenant at the end; two fanned fields over the same domain in one query see two acquires per tenant, never two held at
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
* **Whether the outlives case is worth a second step.** Where the request selects a child that reads on
  the key, nothing improves.
  Releasing when the fanned field's value completes (instrumentation field completion) would help it,
  but under `fanOutBatchRows` one scatter serves every parent in the batch, so it needs a count per key
  across parents. Left out of this item; a successor if sis's schemas fan out mostly over split children.

## Other solutions we've considered

* **Release at the worker's end and keep "one acquire per key per request".** The item's first filing.
  Both cannot hold where a child reads on the key after the scatter, so one of them had to give.
* **Deciding the lifetime at build time alone.** The spec's first answer: a stored "does any producer
  below inherit this fanned field's key", read once by the emitter. A type is reached the same way
  whatever the request selects, so every fanned field over a type with a split child or a child service
  (every fanned field sakila has) would never release early. The build states which fields could read;
  only the request says whether one does.
* **Deciding which producers read on the key in the emitter.** Which producers run on a key handed down
  is decided once, at capture, and stored as the connection outcome; the emitter reading the schema
  again to work it out would be a second answer beside the store's. Only the per-request residue, which
  of them the request selects, is left to the runtime boundary.
* **A relation naming the producer whose key each inheriting producer runs on.** The spec's first
  store fact. An occurrence is kept per field, so `Film.inventories` is one row reached under
  `Query.films`, `Query.filmsEverywhere` and `Language.films`, each minting a different key; one origin
  per inheriting producer cannot be stated, and the type graph's cycles leave no parent-to-child depth
  to derive it by.
* **A stored reach of the types below each fanned field.** Keyed on the fanned field and staged a depth
  at a time as `TypeSchemaReach` stages `graphitron_type_schema_reach`, it states the origin the first
  relation could not. It is still keyed on types, so through a cycle it cannot tell a type reached on
  the fanned key from the same type reached again below a minter, and its grain sentence does not
  finish cleanly. The selection walk sees paths, so it is finer than any such relation, and it needs
  only the outcome the store already holds: a new stepped relation with an owner and a sweep would buy
  less than the walk gives for nothing.
* **The lease outlives its worker as the stored fact, at the fanned field's grain.** Names the runtime's
  question rather than a fact, and cannot see the request's selection, which is what decides.
* **Releasing a mutation field's fanned leases at its settle.** Once the field's transaction has
  ended its connections are free, so the settle could release them and help a multi-field mutation.
  Under `ROLLBACK_ONLY` the settle does not end the operation's transaction, which later fields read,
  so there it would roll back what they are meant to see; and a field's entries leaving the map early
  would put `brokenKeys`, keyed by connection key like `timedOutTenants`, on the same footing, a second
  ledger to move onto the entry. Holding to `releaseAll` under a mutation field costs nothing a
  mutation request does today.
* **Passing the reader set to each fanned fetcher.** A per-fanned-field argument to `fanOutRows` and
  `fanOutBatchRows` would ride `TenantStrategy.Fanned` until R876 moves fan-out to the store-side
  emitters. The sets are per graph, so they live on the carrier, and no fetcher changes.

## Reviewer findings

### Round 1 (session_01FY5Uvt2HP4ee5ry9FJrMCS, 2026-12-04): revisions requested

The carrier half is well grounded: every symbol, test and passage the spec names exists as named, the contract change is signed off and recorded where `workflow.adoc` says it should be, and releasing a worker's lease through `PinnedConnection.release()` extends the shape already in the tree. Two findings fail question 1 and question 2 on the store fact, which decides when the carrier releases, and a third fails question 2 on the straggler path.

1. **The stored fact is per field, so the Goal's examples do not follow from it (question 1).** An object field's occurrence is kept per field, not per path (`graphitron_occurrence_connection_rule.sql`: "an occurrence being kept per field rather than per path"; `tenant-row-routes.graphqls` claims coordinates such as `Film.language`). `Film` in `multitenant.graphqls` declares `inventories` (`@splitQuery`), `mountedPrincipal`, `servedBy` and `servedByHolder` (`@service`), and `stock: FilmStock`, whose fields include `@splitQuery` children. Every one is an `INHERIT` producer below every `[Film]` field, so "does any producer inherit the key this fanned field mints" is true for `Query.filmsEverywhere` and `Language.films` whatever the request selects. Under the plan, `{ filmsEverywhere { title actors { actorId } } }` holds every tenant's connection to the operation's end, the execution test the spec names for it fails, and no fanned field in the tree improves. The Goal promises a per-request outcome ("wherever nothing below the fanned field reads on that tenant's connection"); the mechanism delivers a per-schema one. Satisfied when the Goal says which fanned fields improve under a build-time fact (those whose type reaches no producer of its own, if that is the rule), the examples and tests use a field that does (sakila has none today), and the spec says whether sis's fanned types fall in that class, since sis is the named beneficiary. If the author wants the per-request outcome instead, the plan has to say how the fanned fetcher reads the selection against the stored producers, and why that is not the "deciding the lifetime from the selection" this spec rejects under *Other solutions we've considered*.

2. **`graphitron_occurrence_connection_inherit` cannot be keyed on the inheriting producer alone (question 2).** Its grain, "this producer runs on the key that producer minted", names one origin per row, but `Film.inventories` is one occurrence reached under `Query.films` (`ROUTED`), `Query.filmsEverywhere` and `Language.films` (fanned) and other producers of `Film`, each minting a different key. The reach is also cyclic (`Film.inventories` to `Inventory.film` to `Film`), and an object field's occurrence has no `parent_coordinate`, so "a depth at a time" has no depth to step on: the parent producer is found through the types the fields return. Satisfied when the plan states the relation's real grain and key (inheriting producer and origin producer together, or whichever the author settles on), how its derivation reaches a fixed point over a cyclic type reach without a common table expression or says why one is needed, and its grain sentence restated against that key. If no finer fact can be keyed, the rejection of the fanned-field-grain fact under *Other solutions we've considered* needs revisiting rather than standing as written.

3. **A straggler that has not minted its entry has nowhere to carry the timed-out mark (question 2).** The scatter runs on a bounded pool, so when the join's deadline passes a worker can still be queued or inside `computeIfAbsent`, and there is no entry for the join to mark. Today `timedOutTenants` covers that worker: `entryFor` refuses its key before minting and again after the pin. With the set gone and the contract letting a later field mint the key afresh, the late worker either mints a connection nothing marks, or, if a later field has minted the key in the meantime, `computeIfAbsent` hands it that field's entry and a pool thread runs on a connection the dispatch thread holds, which `scatter`'s single-owner rule forbids. The `RejectedExecutionException` arm of `scatter` also quarantines through `timedOutTenants`, and the plan does not say what replaces it there. Satisfied when the plan says where the mark lives for a worker with no entry yet (per-worker state checked before and after minting, say), that a timed-out worker never adopts an entry minted after its deadline, and what the rejected-submit arm does in place of the set.

Verdict: stays in Spec.

### Round 2 (session_01FY5UvrupQp8UxWmKE3dPwL, 2026-12-04): revisions requested

Round 1 is answered. The Goal now says what changes for a consumer (a tenant's connection goes back to its pool when its query returns, unless the request selects a reader below the fanned field; the source may be asked for one key more than once, never while it holds a lease for it), and the examples follow from the mechanism: the selection walk against the stored `INHERIT` readers and `ROUTED`/`UNSCOPED`/`SCATTER` minters is per request, adds no relation, and keeps the fanned fetchers and `TenantStrategy.Fanned` untouched. The per-worker slot answers where a straggler's mark lives before it has an entry. One finding remains, on question 2.

1. **The mutation field scope is keyed by connection key and reads `timedOutTenants`, and the plan retires the set without saying what replaces it there (question 2).** *Stragglers* lists the set's readers as `entryFor`'s two checks and `releaseAll`'s abort arm. `MutationFieldScopeEmitter` emits five more into the same carrier: `enlist` refuses a timed-out key's enlistment, `settleField` forces the field to roll back with a cause for a recorded scope whose key timed out and skips that scope in the probe and in ending (its transaction is left to the abort), and `afterRollback` writes the failure messages on a fresh connection when the field's own key timed out. These are what keep a straggler under a mutation field from committing, and an implementer who deletes the set as the plan says has to redesign them. Beyond the set, that machinery assumes the invariant the contract change breaks, one connection per key per operation: `enlist` reserves one `Opening` per key in `field.opened`, so a second connection for the same key under the same field finds the reservation, awaits it and is handed out with no transaction opened on it; and `settleField` resolves each recorded scope's connection by `entries.get(key)`, which after the join's removal of a straggler's entry is null, or a different connection minted for the key since. The plan does name one mutation-scope case (a lease enlisted in an unsettled scope is released at the settle) but not how: `settleField` releases nothing today, and the plan does not say whether such an entry stays in the map until the settle or is removed at the worker's end and held elsewhere. Satisfied when the plan says, for a fanned field dispatched under a mutation field: what `enlist`, `settleField` and `afterRollback` check in place of `timedOutTenants` (the straggler set, say, or the slot); how a field scope tells two connections for one key apart, or why a field can never see two (an entry enlisted in the field stays in the map until the settle, and a straggler's key is refused within the field as today, for instance); and where the settle's release of a deferred lease happens. The unit-tier list should then carry the straggler-under-a-mutation-field case.

Verdict: stays in Spec.
