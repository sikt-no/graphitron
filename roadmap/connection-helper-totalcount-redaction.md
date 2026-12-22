---
id: R476
title: "A failed totalCount answers a redacted error, never the SQL"
status: In Progress
bucket: generator
depends-on: []
created: 2026-07-14
last-updated: 2026-12-22
---

# A failed totalCount answers a redacted error, never the SQL

## Goal

When the query behind a connection's `totalCount` fails, the client reads the same redacted error every other failed field gives it, and the operator finds the failure in the log. Today the client reads the SQL statement, and nothing is logged.

A *connection* is the paged form of a list (`edges`, `nodes`, `pageInfo`, `totalCount`). Its count is a query of its own, run only when the client selects the field, so it can fail while the page succeeds. With `Film.actorsConnection` from the sakila example schema:

```graphql
type Film @table(name: "film") {
    actorsConnection(first: Int, last: Int, after: String, before: String): ActorsConnection!
        @reference(path: [{key: "film_actor_film_id_fkey"}, {key: "film_actor_actor_id_fkey"}])
        @defaultOrder(primaryKey: true)
}
```

```graphql
{ filmById(film_id: ["1", "2", "3"]) { actorsConnection(first: 1) { totalCount nodes { lastName } } } }
```

If the count fails, each of the three films answers `totalCount: null` with its page intact, both before and after this item. What changes is the error at each `totalCount`:

* Before: `Exception while fetching data (/filmById[0]/actorsConnection/totalCount) : SQL [select "countSource"."__idx__", count(*) from ... "public"."film_actor" ...]; ERROR: ...`, the whole statement and the driver's message, once per film.
* After: `An error occurred. Reference: <uuid>.`, the same reference on all three, and one log record carrying that reference.

The published contract already promises this (`docs/manual/how-to/error-channel.adoc`, "Unmatched exceptions: redact and correlate"), so this is a fix.

## Where the gap is

`ConnectionsEmitter` writes the generated `Connections` class. Its `register` method wires each connection field to a member of that class, choosing by the *position* the field fills (`EDGES`, `NODES`, `PAGE_INFO`, `TOTAL_COUNT`, `FACETS`). Two members run SQL when they are read, through a function the field's fetcher supplied: `totalCount(env)` and `facets(env)`. The other three read the page already fetched.

Only the `FACETS` arm catches a failure and hands it to `ErrorRouter.surfaceClientErrorOrRedact`, the generated method that redacts and logs. The `TOTAL_COUNT` arm is a bare call, so its exception reaches graphql-java's default handler, which copies the message to the client and logs nothing.

Checked at `709021a`:

* Reproduced on the sakila example against PostgreSQL by breaking the count statement of `Query.filmsFaceted` and of `Film.actorsConnection`. Breaking the facets statement instead gives the redacted error.
* A pattern scan of the example's generated fetchers found no other that runs a statement without routing its failure, itself or in its caller.

## Implementation

The routing is in `ConnectionsEmitter`; the producers, `ConnectionHelper` and the store do not change.

* `register` routes a field when `ConnectionsQuery.Connection.pageFreeFields()` contains it, whatever position it fills. That set is the store's own statement of which fields run something on request: `graphitron_producer`'s `COUNT` and `FACETS` rows. `readsPage` already reads it, and routing becomes its second reader.
* The position switch then yields only the member call. The try/catch now written inside the `FACETS` arm moves to one method that wraps a call in the routed body: catch `Exception`, return through `ErrorDispatchFragments.redactArm(...)`. The `FACETS`-only catch goes.
* `PlanCompileGraph`, the graph the dev loop recompiles by, declares that `Connections` reads `ErrorRouter` in every build with a connection, where it did so only beside a facets unit. `IncrementalCompileHarnessTest` compares the graph with what javac resolves and holds this.
* The javadoc of the class, of `register` and of `Runtime` states the rule for facets alone. It states the new one: a field that runs a statement on request has its failure routed.

The set cannot miss a field that runs a count. A fetcher passes the count function to the connection's constructor only where `graphitron_occurrence_producer_connection.counts` is true, and that column is derived from the same `COUNT` rows. A connection type no field returns has no such row, so its `totalCount` stays a bare call that no query can reach. For that reason `register` does not throw when the position and the set disagree.

What follows from routing, with nothing further to build:

* A `GraphitronClientException`, graphitron's own error for a client mistake, keeps its message, as on every other field.
* Mutations settle as before, since any GraphQL error under a mutation field's path already counts as its failure (`docs/architecture/reference/runtime-extension-points.adoc`, "Transactions on the owned-connection path").
* A connection type the schema declares may write `totalCount: Int!`. The null then propagates to the nearest nullable parent and takes the page with it, as it does today.

## Tests

* **The routing, pipeline tier, in `ConnectionsEmitterTest`.** Over the shapes read from `scenarios/connection-positions`, a `FilmsConnection` whose count function throws is fetched through the registry at `FilmsConnection.totalCount` and is answered by the router, while `edges` on the same object still answers. The shapes come from the fact document, so the test also shows that the store's rows select the field. `registerHandsNodesAndFacetsTheirMembers_andRoutesAFailedFacets` holds the facets half, and reads its shape from `scenarios/connection-classes` instead of a literal: the page-free fields now decide the routing, and a literal would keep the test green if the store stopped stating `FACETS`.
* **What the client reads, execution tier, in `ConnectionProducersExecutionTest`.** One request through the `connection-producers` scenario's facade, `{ films(filmIds: [1, 2, 3], first: 3) { nodes { actors(first: 1) { totalCount edges { node { actorId } } } } } }`, whose count fails. It asserts three errors at the three `totalCount` paths, each message the whole redacted text, one reference among them, `totalCount` null and `edges` present for every film, and one call to a `FetcherErrorLog` set on the request.

The execution test sends a request because error routing is what a request test covers (`docs/architecture/how-to/testing.adoc`, "Every emitted unit runs at the unit tier"), though the same page ("Where the logic runs") keeps failure cases in tests of single pieces. The pieces are pinned: the batch keeps one failure for all its parents (`BatchCountsExecutionTest`), and one exception is one reference (`UnmatchedFailureLogExecutionTest`). That a client reads three redacted errors with one reference and keeps its pages is their sum, and no test shows it.

It must not recognise the count by its SQL: assertions on statement text are banned, and `369ba87e9` removed the earlier facets test for matching it. Instead a graphql-java instrumentation sets a flag while the data fetcher of `totalCount` runs, and a jOOQ `ExecuteListener`, on a configuration derived for this test, throws while the flag is set. This was tried against the scenario: it fails the count alone, the pages return, and today the three errors carry the raw message.

Once a counted connection's registration names the router, each harness that compiles one must supply it. `ConnectionsEmitterTest.compile`, `RootReadEmitterConnectionTest` and `RootReadEmitterRoutineTest` named an `ErrorRouter` they did not supply; they name the shared stub `no.sikt.graphitron.emit.stub.ErrorRouter`.

## User documentation (first-client check)

A new section in `docs/manual/reference/directives/asConnection.adoc`, before "Constraints", as `asFacet.adoc` has for facets. This states a rule on a reference page, so it is a candidate until Alf or Filip signs it off (`roadmap/workflow.adoc`, "Capturing a ruling is a decision"). It contradicts no existing passage.

The code has landed. This section and the sentence in `connections.adoc` wait on that sign-off, and the item is not ready for review until they are written or dropped by decision.

```asciidoc
== Failure semantics

`totalCount` is read by a query of its own, so it can fail while the page succeeds. The field is then `null`, the page still returns, and the GraphQL `errors` array has an entry at the field's path. That entry reads as any xref:../../how-to/error-channel.adoc#unmatched-exceptions[unmatched exception] does: a reference to the log, and nothing of the query or the database's message.

On a child connection the parents of a batch share one count query. If it fails, each parent's `totalCount` is `null` with an error of its own, and the errors quote one reference.

A connection type you declare with `totalCount: Int!` gives this up: the `null` propagates to the nearest nullable parent, and the page goes with it.
```

`docs/manual/how-to/connections.adoc`, "`totalCount` is lazy and orthogonal", gets one sentence linking to the section.

## Roadmap entries

* **R1228 (`emitters-read-the-store`), no dependency.** Its open node "A connection's producer returns the connection, and its fields read it" moves these registrations from lambdas to `<TypeName>Fetchers` methods. The leak is live and this change is small, so it does not wait. The routed body is one method and the tests fetch by registry coordinate, so both survive the move. The implementing commit adds a line to that node: the moved fetchers keep the routing.
* The 2026-12-22 staleness audit asks this item to point at `ConnectionsEmitter`'s facets arm and to hold for R1228's root flip. The plan above answers the first by replacing that arm with one rule for both fields, and the second with the paragraph above.

## Not decided here

Whether the connection fields that only read the fetched page (`edges`, `nodes`, `pageInfo`, and an edge's `node` and `cursor`) should route their failures too. They run no SQL, but building a cursor can throw an `IllegalStateException` naming a column, and `error-channel.adoc` states its contract without an exception for them. That is a question for Alf or Filip, and a separate item if the answer is yes.

Whether the generator's side of the rule belongs on an architecture page: a connection field that runs a statement on request has its failure routed. Today it stands in `ConnectionsEmitter`'s javadoc and in R1228's node. If it should bind emitters in general, its page is `docs/architecture/reference/emitter-conventions.adoc`, "Return types". It is a candidate until Alf or Filip signs it off.

## Other solutions we've considered

* **A second catch in the `TOTAL_COUNT` arm.** The smallest diff, but it decides per position what the store already states, and the next on-request position would start out unrouted, as this one did.
* **A redacting `DataFetcherExceptionHandler` on the generated `GraphQL.Builder`.** It would cover every field at once, including the fetchers consumers write themselves, whose errors graphitron does not redact today. That is a change of contract, not a fix.
