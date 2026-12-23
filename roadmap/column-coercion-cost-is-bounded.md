---
id: R1188
title: "_entities and nodes refuse a request giving more keys than a configurable limit"
status: In Review
bucket: bug
priority: 1
theme: nodeid
depends-on: []
created: 2026-11-16
last-updated: 2026-12-23
---

# _entities and nodes refuse a request giving more keys than a configurable limit

## Goal

A request may give `Query.nodes` at most 1,000 ids and federation's `_entities` at most 10,000 representations (a representation is the key object a router sends for one entity), unless the application configures other limits. A field that goes past its limit answers `null` with one client error saying what the limit is, and none of its keys is decoded and no connection is taken for it. Today both fields take as many keys as the request carries.

With the sakila schema's `nodes(ids: [ID!]!): [Node]` and a limit of 2:

```graphql
{ nodes(ids: ["Q3VzdG9tZXI6MQ", "Q3VzdG9tZXI6Mg", "Q3VzdG9tZXI6Mw"]) { id } }
```

```json
{ "data": { "nodes": null },
  "errors": [ { "path": ["nodes"],
                "message": "nodes takes at most 2 ids in one request, and this request gives more. Split the ids over several requests." } ] }
```

Details are held outside the public tree; ask the maintainers.

## Shipped

The item's other half, bounding what coercing one numeric value costs, has landed, its Spec and Ready gates waived by the user. `9e78856a2` refuses a numeric key, tenant or cursor value on its size before parsing it, `d319968ea` brings a client's column-bound values under the same bound (`ColumnValues.fromWire`), `2aad5edb` makes the bound a private precondition of every `ColumnValues` entry point (`inRange`), and `699fb94d` states it once in the federation reference, pinned by `NumericValueSizeDocTest`. Nothing is left to do there. The changelog line at Done names both halves.

## The rule

* **Two limits.** `RepresentationLimit` for `_entities`, `NodeIdLimit` for `nodes`. They are separate because the two lists have different authors: a router composes the representations from the page and list sizes of a whole supergraph query, and the subgraph's client cannot split them, while the client writes the ids itself and can.
* **The count is the operation's.** An operation may select either field more than once under aliases, so the lists are summed, `_entities` apart from `nodes`. The sum is kept per lookup and not per field name: `getNodes` serves every plural `Node` root field, whatever the schema calls it.
* **What is counted** is the length of the list as received: nulls, duplicates and representations this subgraph cannot resolve included.
* **When.** After the empty-list answer and before anything reads an element: before the `__typename` check, before a voucher is verified, before an id is decoded. A refused `_entities` field reads no voucher, so it writes no voucher audit line and rejects no request.
* **Add, then compare.** A list that brings the sum to the limit is admitted; one that takes it past is refused whole. The sum keeps what a refused list added, so every later non-empty list of that lookup is refused too.
* **The refusal** is the generated `GraphitronClientException` routed through `ErrorRouter`, so `FetcherErrorResponse.clientErrorMessage` can reword it. It is one error at the field's own path, never one per element, and names the limit and no value the request gave. For `nodes` it is the message under Goal, opening with the field's name in the schema (`env.getFieldDefinition().getName()`), since the author names a plural `Node` field and an alias is the request's own text. For `_entities` it is "_entities takes at most 10000 representations in one request, and this request gives more. Ask for fewer entities in one request.", because its reader wrote the supergraph query and cannot split the list. How far the `null` reaches is the schema's own nullability to say: `_entities` is `[_Entity]!`, so a refusal there answers `data: null`; `nodes` depends on whether the author wrote `[Node]` or `[Node]!`.
* **Asked once.** Each limit is asked once per operation, with the environment of the first field that needs it, and held. The answer can depend on the request (a batch integration may be given more) but not change partway through it.
* **It fails closed,** as `VouchedValueLimit` does: an answer below 1 admits no key, and `Integer.MAX_VALUE` is no practical bound. If the hook throws, the default stands and Graphitron logs the one ERROR line every hook failure gets.
* **Both engines.** The defaults hold on the escape-hatch engine (`Graphitron.newGraphQL()`) too, where a consumer puts another limit into the request's `GraphQLContext` under its class, as with `BatchSizeLimit`.

Outside the rule: `Query.node(id:)`, which takes one key; lists of ids or keys on fields the author declares; and an entity fetcher the consumer supplies through `fed.fetchEntities(...)`.

## Rulings

Filip, 2026-12-23, "yes to all three":

1. **The defaults are finite, 1,000 ids and 10,000 representations.** They refuse requests that succeed today, which "Existing schemas keep working" (`docs/graphitron-principles.adoc`) allows only as a break someone decides on, and this is that decision: without a default, an application that configures nothing has no limit. For `nodes`, 1,000 matches `VouchedValueLimit`, and a client over it can split. For `_entities`, 10,000 is an estimate, put to Filip as one, and not a measurement: it leaves the vouched-for limit of 1,000 reachable, since every vouched-for value arrives in a representation, and is well under the roughly 40,000 to 60,000 short representations that fit the HTTP endpoint's default 2 MiB body. An application whose router sends more raises it with `withRepresentationLimit`, which the `BREAKING-CHANGE:` footer says.
2. **`VouchedValueLimit` stays beside `RepresentationLimit`.** They bound different things: what one connection key costs the database, and how many keys an operation has decoded.
3. **The criterion is written down.** A limit nothing at build time reads is a runtime hook; one the build reads is build configuration. The passage drafted under "Passages this changes" says it only of limits on how much a request asks of the generated schema, which is narrower than the question put to Filip: said of every limit it is false, of `GraphitronApplication.maxRequestBytes()` for one. Its wording is signed off before the page changes.

## User documentation (first-client check)

Two rows for the hook table in `runtime-api.adoc`, given here as a list:

* `RepresentationLimit`, set with `withRepresentationLimit(limit)`. Decides the most representations one request may give `_entities` (`maxRepresentations(env)`), summed over every `_entities` field of the operation, asked once per request and held. A field that goes past it answers `null` with one client error, before any key is read. Default: ten thousand (`GraphitronRuntime.DEFAULT_REPRESENTATION_LIMIT`). It fails closed: an answer below 1 admits none, so answer `Integer.MAX_VALUE` for no practical bound. Only in a build with a federation key on a table-bound type.
* `NodeIdLimit`, set with `withNodeIdLimit(limit)`. The same for the ids given to `nodes` (`maxNodeIds(env)`). Default: a thousand (`GraphitronRuntime.DEFAULT_NODE_ID_LIMIT`). Only in a build with a node type this subgraph resolves.

And one paragraph in `federation.adoc`, under "How an entity is resolved":

> A request may give `_entities` ten thousand representations. Past that the field answers `null` with a client error and reads none of them. A router sends one representation per distinct entity the query reached, so a subgraph behind large pages may need more: `Graphitron.runtime(...).withRepresentationLimit(env -> 50_000)`.

## Implementation

* **`KeyLimits`**, a new generated class in `<outputPackage>.schema`, rendered by a new emitter in `no.sikt.graphitron.emit`. Two public static methods, `admitRepresentations(env, count)` and `admitNodeIds(env, count)`, each throwing `GraphitronClientException` when refused; public because the callers are in `.util` and `.fetchers`. It builds no `GraphQLError`.
* **Its state** is one private holder per lookup and `env.getExecutionId()` in the request's `GraphQLContext`. The execution id is part of the key because `ExecutionInput.transform` hands the same context to a second execution. The key is a private record, so the null execution id of an environment a unit test builds is a key like any other. The holder adds in a `long` under its own monitor. It asks the hook there and not inside `GraphQLContext.computeIfAbsent`: that map is a `ConcurrentHashMap`, which fails a hook that puts something in the context while its own entry is being computed. The connection carrier cannot hold the count, since the escape hatch has none.
* **`RepresentationLimit` and `NodeIdLimit`**, one abstract method each and nothing else, so a lambda is a complete limit. `ConnectionRuntimeClassGenerator` adds the withers, accessors and `DEFAULT_` constants to `GraphitronRuntime`, and `GraphitronConnectionInstrumentationGenerator` publishes each under its class key as it does `BatchSizeLimit`.
* **When they are emitted, and by what.** `FixedRuntimeEmitter` writes all three, as it writes `VouchedValueLimit`, and none is planned: `GraphQLRewriteGenerator.renderGlobal` throws for a planned kind that emitter owns, and the three new kinds join that arm. Each hook exists exactly where the class that asks it does, so no build has a limit without the code that asks it: `RepresentationLimit` with `EntityFetcherDispatch`, `NodeIdLimit` with `QueryNodeFetcher`, `KeyLimits` with either. The generator reads those two answers once off `plan.globals()`, as it does `entityDispatch` today, and hands the same two booleans to `FixedRuntimeEmitter.render`, `ConnectionRuntimeClassGenerator` and `GraphitronConnectionInstrumentationGenerator`. The node answer must come from the plan and not from `graphitron_node_served_by_id`, which is narrower than the walk's `NodeType.resolvable()` that `EmitPlan` reads: a `getNodes` would then name a class that was not emitted. Moving that gate to the store belongs to R1228's node "Whether the entity dispatch and the node fetcher are emitted is stated once", and the hook follows when it lands.
* **One reading of a limit.** `OwnedConnections.vouchedValueCap` already spells "no hook or a throwing one gives the default, below 1 gives none". That moves into a package-private helper beside `ErrorRouter.contained`, taking the hook or null, the call and the default. The hook is an argument because the two callers find it in different places: `vouchedValueCap` on the runtime, `KeyLimits` in the request's `GraphQLContext`.
* **`EntityFetcherDispatchClassGenerator`.** The two `fetchEntities` bodies (`EntityLoaders.fetchEntities` and, for a multi-tenant build, `buildFetchEntitiesMethod`) begin with the same statements; those become one shared head carrying the check. `resolveByReps` is private and called only from there, so it needs none of its own. The field is registered with federation-jvm unwrapped, so the head catches the refusal itself, around the `admitRepresentations` call and nothing else, and returns `CompletableFuture.completedFuture(ErrorRouter.surfaceClientErrorOrRedact(refused, env))`. Both bodies return a future of a `DataFetcherResult` over a list, and that method is generic in what the result carries, so one statement serves both.
* **`QueryNodeEmitter.nodes`** checks after its empty-list answer and returns a failed future, as `node` does. A plain throw would escape: `TypeFetcherGenerator.buildNodeDispatch` routes only `.exceptionally`.
* **Registration.** `GlobalUnitKind`, and the edges in `PlanCompileGraph` (both dispatchers to `KeyLimits`; `KeyLimits` to the hooks, `ErrorRouter`, the client exception and the runtime's defaults; the instrumentation and the runtime to the hooks).
* The landing commit is `feat(R1188)!` with a `BREAKING-CHANGE:` footer naming both defaults and both withers.

## Passages this changes

For sign-off with the change, each in its page's own voice:

* `docs/manual/reference/runtime-api.adoc`, "Consumer hooks": the two rows above, the opening count ("Three interfaces are emitted unconditionally ... and a fourth"), and the escape hatch's "put one of the first three into each request's `GraphQLContext`", which becomes every hook but `VouchedValueLimit`.
* `docs/manual/reference/index.adoc`, the "Runtime API reference" entry: its list of the hooks a `GraphitronRuntime` carries.
* `docs/manual/reference/federation.adoc`, "How an entity is resolved": the paragraph above.
* `docs/manual/reference/directives/node.adoc` and `docs/manual/how-to/global-id.adoc`, "`Query.node` and `Query.nodes` dispatch": the limit on `nodes`, linking to the hook table. `global-id.adoc` says today that a bad id fails only its own position; the limit is the one refusal that fails the whole field.
* `docs/manual/how-to/voucher-handover.adoc`, steps 5 and 6: a list of more than ten thousand rows needs `withRepresentationLimit` beside `withVouchedValueLimit`.
* `docs/architecture/reference/code-generation-triggers.adoc`, the producer passage: "a malformed id fails its own position and not the field" gains the exception for a list past the limit.
* `docs/architecture/reference/runtime-extension-points.adoc`: a new section before "Complementary Technologies", stating ruling 3:

  > **Limits on what a request asks of the schema.** How much one request may ask of the generated schema is limited in one of two places, and what reads the limit decides which. A limit nothing at build time reads is a hook on the runtime, since the right number depends on the deployment and on the request, and a build knows neither: `NodeIdLimit` for the ids given to `nodes`, `RepresentationLimit` for the representations given to `_entities`, `VouchedValueLimit` for the vouched-for values one connection key admits. A limit the build reads is build configuration: `<maxAllowedPageSize>` lowers the default page size the schema publishes and fails the build on a larger default an author wrote, as well as lowering a larger page a client asks for. Two settings beside these limit something else. `BatchSizeLimit` is a hook too, but it splits a batch over several statements and refuses nothing. The size of a request body is the HTTP endpoint's to limit, with `GraphitronApplication.maxRequestBytes()`, before the schema is reached.

  The vouched-for passage on the same page ("The set is bounded by a runtime hook, not by the schema") then points at that section in place of its dated attribution, so the page's ceiling in the `check-dated-attributions` file falls by one. Nothing on the page contradicts the section. "Where each concern belongs" keeps what a schema author should read in the SDL out of runtime hooks, which is about business rules and stands.

## Tests

* **`KeyLimits` alone,** compiled and called directly, as `RequestRejectionCarrierTest` does its carrier: exactly the limit is admitted and one more refused; two lists are summed; a list after the crossing is refused; the lookups are counted apart; the hook is asked once; a throwing hook gives the default; with no hook, 1,000 ids and 10,000 representations are admitted and one more of either is refused; 0 and a negative answer admit nothing; a hook that puts an entry in the `GraphQLContext` works; two executions sharing a context are counted apart.
* **`nodes`,** in `QueryNodeEmitterExecutionTest`: a list past the limit that also holds a malformed id fails the future with `GraphitronClientException`, and the carrier stub's `ASKED` stays empty. This is what shows the refusal comes before decoding. The error's path is not visible there, since the test calls `getNodes` directly over an `ErrorRouter` stub, which gains the shared helper.
* **`_entities`,** the same case against both bodies: in `FederationEntitiesDispatchTest`, and in `TenantDivinedRoutingExecutionTest` for a multi-tenant build.
* **End to end,** a new `KeyLimitExecutionTest` beside `BatchSizeLimitExecutionTest`: one variable handed to two aliased `nodes` fields crosses a limit either alone would meet, with one error, at the later field's path, and the earlier field's rows still answered; the runtime's wither and the escape hatch's context entry both take effect; `FetcherErrorResponse.clientErrorMessage` rewords the refusal.
* **An accepting build,** in `VoucherDispatchTest`: a refused field verifies no voucher and writes no audit line. The existing `VouchedValueLimit` cases stay green over the shared helper.
* **Emission,** in `FixedRuntimeEmitterTest`: a build with no entity key has no `RepresentationLimit`, and one with no `QueryNodeFetcher` no `NodeIdLimit`. Beside it, a fact document whose only resolvable node carries `@field` on its `id`, the case where the two node gates differ, whose generated code compiles.
* **Documentation,** a test in the form of `NumericValueSizeDocTest` pinning the two numbers the manual states to `GraphitronRuntime`'s constants.

## Other solutions we've considered

* **A Maven parameter in a `store_graph_*` relation,** as `<maxAllowedPageSize>` is. That number is read at build time: it lowers the published `first:` default and makes an authored default above it a defect. Nothing at build time would read these two, so the relation would have no reader, and the number depends on the deployment and the request, which a build cannot see. `VouchedValueLimit` was ruled a runtime hook on 2026-11-24 for a limit of the same kind, and ruling 3 makes that the general criterion.
* **One hook for both fields,** told apart by `env`. A lambda `env -> 5000` would then set both, silently halving one default to raise the other, and it would tie together two lookups `code-generation-triggers.adoc` says are resolved apart.
* **A limit per field.** Aliased fields handed one variable would each be admitted, so it would not limit what the operation decodes.
* **Answering the first keys and failing the rest,** as `VouchedValueLimit` does. That limit falls on single values among others that are fine; this one is about the size of the list, and an error per key past it would grow with the list.
* **Refusing at the HTTP boundary or in the instrumentation.** The first covers only `graphitron-jakarta-rest`, and the second not the escape hatch.
* **Emitting both hooks in every build.** Simpler to register, but leaves a subgraph without entities a setting that does nothing.

## Architect consultation

Consulted twice on 2026-12-23. On taking the item up, taken from it: two hooks rather than one, a class of its own rather than `ErrorRouter` as the home, the count kept per lookup and per execution, the unwrapped `fetchEntities` and the `.exceptionally`-only `nodes` route, the shared limit helper, and the interaction with `VouchedValueLimit`'s default. It withdrew an earlier leaning towards a build-time parameter, and put the defaults to Filip, who ruled on them (ruling 1). It suggested gating `NodeIdLimit` on `graphitron_node_served_by_id`; the plan ties it to whatever gates `QueryNodeFetcher` instead.

On the finished plan, before review: it agreed with that last answer and raised nine corrections, all taken. The ones that changed the plan are `FixedRuntimeEmitter` as the one owner of the new classes, where the plan had also registered them in `EmitPlan`; the narrower criterion passage, with the counterexamples to the first draft; the `nodes` test asserting what it can see; and both messages spelled out.

On the implementation, before review, it raised four points. `EmitPlan.keyLookups()` is the right home until the gate moves to the store, and R1228's node "Whether the entity dispatch and the node fetcher are emitted is stated once" should name it and the `node-served-by-column-id-only` witness when it is next revised; left to that item. The defaulting overloads of `FixedRuntimeEmitter.render` and the two runtime generators could go; kept, as the `VouchedValueLimit` overloads were, since each has callers that build no lookup. The addresses of `KeyLimits` and the hooks are spelled at each use rather than taken from one place, as `VouchedValueLimit`'s are; that belongs to R1228's node on spelling the fixed runtime's API once. And the reviewer should confirm that the `runtime-extension-points.adoc` passage, which ships ruling 3's text verbatim, has the wording sign-off ruling 3 asks for; the commit records the ruling, not a separate sign-off of its words.

The `node-served-by-column-id-only` fact document states no configuration, so the test-schema generator generates and compiles it, as the emission test asks.
