---
id: R1228
title: "Generated code is emitted from the store, each emitter owning its query and its side of every seam"
status: In Progress
bucket: architecture
priority: 1
theme: model-cleanup
depends-on: []
created: 2026-12-01
last-updated: 2026-12-28
---

# Generated code is emitted from the store, each emitter owning its query and its side of every seam

## Goal

**The walk dissolves: every class graphitron generates is emitted from the fact store, for reads and
writes alike, and the classification walk is deleted with everything that exists only to serve it**
(Alf, 2026-12-28: "Målet for R1228 er at walken dissolves.").
The walk is the generator's older pass: it builds a schema of its own from the SDL and the jOOQ
catalog, classifies every type and field into a sealed model, and plans the generated code from that
model through command rows. The fact store states the same things as relations, and an emitter is a
class that reads them with a query of its own and renders one kind of generated unit. While both
run, one fact has two statements and a consumer can meet either.

A consumer reading the generated sources then finds:

* every field's fetcher at `<TypeName>Fetchers.<field>`, a `public static` method its registration
  only names, with no registered lambda and no `PropertyDataFetcher` (`emitter-conventions.adoc`
  § Return types);
* code that is clear, easy to find and read, and quick for javac to compile (Alf, 2026-12-01: "The
  code we generate should be clear and easy to discover and read. It should also be fast for Java to
  compile.");
* one generated unit calling another the same way at both ends: a fetcher its body, a body its
  projection unit, its condition and its order, each seam read from the store by the emitters on
  either side of it, so the two sides cannot drift apart.

Where the walk and the store disagree on what a schema means, the store's stated rule is the
contract. Each such change is a `feat` on the node that makes it, breaking where a schema that built
is refused or answers differently, so this item changes behaviour and is not a refactoring alone.

**Done when** these nodes are `done`, each naming what it deletes: "The walk's read path is gone",
"No emitter reads a leaf", "The generator builds no schema", "The generator writes nothing to the
store", "The walk's joined-table route is deleted", "The shadow tests go with their walk side", "The corpus goes" and "`emit` imports no
`render` class". Two tests measure the distance until then: `EmissionCensusTest` censuses what the
store emits for the sakila example and why each of the rest stays with the classified model's
emitters, and `CommandSeamRatchetTest` counts the generator entry points that take the classified
model and the sites that dispatch on its leaves; the first holds nothing back and the second counts
none before the walk is deleted.

**No landing adds to `plan` (Alf, 2026-12-29).** "Det virker som om noen av sesjonene lager ting i
plan-laget i stedet for som emitters direkte. Dette strider mot beslutningen om å avvikle
FCIS-eksperimentet og la emitters kjøre sine egne spørringer." Checked on trunk the same day and
true: the package `plan` (17 files, 4,441 lines) shrinks in net, and landings still add wiring to
it. `LauncherRelation.withChildLoads` carries `emit.ChildLoadQuery.Loads` (`611a85c3f`),
`EmitPlan.framedRoutineWrites` calls `RoutineWriteQuery.read` and `ChildLoadQuery.lifts`
(`fd9d8dff6`), `EmitPlan.servesNodes` runs a query on the store from `plan` (`6ade888f0`), and
`LauncherCommands` and `ProjectionCommands` take new arms (`99f0c501a`, `5b375cf30`); `plan` names
28 classes of `emit`. The ruling of 2026-12-01 stands, "an emitter queries for what it needs; no
commands, no shell", and binds every landing from here: nothing new in `plan`, no field on a
relation, no arm in a commands class, no query on the store from there; what a store emitter needs
it asks for in its own query class, and it is called from where generated units are written. A
landing that must touch `plan` to flip leaves it smaller, and says in its commit what stayed and
why. The wiring already there is debt this item pays before it is done, each session reporting its
own. How it is paid (R1228 session, 2026-12-29): generated units are written by
`GraphQLRewriteGenerator`, and `FixedRuntimeEmitter`, `ConditionUnitRenderer` and
`OrderMethodEmitter` already run there with no plan, each reading its own query class, rendering and
writing its units, and stating to `FetcherOwnership` which coordinates it covers, so the walk is
told only to skip a field. That is the pattern for every store emitter. The cut is in two places,
where `capturedFrom` reads `ChildLoadQuery` into `EmitPlan.produce` and where
`TypeFetcherGenerator.generate` takes `plan.launchers()`. What stays in `plan` until the walk is
gone is the command relations for coordinates the walk owns, `TypeUnitRelation` and
`GeneratedUnits`, none of which needs a type of `emit`. In order, lightest first, the R1228 session
holding (a) to (c) after the narrowed inline list: (a) the reads `EmitPlan` passes on untouched
(routine writes, error channels and mappings, outboxes, session identity) move to where they are
used, and `servesNodes` and `entityTypes` to the emitters of the global units; (b)
`framedRoutineWrites` moves whole into the emitter of routine writes; (c)
`LauncherRelation.withChildLoads` and `childLoadsFor` go, `ChildLoadQuery.Loads` handed straight to
the child load's emitter; (d), open and hardest, `rootReads` and `projectionFlip` shrink to a set of
covered coordinates the walk subtracts, and the arms of `ProjectionCommands` and `LauncherCommands`
that exist only for coordinates the store owns are deleted without being moved. Reported as their
own: `611a85c3f`, `fd9d8dff6`, `efa14cbac` and `5b375cf30` (R1228 session), and
`ProjectionCommands.mintSplitPivots` in the sidekick's unlanded P3, taken out before it lands in
favour of an emitter writing the pivot units. R876 C's `EmitPlan.servesNodes` (`6ade888f07`) is paid
(`f13b058397`): the node fetcher asks for itself through `emit`'s `NodeFetcherQuery` and is written
by `FixedRuntimeEmitter`, among the global units never planned, and `EmitPlan` loses `servesNodes`,
the `QUERY_NODE_FETCHER` row and `keyLookups()`. Left in `plan`: the entity dispatch row, and the
unit's name in `GeneratedUnits` and `FetcherEdgeCommands`, a name and no decision.
`GraphitronSchemaClassGenerator` keeps a `servesNodes` of its own, each use owning its query
(`fact-model.adoc`, "The back half"); should the two share an answer it becomes a stored fact. Its
`2b5866b17e` took 176 lines out of `plan` and added 17. Steps (a) to (c) come after the R1228
session's three walk-dissolving nodes, on Alf's order of work as that session reports it. Dealt out
again on 2026-12-30, Alf asking that idle sessions be given what is open: steps (a) and (b) are the
sidekick's, after the path elements naming a key and a table and the inline child stepping by a
routine; step (c) stays the R1228 session's, it and the R1274 session being in the child load; (d)
goes with the R1274 session's root over participants for the multi-table root and stays open for the
rest. Steps (a) and (b) are done (`be9abe111`, the sidekick's): `EmitPlan` no longer carries the
routine writes, error channels, error mappings, outbox rows and session identity, the generator
reading each where it is used, and `RoutineWriteQuery.framed` puts a write's frame, connection and
lift beside it. The entity dispatch is written beside the fixed runtime where `EntityKeyQuery` has
an entity and is no longer planned, its tenant routing still the walk's. `GlobalCommand` has one
shape and is a record. `EmitPlan` is 106 lines smaller net. Step (c) is done (R1228 session,
2026-12-30): `LauncherRelation` no longer carries the child loads, the generate site, the fetchers
emitter, the registrations' ownership and the compile graph each reading `ChildLoadQuery` with its
own query; what remains of them in `plan` is the row skip in `LauncherCommands.produce` and
`ProjectionCommands.loadKey`, both going with the projection switch. Left: (d).

**Where it stands (2026-12-29).** Emitted from the store: root reads over one table, discriminated
and faceted roots, Query-root routine reads, the node fetcher, the order methods and their dispatch,
`INSERT`, `DELETE` and `UPDATE`, `@service` fields at the root and under an object, root routine
writes, the re-read after each of them as a child load, the fields of an object a producer hands
its records to, most batched child lists and pages, the child reads inline and single children (`5b375cf304`,
`SINGLE_RECORD` deleted), and the schema-shape classes. Still the walk's: the projection unit a
presence host calls inline, which goes with nesting, children over participants on tables of their
own, narrowed lists, pivots, a root over several tables, what "Routine writes read
only the store" and "A `Mutation` root's `@routine` is store-owned" still wait on, the fixed
runtime's planning, and the schema the generator builds for itself.

Spun off from R876 on 2026-12-01 (Alf: "We'll take the entire emitter part of R876 and extract it to a
spin off that we work on focused with a handful of sub agents."). R876's emission destination, its
critical path and its emitter branches moved here verbatim. R876 keeps the store's refactoring and
performance work, and this item adds the store facts its emitters need (Alf, 2026-12-02); a node
here waiting on R876 names it as R876's "<title>".

## The plan, as a Mikado graph

**What is left, audited against the code on 2026-12-30.** Of some 130 nodes then `open` or
`blocked`, about 13 were done, 22 done but for a named remainder, 11 blocked on something landed,
and 6 large; the statuses plainly wrong are corrected in place, each marked `audit 2026-12-30`. Read
by three readers and spot-checked, not run. Four pieces free walk code and are the critical path.
(1) "Every projection unit is the store's, and `ProjectionFlip` is gone", the R1228 session's: 4 of
some 150 units have flipped, so it goes in one step and frees some 3200 lines. (2) The three child
shapes the walk still loads, a path ending in a routine's rows, a pivot, and a child routed by a
column of its parent's row: the last readers of the launchers, `BatchedRowsFragments`,
`RootLauncherRenderer` and most of `LauncherCommands`, some 3300 lines (done 2027-01-02: all three
are the store's loads and those readers are deleted). (3) "The walk's root read arm retires": no
root in the examples reaches it, and what is left is its not-yet arms becoming throws and the arm
deleted (done 2027-01-01). (4) "Each group of gaps gets its stored defect", some 150 refusal sites
in some 25 groups: the gate on the classifier, `FieldBuilder`, `BuildContext`, `TypeBuilder`,
`GraphitronSchemaBuilder`, `GraphitronSchemaValidator` and `TenantBindingIndex`, some 16000 lines
that do not shrink by degrees and go whole with "The generator builds no schema". Off that path,
since they free no walk code: L8, L12, L13 and L15 to L17, "A connection's producer returns the
connection, and its fields read it", "An input object is read once, by a reader of its own", and the
seams. Not walk and staying, moved or reading the store: the generators of the runtime classes,
`ConnectionRuntimeClassGenerator` the largest at some 5300 lines, so the line count of `rewrite`,
`plan` and `render` is no measure of what is left. Still to be corrected in the text, found and not
edited: "A one-table root owns its query" and its multi-table sibling are blocked on the order
method, which is done; the pivot's fetcher node says no store piece exists, and `PivotQuery` and
`PivotUnitEmitter` do; "Every child read the walk still loads" names exclusions that are deleted;
routine writes are rendered by the store already, the R876 refusal codes and the flip of the leaf
being what is left.

The goal is the root. A child is a prerequisite discovered by trying; a node is `open` when it can
be worked, `blocked` on the node it names, or `done`, and a branch heading says what holds when the
branch is done. A node is a claim, a status and at most two sentences. Whoever picks a node up
researches it then, in the code and in the history of R876
(`git show 9333d10f7f^:roadmap/derived-read-cost-is-a-shape-problem.md`), and grows the graph with what
they find.

**Destination: a table-bound read is generated from the store alone, and so is a `@service`
field.** A root fetcher's query, its condition, order and page, and every `<Type>.$project`
projection unit below it are assembled by emitters that each own a jOOQ query over the store,
`multiset` for what nests, so neither the walk nor `ServiceCatalog` resolves anything for them. The
`$project` flip goes as soon as it can (Alf, 2026-11-13), and not in one pass (Alf, 2026-11-15):
whatever the store states whole flips first, piece by piece and censused as the service fields
were, unless keeping the walk working beside it costs too much. The filter conditions and the root
fetchers that call the units, `@externalField` included, flip the same way; it is also what makes
utdanningsregisteret generate again. Additive, flip, subtract; the critical path, by node title:

```text
The walk's read path is gone
└── The projection units are rendered from the store
    ├── A projection unit is emitted from the store, censused
    ├── The root query fetchers are emitted from the store
    ├── A child read inline is emitted from the store
    │   ├── An inline list is emitted from the store in its stated or chosen order (done, but for its subtract)
    │   ├── A single child is looked up by its keys
    │   └── An inline child whose path step is joined by a condition method is emitted from the store (done)
    ├── A narrowed inline list is emitted from the store (done)
    ├── An inline child whose path steps by a routine is emitted from the store
    ├── A lookup key that does not identify a row is refused (done)
    ├── A lookup whose path fans out is judged by what the path binds (done)
    ├── A child looked up by keys is loaded by the child load (done)
    ├── A node id down a path is projected from the store (done)
    ├── A node id carried back past a condition on its step answers as if the condition held
    ├── An inner nesting field's fetcher reads the store's row (done)
    ├── A path whose first hop lands on a key is loaded by the store, and a non-null nesting field off the row is never absent (done)
    ├── Every projection unit is the store's, and `ProjectionFlip` is gone (done)
    ├── A pivot is stated at its occurrence and projected inline
    ├── An order is one emitted method, called by the root's helper and by a child's query
    │   ├── A root list in its default order calls its order's method (done)
    │   ├── A child list in its default order calls its order's method (done)
    │   ├── A list's orders are a choice set with its default among them (done)
    │   ├── The root's @orderBy helper calls its choices' order methods (done)
    │   ├── A child list's choices call their order methods (done)
    │   └── A connection page calls its order's method (done)
    └── A sort key's table element infers its key at the element (R876) (done)
```

Every other branch is a supporting track: worked when it unblocks this path, or when its own cost or
a flip in flight below asks for it.

**Flips in flight.** Each place where an old and a new statement of one fact both run today, and
the node that ends it. No node adds in an area with an open subtract here unless it is that
subtract's prerequisite, and a node that adds says which line it retires.

* `ProjectionCommands` and `ProjectionUnitRenderer` beside the store-fed projection emitter, and the
  walk's condition glue beside `ConditionEmitter`. Ends at "The projection units are rendered from the store", which moves the units, the conditions and the root fetchers,
  each as soon as the store states it whole.
* A root read over several tables the store states whole rendered through the walk's polymorphic types
  (`TypeFetcherGenerator.storeMultiTableMethods`, `FetcherEdgeCommands.storeRowOf`) beside `RootReadEmitter`.
  Ends at "A root over several tables is rendered from its own query".
* The walk's untenanted acquisition reads the handed-down `ConnectionKey` in a build that accepts
  vouchers, beside the store's stated connections (Alf, 2026-11-17: the walk's untenanted arm reads the
  `ConnectionKey`). Ends when the walk's read path goes, at "`TypeFetcherGenerator` reads the store, one family of field at a time".
* The type generators rendering the emitted schema's forms while the variants carry their own. Ends
  at "The type and input generators read the emitted schema and the store".
* The `util` package's fixed classes written through the plan. Ends at "The `util` package's fixed classes are not planned".
* `FixedRuntimeEmitter` reading the store from `rewrite.generators.schema`, outside `emit`, beside the
  renderers it calls. Ends at "The fixed classes' renderers move into `emit`".
* The walk's own schema beside the emitted one capture builds. Ends at "The generator builds no schema".
* `FederationLinkComposer` rewriting the link `graphitron_federation_link` states. Ends at "The generator builds no schema".
* `OperationMemberRelation` and `DeliveryFactRelation` beside the leaf crosswalk. Ends at "Operation members and delivery are read from their relations alone".

### Every seam is read from the store on both sides `open`

A seam is one generated unit calling another by name: a registration naming its fetcher, a fetcher
calling its body, a body calling its projection unit, condition or order, a call its lift, a write
its re-read companion. Where emitted code is produced and how it reads are decisions not left to
chance, and the seams are where they meet (Alf, 2026-12-01). The seam map below found names minted
by `GeneratedUnits` only where a plan row stands behind them and by formula elsewhere, often at both
ends, and a condition's signature the only one the store states. Every seam but the fixed runtime's
has a subject the store already keys: a fetcher its field (`graphitron_fetcher`), a body its
producer occurrence, a projection unit its table-bound type (`graphitron_tabletype_session`), a
condition its occurrence and table (`graphitron_occurrence_condition_signature`), an order its
`@order` on its table. What a callee needs beside its subject is stated there too, "What a callee needs beside its subject is stated on its subject's relation".

* **A seam is named once, from its subject, the same way at both ends** `open`. Today a fetcher's
  method is `field.name()` in three emitters, `<TypeName>Type` is concatenated at both ends,
  `$project`, `<field>Call` and `<field>Lift` are literals or formulas in two paths, and one
  `@orderBy` helper name carries two signatures. Whether a seam's name is a stated relation or
  derived by one naming function in `emit` from its stated subject is settled as the work shows it
  (Alf, 2026-12-01: "I suspect you are on to something wrt seam names being a relation. This will
  become clear as we work though so we'll just keep it in mind"; 2026-12-02, after review round 1
  read the question as settled: "let's keep it open"); until it is, `fact-model.adoc`
  keeps generated class names out of the model, and either way `GeneratedUnits` and the emitters'
  `Names` interfaces go.
* **A seam's parameters follow one convention** `open`. A body takes `(dsl, env)`, `(env, dsl)`,
  `(env, dsl, x)` or `(keys, env)` by kind, each order spelled at its call site, and a body that needs
  no connection is handed `null`; one order is stated once, and a callee that needs no connection
  takes none.
* **The fixed runtime's API is spelled once, in `emit`** `open`. The methods of `ConnectionHelper`,
  `OwnedConnections`, `ErrorRouter`, `SelectionOccurrences`, `NodeIdEncoder` and `GraphitronContext`
  are string literals in about fifteen emitters, and some class names are minted three times. They
  are the emitter's vocabulary, never stated in the store (Alf, 2026-12-01: "an emitter queries for
  what it needs; no commands, no shell"): each fixed class's API is spelled once beside its renderer
  in `emit` and read by every caller, and `graphitronContext(env)`, copied into 96 generated classes,
  is the runtime's once.
* **A result column's alias is declared once** `open`. `__idx__`, `__row_present__`, the
  discriminator alias and the result-key prefix are declared on the store's side and the walk's and
  held equal by tests; a writer and its reader read one declaration, and a batched field's key
  columns stop being chosen by `case "<field>"` string labels.
* **The first seam stated this way is the order method's** `done` (audit 2026-12-30: `OrderMethodEmitter.className` and `methodName` are the one naming function, called by `OrderDispatchEmitter` and `GeneratedUnits`), on "An order is one emitted method, called by the root's helper and by a child's query". Its subject is the
  `@order` on its table, and the store's root helper and child multisets call it by the name its
  subject gives it.

### What the emitters render from is stated `open`

The store facts this item's emitters render from, each beside the subject it is a fact of, so an
emitter reads it with its own query rather than deciding it. This item adds the facts it needs
(Alf, 2026-12-02: "We're allowed to make changes to the store, so if we need a column on
graphitron_order then we add it. What R876 owns is the store refactoring and performance work
etc."), each by the modeling discipline, and an emitter's SQL stays its own (Alf, 2026-12-02: "I
consider an sql query a private thing and each emitter should have its own").

* **A table's generated path class is captured** `open`. The consumer's `GeneratorStrategy` names each
  table's path class and its path methods, so they are captured rather than spelled from a formula;
  the class's name is a nullable `path_class_fqn` on `sql_table` (Alf, 2026-12-03).
* **Whether the entity dispatch and the node fetcher are emitted is stated once** `done` (8686a36964;
  Alf, 2026-12-27, "Use the store for resolvable"). The entity dispatch is read from
  `graphitron_entity_key`, the node fetcher from a resolvable `graphitron_node` over a table, by
  `EmitPlan` and `GraphitronSchemaClassGenerator` each (a node whose id reads a column is refused, so
  every such node is served by id); the
  tenant fold's node dispatch reads `graphitron_node_served_by_id`, and `NodeType.resolvable()` is gone.
* **A read across a tenant's tables and global ones is decided in the store** `done` (audit 2026-12-30: `Query.filmHoldings` is among the multi-table roots the census has the store emit and the walk keeps no root; left, the `TENANTED` arms of `RootQuery`, out of reach). A root read
  across a tenant's tables and global ones is refused by the store already (`TENANT_READ_ACROSS_SCOPES`),
  so `RootQuery`'s `ACROSS` arm no longer arises. What is open is a root over several tables of one
  tenant: the multi-tenant example's `filmHoldings`, a union of `Film` and `Inventory`, is held back as
  `TENANTED` by `RootQuery`'s multi-table check. A `TENANT` scope is one connection by the store's own
  statement (`graphitron_occurrence_read_scope`: `ACROSS` is the case no one connection serves), so the
  read is routed by tenant; the hold-back goes with "A root over several tables is rendered from its own
  query".
* **What a callee needs beside its subject is stated on its subject's relation** `open`. Whether a
  projection unit, a condition or a body takes the session, the request's context or a table is a
  fact beside its subject, as `takes_session` and `takes_context` are on a condition: so
  `RootQuery.Emitted.projectionTakesSession` becomes a read of `graphitron_tabletype_session`, and
  the walk's `ConditionGlueCall`, which decides a condition call's `env` from `WhereFilter` and never
  passes `dsl` while the method it calls reads the stored signature, reads the stored signature too.
* **A connection's default page size is stated** `open`. The page a connection serves where the
  client asks for none, the carrier's `defaultFirstValue` or the unauthored default under
  `<maxAllowedPageSize>`, is restated from `PaginationResolver` and computed twice in
  `RootQuery.read`; with each root emitter reading its own, it is a fact several readers need, so it
  moves into the model as a relation they each read.
* **An enum's runtime value is stated by coordinate** `done`. It is stated already:
  `graphitron_enum_value.runtime_name` is the value's `@field(name:)`, else its name, and
  `EnumTypeGenerator` reads it (`EnumRuntimeNameQuery`). `EnumMappingResolver.checkEnumConstants`,
  the one reader of the walk's `EnumValueSpec.runtimeValue`, is deleted, the store refusing what it
  compared, and `EnumValueSpec`, `EnumType.values` and their derivation in `TypeBuilder` with it.
  An `@enum` reference
  (`graphitron_ast_code_reference_entry` under `enumReference`) answers another question, the Java enum a call's argument converts
  to, and goes with the call node that reads it.
* **A scalar's resolution is stated** `open`. A relation of its own beside `graphitron_scalar_class`,
  whose grain is the class a scalar's values arrive as: how the scalar is registered, by its constant
  or synthesised under its SDL name with a borrowed coercing, with the constant's own name captured on
  `code_scalar_constant`. `ScalarResolution.Resolved` and `Synthesised` and their readers go. A
  custom scalar the emitted schema holds and nothing binds, with neither `@scalarType` nor
  `@generatedScalar` and no federation scalar, becomes a defect at its declaration, which the walk
  alone refuses today (`TypeBuilder.classifyScalarType`; principles-architect, 2026-12-23).
* **A discriminated interface's type resolver is stated** `open`. It reads
  `graphitron_ast_discriminate_entry` and `graphitron_ast_discriminator_entry`.
* **The `@error` handlers are stated** `open`. No new relation: `graphitron_ast_error_handler_entry`
  and its per-kind tables state the handlers, `position` their order within a type, and
  `graphitron_error_handler_source` where they come from. `ErrorMappingsEmitter` now writes the
  mappings class from them through `ErrorMappingsQuery`, without the walk. What is left: the walk's
  refusals about a handler (a `GENERIC` one without a class, `sqlState` beside `code`) becoming
  stored defects, which the emitter still re-checks by throwing, and the deletion of
  `ErrorType.Handler` and its arms. The query strips a blank `description:` or `matches:` to none
  in one private helper; that normalized handler text belongs in a stored derived column beside
  the entry, so every reader reads one answer. Which unions and interfaces are `@error`-only is
  likewise a derived fact two readers share (the mappings query and the schema class's type
  resolvers); it moves into the model with them.
* **Which types the emitted schema publishes is stated** `done`. Graphitron's own support types,
  the types the bundled `directives.graphqls` declares, are rows of `graphitron_type` in every graph,
  but the emitted schema withholds each one no published type references, directly or through a
  support type it keeps. `graphitron_type_published` states the published set at `graphitron_type`'s
  grain, filled by the `published-types` stage right after the federation vocabulary completes
  `graphitron_type`: every type the bundled source does not declare (`graphql_type_declaration`'s
  `source_name`) at depth 0, then each type a published type's field, input field or argument names,
  stepped a depth at a time. No arm follows a membership, every support type being an input or an
  enum. `EmittedRegistry.unpublish` removes what `graphitron_type` holds and the relation does not,
  and its Java fixpoint seeded by `DirectiveSupportTypes` is gone. The scenario `published-types`
  pins `SortDirection` published a step from an authored input and the rest withheld. Nothing valid
  reaches depth 2, `SortDirection` naming nothing: the steps past it keep a schema assembling that
  references a strictly internal type, as the fixpoint did, and are pinned by R876's
  `INTERNAL_TYPE_REFERENCED` defect document rather than a scenario. Its readers are "A type's
  schema-shape class is planned from the store", R876's `INTERNAL_TYPE_REFERENCED`, which asks the
  same question, and `OneOfDirectiveSdl.usesOneOf`, whose strictly-internal skip asks it of the
  served schema (principles-architect, 2026-12-21, after an agreement probe found `graphitron_type`
  and the published set apart in every graph).
* **The types the schema leads to are the ones a result can be** `done`. A union or interface no
  field of a reached type returns is not reached and leads to none of its members, whichever of them
  are (`code-generation-triggers.adoc` § Producer; Filip, 2026-12-23).
  `graphitron_type_schema_reach_step_rule` lost its step from a member to its containers, and a
  container's members are the object types among them; the walk, `SchemaReachability`, lost its edges
  from a type to the interfaces it implements. Under a union nothing returned, the store used to reach
  a member the walk did not, and a parent-keyed `@service` on it failed the build as a generator bug;
  under such an interface both reached it and generated fetchers no request asks.
  `scenarios/container-nothing-returns` pins both. A `@nodeId` written on an interface's argument
  alone is still refused where an implementation is reached
  (`NodeIdDecodeCoverageFacts.interfaceArgumentInstructions`), until a stored defect at the written
  directive takes it over. The walk still enters every resolvable node, one no field returns in a
  graph with no federation link among them, where the store does not: that leaves unused code and no
  refusal, and goes with the walk (principles-architect, 2026-12-23).
* **Each field's wiring is stated** `open`, one family at a time with "`TypeFetcherGenerator` reads
  the store, one family of field at a time": each family's node states the wiring of its fields, the
  cases `FetcherEmitter.bind` switches on.
* **The undecided fact documents are sorted** `open`. Each document under `undecided` becomes a
  scenario or states the defect it trips over, and the folder is gone; the ones the walk refuses with
  nothing stored wait on R876's "Each rule the walk enforces is a located defect".

### The table-bound read is emitted from the store `open`

* **The walk's read path is gone** `open` (was blocked on "The projection units are rendered from the store", which is done). State on trunk 2cbb762 (2027-01-01, the R1228 session's census): `ProjectionCommand`, `Contribution`, `CallWrap`, `ProjectionUnitRenderer` and `NestedUnit` are gone (0 hits), and the walk's root read arm with its launchers (R1274's landings). What remains: `plan/ProjectionCommands` (257 lines), now only two validator mirrors over the classified model, `addressCollisions` and `siblingProjectionConflicts`, read by `GraphitronSchemaValidator`; they are refusals, so they go as stored defects with the sidekick's defect work, and the file with them. `ParentRowDemand` (35 lines) is implemented by two classified `ChildField` variants and goes with the classified model. `render/ProjectionCall` (109 lines) is store-side naming now, read by seven `emit` classes; the walk reads only its `selectionOccurrencesClass` (`SelectMethodBody`, reached from the entity dispatch, and `TypeFetcherGenerator`), so it moves into `emit` rather than going. `SelectMethodBody` (138 lines) stays with the walk's entity dispatch. Whether `NestingCoordinatesClassGenerator` and the threaded `rkPath` in `FetcherEmitter` still serve only the walk is not yet censused. Original scope: The subtract of the table-bound read: `ProjectionCommands`, `ProjectionCommand`, `Contribution`, `CallWrap`, `ProjectionUnitRenderer`, `ParentRowDemand`, the `<Anchor><Nesting>` classes and the walk's root fetchers and condition glue go.
  * **S0b. A list over no key is ordered by every sortable column** `open` (was blocked on "The walk's read path is gone"; the walk no longer emits a root or projection read, so what it waits on is a census that no list the walk still emits orders by nothing, 2027-01-01), which it follows: the last slice of "A list's orders are a choice set with its default among them". Where the
    table or a routine's result has no primary key, no unique `NOT NULL` key and no `@defaultOrder`,
    the default orders by every column whose type sorts, with a warning. S1 states that choice; the walk
    orders a keyless list by nothing, so `LIST_ORDER_UNDETERMINED` stays an error until the
    store emits every list's order, and then becomes the warning: a `feat`, with
    `sort-results.adoc`.
* **The projection units are rendered from the store** `done` (switched 2026-12-31 in `7e71271bd5`: `ProjectionEmitter.emitEvery` renders every unit from the store, and `ProjectionCommand`, `Contribution` and `ProjectionUnitRenderer` are deleted, `CallWrap` following in `5362f5a`; what the walk still holds of the read path is listed under "The walk's read path is gone"). Filed as blocked on the facts below and the
  store facts the critical path marks (R876). The flip goes
  as soon as it can, each piece when the store states it whole and the walk keeps the rest
  without much work, censused as the service fields were (Alf, 2026-11-15).
  The store-fed lift selects through `<Type>.$project`, the projection unit `ProjectionUnitRenderer`
  renders from `ProjectionCommand` rows, which `ProjectionCommands` derives from the classified
  model; so a producer whose body the store emits still projects through units the walk decides,
  and the classified model cannot go while it does. The units are read off the store instead, the
  type's fields, their columns and their nested reaches at the occurrence, each unit's query its
  own, a polymorphic field's parent-row columns among them in the order its participants are stated
  (today `ParentRowDemand.polymorphicParentRowColumns`, kept in that order by `inParticipantOrder`), with the generated selection adapters (`SelectionOccurrences`, the per-member `restrictTo`
  a polymorphic lift calls) unchanged, the unit tests pinning what each unit selects for a given
  selection before and after (Alf, 2026-11-07). A unit restricts itself to its own type's occurrences
  of the selection, taking the shared-alias field names where it is merged into a discriminated
  select, so the four call sites that restrict before calling it today (`SelectMethodBody`,
  `MultiTablePolymorphicEmitter`, `DiscriminatedTableFragments` and the store-fed `LiftEmitter`)
  stop doing so.
  One unit per table-bound type, its arms the occurrences of the chain the type's fields start: a
  nesting field's arms are its chain's deeper occurrences, inline in the anchor's unit, so
  `NestedUnit`, `CallWrap.Splice` and the `<Anchor><Nesting>` classes go. A result-key alias is the
  runtime result keys from the row's owner down to the field, as many as the occurrence lies deep
  below it, in place of the threaded `rkPath`; the flip is one pass over every arm, each fact
  below landed first, as its own store change pinned by a fact document (Alf, 2026-11-08).
  The store-fed discriminated lift (`DiscriminatedQuery`) refuses what this node decides: a participant
  on a table of its own, a field the interface declares off the shared table, a participant's field
  nesting an object and a cross-table field more than one step away, and it restricts each participant
  with no shared-alias names; those cases stay with the walk's emitters until the units are designed.
  Dropping the threaded `rkPath` changes the result-key aliases the walk's field readers read, so the
  unit keeps today's alias formula or those readers flip in the same pass.
  * **A nesting occurrence's absence is stated and projected** `done`. The rule is stated in
    `code-generation-triggers.adoc`; `graphitron_occurrence_nesting_absence` gives a nesting
    occurrence's mode and `graphitron_occurrence_absence_column` the parent-row columns whose null
    makes a member absent, and `ProjectionEmitter` projects one flag per nesting occurrence,
    censused (`7eda4ced12`, `1eb8ddd140`). The absence is decided only where the query can prove it,
    a depth at a time from the deepest nesting occurrence; a node id, an `@externalField` and a
    `@service` are unprovable members, run by nothing to decide it.
  * **The manual states the stored nesting absence** `done`, folded into the flip that changes an
    answer (Alf, 2026-12-12). No passage is wrong today: the one flipped nesting type, `CityNames`,
    holds only `@service` fields, which the walk's rule and the stored one both answer as always an
    object (`NEVER` in the census). Stating the stored rule ahead of the flip would make the manual
    false for every nesting type holding an `@externalField` or a list, and no author-facing wording
    can say which types have flipped. So each passage changes in the commit that makes its test
    re-pin: the nesting passages with "A nesting type and the units that nest it are emitted from
    the store, censused", and the row-of-nulls sentence for a `@table` child with "A child read
    inline is emitted from the store". `code-generation-triggers.adoc` § the absence rule is the
    source meanwhile.
  * **A nesting's provable members are stated once** `done` (Alf, 2026-12-12, the variant naming
    each member's proof). `graphitron_occurrence_provable_member` holds each field occurrence under a
    nesting occurrence the query can decide absent from its parent's row, and its proof: `COLUMNS`,
    its parent-row columns in `graphitron_occurrence_absence_column`, now keyed under the member
    with `nesting_coordinate` moved to the member; `NESTING`, an inner nesting field with an absence
    row of its own. `OccurrenceAbsences` writes it a depth at a time from the deepest, before each
    depth's nesting absences, the `COLUMNS` members from the staged absence columns and the
    `NESTING` members from the depth below. The mode rule reads it in an `EXISTS` and a `NOT
    EXISTS` in place of the four spellings, `ProjectionQuery` reads only the members that take part
    under each mode, and `ProjectionEmitter` renders each by its proof and decides nothing. That some
    member takes part is the mode rule's `EXISTS`, which no key can hold, so the emitter's throw
    stays as the invariant's message. Pinned by `nesting-absence.graphqls` and
    `nesting-absence-chain.graphqls`; the census's absence modes did not move.
  * **A nesting type and the units that nest it are emitted from the store, censused** `open`.
    A nesting type's fetchers read the row as the unit writes it, so they flip together with the
    unit of every parent that reaches the type, and not before. `ProjectionFlip` decides the flip
    set once and every reader takes it from the plan: a type flips when its unit is emitted, takes no
    statement connection, calls only flipped units and is reached only by store roots and flipped
    units. Landed: `NamedCity` and its `CityNames`, the first production unit from the store, with
    the store's nesting fetcher returning null where the absence flag is set and a census of every
    nesting type by reason (`4f5dafd318`, `f796731a1e`). Left, each a census reason closing:
    `UNIT_NOT_EMITTED` as the reaching units' own refusals close; `UNIT_NOT_FLIPPED`, `PresenceHost`,
    which flips with the single children of "A child read inline is emitted from the store"; and
    `INNER_NESTING`, whose flag is keyed per occurrence while an inner nesting field's fetcher is
    one per definition, open for Alf and Filip. Before a flip that changes an answer, the verdict
    checks that the walk's readers inside a flipped unit read each column as the store projects it.
    Column fields read by slot are R1232's. Subtract, once the census is empty, `nestingBody`,
    `NestedUnit`, `CallWrap.Splice`, `compareNestedFieldsShape` and the `<Anchor><Nesting>` minting;
    `presenceCheck`, `Presence`'s probes and `PresenceProbes` serve the single child too and go with
    it. The first flip that changes an answer re-pins `TableChildNullContractExecutionTest` and
    changes `map-types-to-tables.adoc` § "When a single object resolves to `null`",
    `externalField.adoc`, `migrating-from-legacy.adoc` and `splitQuery.adoc`.
  * **Which units the store emits is a stored verdict, and a construct under a unit it holds back is a deferral** `withdrawn` (Alf, 2026-12-27). `ProjectionFlip`'s verdict exists only so the walk's projection and the store's can render side by side, the generator choosing per unit; storing it would invest in scaffolding that "The walk's read path is gone" deletes. Alf, on reading what storing it would take (a stored root-read verdict, a relation of the emitter's refusals by arm, a stepped hold closure): "For meg virker det veldig rart at vi bruker så mye energi på denne flippen. Hva hindrer oss fra å ta alle projections i samme sleng?" The effort goes to the store emitter's missing capabilities instead, the nodes under "A child read inline is emitted from the store", "A narrowed inline list is emitted from the store", the pivot and a node id down a path, until the census of the emitter's refusals is empty and `ProjectionFlip` is deleted. The choice stays in `ProjectionFlip`'s code until then. A `@construct` under a unit it holds back keeps throwing as a model bug in `requireEveryConstructEmitted` for the transition; the guard goes with `ProjectionFlip`, not by a stored deferral.
  * **ProjectionFlip admits a unit reached through the node fetcher, `_entities`, a connection and a payload lift** `withdrawn` (Alf, 2026-12-27),
    on the same reasoning as "Which units the store emits is a stored verdict, and a construct under a unit it holds back is a deferral": admitting reaches one by one teaches `ProjectionFlip`, which goes, what the rendering nodes make true anyway.
    What stays is the rendering: "Whether the entity dispatch and the node fetcher are emitted is stated once", R876's "Query.node and _entities resolve apart",
    "A connection's producer returns the connection, and its fields read it", "A connection-typed field's fetcher is emitted from the store, on its stated connection",
    L6, L17 and "A batched child's fetcher is emitted from the store, on its stated connection", each a node of its own, and once every reach renders from the store there is no reach left to admit.
    The census below stays as the record of what Opptak's `@construct` waits on.
    `ProjectionFlip.of` strikes a unit unless every reach is the store's, and `reachedByStore`
    (`ProjectionFlip.java`, ~255-264) counts only a `RootQuery.Emitted` root that
    `RootReadEmitter.renders`, returning the type and taking no session, or a child read inline by a
    flipped unit. Filed on Alf's ruling of 2026-12-12 from R1232's census of Opptak (FS main
    `946fc4aa20`, graphitron `0bb92a3d4b`): of `Sak`'s 38 reaches only `Query.sakerV2` counts, the
    rest being 33 payload `@splitQuery` fields under `@service` mutations,
    `Query.sakerV2.edges.node` and `.nodes`, `Query.opptakNode` and `_entities`, and `Merknad` is
    reached the same way, so `@construct` in Opptak waits on the nodes rendering those reaches:
    the node fetcher on the first, `_entities` on R876's, a connection's `edges.node` and `nodes`
    on the two connection nodes, a payload lift on L6, L17 and the batched child's fetcher.
  * **A projection unit is emitted from the store, censused** `open`. A `ProjectionQuery` and a
    `ProjectionEmitter`, additive and uncalled, render a type's unit from `graphitron_occurrence_column`,
    `graphitron_occurrence_node_id`, each occurrence's path and, for a scalar down a path, its join
    path's steps, with a census beside the condition census whose reasons are the facts below not yet
    landed, each closing as its fact lands. Landed: the query, the emitter rendering columns, node id
    keys and non-null nesting fields inline, the census over the example and
    `scenarios/projection-unit` run against PostgreSQL; utdanningsregisteret's shape is
    `scenarios/node-nesting-field-named-like-a-range`, its refusal pinned until its expressions are
    stated. A scalar's column down a path is a correlated subselect over its steps'
    column pairs, capped at one row, named by today's result-key formula with its owner stamped from
    the declaring type, so a discriminated participant writes an interface's field under the
    interface's name and a lift can pass no shared fields. A step a condition method joins or filters
    renders since
    "An inline child whose path step is joined by a condition method is emitted from the store".
    Left (`SCALAR_PATH`): a path stepping by a routine, and a node id down a path, which is
    "A node id down a path is projected from the store". A child read inline is its own
    node below. A child producer's parent columns are projected off its lift, stated under a row
    graphitron selected as under a record.
    `ProjectionQuery` decides a field's alias owner itself, the declaring interface where a
    discriminating participant recognises the type; a stored owner per field occurrence is read
    instead. Its readers move together: the alias, `ProjectionQuery`'s `participantOwned` (whether
    the participant owns the name, which decides the row gate a participant's `$project` ANDs into
    the correlated reads it owns), and the fold's restriction, which reads
    `graphitron_interface_shared_field` today; the walk's twins are `AliasOwner.ownedBy` and
    `LauncherCommands.selectionRestriction`. Aliasing a nesting arm's leaves from the row's owner down
    makes a participant-declared nesting field's leaves participant-owned, so they take the gate with
    no new mechanism, and the nesting names in the restriction's shared set go. Until then a read
    under a participant's nesting field runs for every row of the fold, a known cost the manual's
    `@discriminate` page names. An `@externalField` is rendered from the store: the emitter reads
    `graphitron_occurrence_expression` for the table its method takes and
    `graphitron_occurrence_call_method` under its call for the method, and calls the method on the
    unit's row under today's result-key formula, beneath a nullable nesting field too, where the
    expression is an unprovable member of the nesting's absence.
  * **A child read inline is emitted from the store** `done` (2026-12-29, `5b375cf30`), its three prerequisites done ("An inline list is emitted from the store in its stated or chosen order", "A single child is looked up by its keys" and "An inline child whose path step is joined by a condition method is emitted from the store"). A
    `NESTED` occurrence read down a path rather than off its parent's row, a table-bound type joined
    or listed, or a plain type over a routine's rows, is rendered by `ProjectionEmitter` as a single
    join or a list multiset over the rows its path reaches, calling the child type's own unit where
    it has one; the census's `INLINE_CHILD` line closes with it. The list multiset is its child's,
    "An inline list is emitted from the store in its stated or chosen order". A non-null
    single child is the single join, rendered as the readers read one today, a multiset of the child's
    unit with `.limit(1)` under its result key; the flip of the readers replaces it with a plain
    correlated row, which a single child's identifying lookup keys or its to-one path make exact. A
    nullable one is read the same way, null exactly where its read finds no row (Alf, 2026-11-15).
    That flip changes `map-types-to-tables.adoc` § "When a single object resolves to `null`" in the
    same commit as `TableChildNullContractExecutionTest`'s re-pin: today the passage gives a `@table`
    child whose columns are all null the walk's null, so its sentence splits from the nesting case,
    which flips separately. The batched single child (`@splitQuery`, and a discriminated one) flips
    in the same commit, R1274 taking it there, so a split field keeps answering as its inline form and
    consumers meet the change once (Alf, 2026-12-24, R1274's ruling AJ, which supersedes AI): the
    stated rule is the contract, the walk's "holds nothing" null is never ported to the store, and the
    commit deletes `scatterSingleByIdx`, `ChainPresence`, `presenceOf` and `PresenceProbes` with the
    walk's inline presence check. FS meets it in hendelseslogg's `foer`/`etter`, 180 of the 184 FS
    fields whose answer changes: its view emits a `FOER` row of nulls for an event with no
    before-values, so FS emits that row only when it has values before taking the flip, and the
    flip's release note names the change. R1274's last landing waits on it.
    Taken up 2026-12-29. Both halves are already the store's: `ProjectionEmitter.singleRow` renders the
    inline single child, null exactly where its read finds no row, and `ChildLoadQuery`'s `Shape.SINGLE`
    loads a handed single; what holds the batched single off a selected row back is the `SINGLE_RECORD`
    arm of the read-kind exclusion, and what answers differently is the walk's presence collapse on its
    single-child readers. The flip deletes those; no new relation is owed. Ruled (Alf, 2026-12-29, on five
    forks): (1) "Bestemmelsen fra 12.12 om at nesting endres med egen flip er ikke viktig. Det viktige er
    at vi får flippet på en god og forsvarlig måte. Dersom det er lettere å ta nesting i samme flip så bør
    vi gjøre det." `PresenceProbes` and `presenceCheck` serve the walk's nesting splice too, whose probe
    reads a reference member as a row holding nothing, so they stay only if the nesting answers stay
    consistent without them; (2) "ok": `scatterSingleByIdx` stays for the batched pivot, the three pivot
    splits taking an exclusion of their own until a store pivot load; (3) "ok": `PresenceHost` flips with
    the nesting types, not by teaching `ProjectionFlip`, read with (1); (4) "ja": what changes no answer
    lands first, the non-null `@splitQuery` single children loaded from the store (the `SINGLE_RECORD`
    arm narrowed to nullable fields) and the single child under a `@table` interface moved to the load,
    so the flip commit switches and deletes; (5) "walken er feil, vi ønsker ideelt sett en feil på
    byggetidspunkt men feil på kjøretidspunkt er bedre enn feil svar": a single child whose read reaches
    more than one row is a run-time error, inline and batched alike, never the first row, and a build-time
    refusal of a single child down a path neither to-one nor narrowed by identifying keys is the goal.
    Landed 2026-12-29, answer-neutral, per (4): the `SINGLE_RECORD` exclusion holds back only a nullable
    field (`graphitron_field.non_null`) and skips a discriminated participant, a new `PIVOT` exclusion
    keeps the pivot splits with the walk, so non-null `@splitQuery` singles and the inline single child
    under a discriminated `@table` interface load from the store, `buildTableInterfaceFieldFetcher` and
    its two helpers deleted (`scenarios/single-child-read-admission`, `SingleChildLoadExecutionTest`).
    `Film.soleInventory` in the sakila example is a to-many single pinning the run-time error; it moves
    to a `defects/` pair when the build-time refusal lands. Owed before the flip, from the handover
    read: the classified refusal of a filter on the discriminated single child
    (`validateConditionEmitImplemented`, `ConditionCommands`) explains itself by the deleted fetcher
    and may refuse what the store load folds; an execution test decides between deleting it and a
    stored defect, its leftovers going either way; `splitQuery.adoc` states that a single child
    reaching two rows is an error, never the first row; the redundant-split lint names the single case.
    Landed 2026-12-29: the store's load folds the filter, so the classified refusal is deleted, pinned by
    `GraphQLQueryTest`'s filtered `filmContent` fields and `single-child-read-admission`; the prose and
    the lint are aligned. The flip's nesting, read with (1) and (3): the walk's nesting probe for a single
    reference member asks whether the target row exists, so a walk-rendered nesting and the child it
    nests answer one rule, "finds no row", stated once on the page; `presenceOf` and
    `Presence.targetColumnLeaves` go, while `PresenceProbes`, `presenceCheck` and the splice's probe stay
    for the walk's other nesting until the census empties (not with this commit, as AJ's list had it).
    `PresenceHost`'s nesting types are expected to flip by themselves once its single-child readers are
    the store's, `ProjectionFlip` taught nothing; if they do not, that is a finding.
    Landed 2026-12-29 as `feat!` (`5b375cf30`): a nullable single child, inline or split, is null
    exactly where its read finds no row; the inline multiset reads two rows and a second fails the field
    with `TooManyRowsException`, as the batched load does; the walk's nesting probe for a single
    reference asks whether the row exists; the `SINGLE_RECORD` exclusion is deleted, eleven nullable
    splits loading from the store; `presenceOf`, `ChainPresence`, `presenceCollapse`,
    `Presence.targetColumnLeaves` and the multiset's presence slots go, net 294 lines of main source.
    `TableChildNullContractExecutionTest`, `SameRowTableChildExecutionTest`, `RepeatedTablePathExecutionTest`
    and the four manual pages re-pin by the stated rule; `roadmap/changelog.md` names FS's `foer`/`etter`
    and sis `Karakter.navnAlleSprak`. Finding: `PresenceHost` did not flip; `ProjectionFlip` holds it
    `InlineChildHeld` because its inline callees `PresenceDetail` and `PresenceDetailNode` are held
    `NestsNothing`, no longer for presence, so its nesting types stay `UNIT_NOT_FLIPPED` and go with
    the nesting node. The narrowed single child `Film.inlineBundle.languageFiltered` is the narrowed
    list node's, as ruled 2026-12-27.
  * **A single child with a null key costs no statement** `open` (filed 2026-12-29). The walk answered
    a split single child null before dispatching where its foreign key was null; the store's load
    batches the null key, which matches nothing, so the answer holds but a batch whose keys are all
    null runs one statement (`GraphQLQueryTest.splitTableField_singleCardinality_nullFk_resolvesToNull`
    pins two). The load's frame skips a null key where the first hop joins on column pairs.
  * **A single child down a path that can reach two rows is refused at build** `open` (filed on Alf's
    ruling, 2026-12-29: "vi ønsker ideelt sett en feil på byggetidspunkt"). Today such a child fails at
    run time when a parent reaches two rows. The store refuses a single child whose path is neither
    to-one nor narrowed by identifying lookup keys, and `Film.soleInventory` and
    `Film.soleInventoryInline` in the sakila example move to a `defects/` pair with their execution
    tests. R1110 (`single-field-over-to-many-path-returns-arbitrary-row`, In Progress) plans the same
    refusal, `SINGLE_VALUE_PATH_TO_MANY`, with a reviewed plan and rulings, and it is R1110 that builds
    it: its rule also accepts a field whose author wrote a `@condition`, by ruling, which this text
    does not, and R1110's rule stands. What this node adds to it is the two sakila fields moving to a
    defect pair. Found planned twice by the 2026-12-31 staleness audit.
  * **A projection's SQL names read like the schema** `blocked`, on "The projection units are rendered
    from the store", with whose readers' flip it lands; off the critical path. The generated
    SQL is to be easy to read; a hashed name is hostile to that (Alf, 2026-11-13). Today an aliased
    term is named `__rk_`, an owner, and the response keys from its row's owner down to it, so a deep
    selection under long client aliases passes Postgres's 63 bytes and is truncated, two such names
    able to meet. Instead the generator names each aliased occurrence of a unit from the store by its
    field names below the row's owner (`languageName`, `facts_languageName`), with no prefix, checking
    at generation time against the unit's other names, its table's columns and the length limit, and
    adjusting a name readably where one would clash; a second selection of a field under another
    response key takes a suffix by its position in the selection set, which writer and reader compute
    alike, and a nesting field selected twice merges, the consistent-argument check failing where the
    arguments beneath differ. The unit and the readers keep today's names until the readers move,
    so this lands with them, backwards compatible until then (Alf, 2026-11-13). The table aliases an
    inline list's multiset declares extend its row's own alias by each step's position, so a list
    nested in its own type never shadows its correlation; they lengthen with depth and are named
    here too.
  * **An inline list is emitted from the store in its stated or chosen order** `done`, but for its
    subtract, which waits on the flip: `ProjectionEmitter.multiset` renders the correlated multiset in its
    default order or a run-time switch over the choices, in the client's direction. The text below is the
    plan it landed by. The walk
    resolves an `@orderBy` argument on a list read inside its parent's statement and cannot lower it
    onto the multiset: `LauncherCommands.requireResolvedOrderingsAreLowered` throws a generator bug
    for it, so the store states the choices and refuses the shape with the deferral
    `ORDER_CHOICE_ON_INLINE_LIST`. The walk takes no fix for it, and nothing in `emit/` renders an
    inline list or reads an order yet, so the two land together. A `CHOICE` row of
    `graphitron_occurrence_order` names the argument occurrence that picks it, so a reader does not
    trace the argument to its sort enum again. `ProjectionEmitter` renders a `NESTED` list as a
    correlated multiset over the rows its path reaches, in its `DEFAULT` order's sort keys or, where
    an `@orderBy` argument offers a choice, a run-time switch on its value over the `CHOICE` rows'
    keys in the client's direction. It reads every sort key of an order whatever its basis, so the
    row key completion lands with no change here. The walk's units are what run until the flip, so
    the deferral, its `defect_type` row and the multiset half of
    `requireResolvedOrderingsAreLowered` go when the store's units replace them, and
    `defects/inline-list-choice` pins the choice until then; closes before the flip.
  * **A single child is looked up by its keys** `done` (`eb8f952cb3`), the flip itself being "A child read
    inline is emitted from the store".
    A `@lookupKey` on a field of a table-bound type returning one table-bound object is read as the
    one row its keys match (Alf, 2026-11-15). The store's deferral is gone; keys covering no
    identifying key of the table are `LOOKUP_KEY_NOT_IDENTIFYING`, and the walk refuses the shape
    itself until the flip. A child looked up by column keys is rendered, null where its keys match no
    row; what is left is a key on an input object's field, refused with the node id keys at
    `ProjectionQuery.singles`, and a node id key, the child's
    own node's decoded through `NodeIdDecodeEmitter` from the projection query's own read, one
    carried back from another table's node read from `graphitron_occurrence_node_id_carried`;
    closes before the flip. Ruled 2026-12-28 (Alf: "Ja, det virker lurt"), after the principles
    architect: where each lookup key position lands, the reading table's own column or one
    `graphitron_occurrence_node_id_carried` carries back, and the node and key column a node id decodes
    from, is a relation the lookup keys' stage writes, read by `RootQuery` and the single child each
    with a query of its own, so neither decides own or carried; a node id named for an interface or a
    union renders on the single child as at the root. What the single child does not render when it
    closes is a stored defect, not handed to the walk. Landed 2026-12-28: `graphitron_occurrence_lookup_key_landing`,
    one row per key position, states the reading table's column a key value lands on, own or carried, and the node a
    node id decodes from; `RootQuery.lookups` and the read-order rule's `LOOKUP_KEY_NOT_IDENTIFYING` arm read it,
    `lookupDecodes` going, the sakila output byte-identical; the single child renders a key on an input object's field,
    its own node's id and one carried back, an id named for a union or interface gated by membership as at the root,
    through `NodeIdDecodeEmitter` and the stored conversions, pinned by `defects/single-child-lookup-key` and
    `SingleChildLookupKeyExecutionTest`; `LOOKUP_KEY_NODE_ID_FIELD_UNSUPPORTED` narrows to lists below the root, a child
    list still not decoding an id inside an input object. The document sits in `defects/` because the walk refuses a
    looked-up single child at classification until the flip. No shape is left to defer.
  * **A list-typed lookup key on a field returning one object is refused** `open` (filed 2026-12-28). The store states
    no defect and a landing row for `cityByIds(id: [ID!]! @nodeId(typeName: "City")): City`,
    `cityByIdList(city_id: [Int!]!): City` and `cityByKeys(key: [CityKey!]!): City`, measured with a throwaway
    document; a root renders a list key as a keyed list, and a single object has no such shape, so the store refuses it
    at the argument.
  * **An inline child whose path step is joined by a condition method is emitted from the store** `done`.
    Each step now carries the method the store states for it, and `ProjectionEmitter.on` renders a
    step's correlation or `ON` condition, its column pairs, its method called with the two tables, or
    both, for the scalar subselect, the list multiset and the single row alike; the census's four
    condition-hop `INLINE_CHILD` refusals and two of its three `SCALAR_PATH` ones closed, and
    `SplitFilterParent` is emitted, no unit flipping with it. Before it, `ProjectionEmitter.landing` found no table where a step is not `pairsOnly`, one a condition
    method joins or filters beside its column pairs (`step.conditioned()`), so `inlineReason`
    refuses such a child, single or list, as `INLINE_CHILD` (`ProjectionEmitter.java`, ~364-378); no
    node named it, the "Left" of `SCALAR_PATH` under "A projection unit is emitted from the store, censused" being the same hop under a scalar.
    Filed on Alf's ruling of 2026-12-12 from R1232's census of Opptak (FS main `946fc4aa20`,
    graphitron `0bb92a3d4b`), which finds it on `Sak.soker`, `Sak.gjeldendeGskVedtak`,
    `Sak.merknaderPaSoknaden`, `Sak.vgsDokumenter` and `Merknad.uRegOrganisasjon`, holding back
    those units and units downstream such as `GskVedtak` and `Soker`, and with them `@construct`
    in Opptak.
  * **A join path step states one method, and a tie between equal candidates is refused** `open`
    (filed on Alf's ruling, 2026-12-27, from the architect's read of the condition step). A supporting
    node: `graphitron_join_path_step_method`'s comment says one row per step, but its primary key takes
    the method's four columns, and its writer (`Steps.java`, ~868-898) inserts every candidate whose
    exactness matches the best on both tables, raising `CONDITION_OVERLOAD_TIE` only where one candidate
    is exact on the from table and another on the to table. Two candidates of equal rank, the same class
    on two classpath entries say, write two rows, and each reader (`ConditionQuery`, `RootQuery`,
    `LiftQuery`, `ProjectionQuery`) assumes or guards it on its own, `ProjectionQuery` by throwing a model
    bug. The relation keys at the step's grain, (`graph_name`, `coordinate`, `target_type`, `position`),
    the writer raises `CONDITION_OVERLOAD_TIE` for equal-rank candidates too, and the readers' guards go.
  * **A sort key's path naming no key is a defect, not a generator bug** `done` (`d13b9bba0`).
    Before it, `films: [Film!]! @defaultOrder(fields: [{name: "name", path: [{key:
    "no_such_fkey"}]}])` drew no stored defect and stopped the build with "Graphitron generator bug
    (root order)" from `RootQuery.read` (run on `73883ede5`). A sort path element naming no key and
    no table that exists, or neither, is `ELEMENT_UNRESOLVED` at the element, at any place in the
    path and in an `@order` as in a `@defaultOrder`; a path of no elements is `REFERENCE_PATH_EMPTY`
    at the `fields` element. Pinned by `defects/sort-key-path-names-nothing`.
  * **A path element naming a key and a table that disagree is a defect** `done` (`fef2ed1a6`, the
    sidekick's). Ruled by Alf on 2026-12-29: "4. Avvis", and bounded the same day: "For stielement
    hvor det oppgis en PK så er kravet at kolonnene i PK finnes i tabellen (eller rutineresultatet)
    vi går fra OG i tabellen vi går til. Tabellen som oppgitt PK passer til trenger altså ikke
    matche tabellene på begge sider, det hadde vært unyttig." A path element that names a key and a
    table holds to both. A name nothing answers is `ELEMENT_UNRESOLVED` whatever stands beside it
    (`graphitron_path_element_unresolved`), and a foreign key leading elsewhere than the named table
    is `NO_ROUTE_FROM_DEPARTURE` with where it leads in the detail. Sort key paths are judged alike.
    A primary key named in an element joins two tables by its columns: it lands on the element's
    table, or as a field path's last element on the table of the field's type; elsewhere the table
    has to be written. Joining a row to itself stays a path of one element on a single-valued field
    of a table-bound type. A table named beside a key also settles a key name two tables share. Run
    against the database inline, split, through a second step, out of a routine's result and in a
    filter (`PrimaryKeyPathExecutionTest`). `ReferencePathFanout` no longer reports duplicates where
    a routine's result is left by a primary key, the result having no key to judge by. Nothing was
    added to `plan`. Left, each read out of the code and not run, and each gone when the walk reads
    its steps from the store: the walk still looks keys up by name, so where two schemas hold one
    primary key name, or an unqualified `table:` is in two schemas, the store accepts the path where
    only one fits and the walk stops the build, the key or the table then wanting its schema
    written; a name that is both a foreign key touching the path's table and a primary key, with
    `table:` where only the primary key leads, may send the walk another way than the store, or stop
    the build with an internal error where the foreign key joins two other tables. Not looked into:
    a `@discriminator(reference:)` giving both key and table.
  * **An order is one emitted method, called by the root's helper and by a child's query** `done` (audit 2026-12-30: its six children are done and `OrderMethodEmitter` is called by `RootReadEmitter` and `ProjectionEmitter`; `SortKeyFragments`, `OrderByFragments` and `OrderingBlock` are the walk's alone and go with it).
    It lands ahead of the root emitters' own queries, which call it. Each `@order` and
    `@defaultOrder` the store states becomes one generated `public static` method over its target table,
    hosted on a per-table `<Table>Orders` unit, returning its sort fields and the cursor fields that read
    the same values back as one typed result, so an order's fields, path joins, collation, null
    placement, direction and key tiebreak are written once; a root's `@orderBy` helper arms, its fixed
    order, its connection page and a child's multiset or correlated subquery call it rather than each
    rendering the keys again (Alf, 2026-11-27: "strictly better", ahead of the facets and multi-table
    pieces, so they call it from the start). A spike, not kept, settled the seams over 14 cases against PostgreSQL. jOOQ renders a foreign key path on an aliased table as its own
    join, `LEFT` where the key is nullable, in a root's SELECT, inside a child's multiset and in a
    correlated scalar subquery, across two hops, a self-join, and at the end of another table's path, a
    generated `FilmPath` being a `Film`. jOOQ 3.20's `seek` reads the method's sort fields directly,
    `NULLS LAST`, a `NULL` cursor value, collation and mixed directions included, in the same query's
    `WHERE`, so a root needs no derived table and no seek predicate of its own. A direction the request
    chooses is a `SortOrder` parameter and an author's fixed directions the overload without one;
    overloads by the generated table class make a call on the wrong table fail to compile. The method
    owns the keys; the root owns its FROM, condition, page size, the cursor's encoding (values in sort
    order, so no `__sk_<n>` alias or key numbering) and the seek; the child owns its alias, its
    correlation and its multiset or subquery. A path that is no foreign key is tried first as a
    synthetic path: a generated `<Table>Path` takes a table and a `ForeignKey`, and one built over the
    written column pairs, or onto a routine's result table, gives the same join and the same method as
    a real key; where that does not hold, the method takes the joined table as an overload argument,
    the scalar subquery costing a probe per sorted row at a root. It retires the second and third
    renderings of a key: `OrderKeys`' sort terms and path value, `ProjectionEmitter.sortTerms` and its
    key `pathColumn`, `OrderByHelperEmitter`'s per-arm terms and the derived keys' numbering, and with
    the walk's units `SortKeyFragments`, `OrderByFragments` and the emitted `<field>SortKey<n>` methods.
    FS main writes no `path:` order (0 of 52 `@order` and 77 `@defaultOrder`), so the synthetic path
    serves sakila and later schemas, not a migration.
    Every order is typed from its keys to its seek, interface and union connections included (Alf,
    2026-11-27: "Option A should cover everything"): a chosen order is one generated arm per sort enum
    value calling its order's method, the page step decoding the cursor into `Field<T1>..<Tn>` and
    seeking with jOOQ's typed `seek`; a connection over several tables projects each participant's
    order method into typed slot columns and orders and seeks over the slots by the same types, the
    wrapped form the spike walked. Every key is a column, of the table or where a path lands, since
    `@order` takes no `method:` key (Alf, 2026-11-27), so each position's type is its column's, and
    `ORDER_POSITIONS_DISAGREE` already refuses participants whose keys differ in count or, at a
    position, in SQL or bound Java type.
    * **A root list in its default order calls its order's method** `done`. Each stored order is
      written on its table's `<Table>Orders` unit beside one `Ordered` carrier, and a root list with
      no choice and no page calls it (`be9ff60048`..`fae49fe521`).
    * **A child list in its default order calls its order's method** `done` (`422ea62176`), with the
      choices below: `ProjectionQuery` names an order by kind, choice and table, and every order
      method has the directed overload.
    * **A list's orders are a choice set with its default among them** `done`, its slices below
      landed; S0b follows the walk and stands under "The walk's read path is gone". The store states them as "The order model" below has it, and `graphitron_order`,
      `graphitron_occurrence_order` and their six children go.
      * **S0. An order the model cannot state is refused** `done`. A nullable sort field
        (`ORDER_INPUT_SHAPE`), a default on the sort field (`ORDER_SORT_FIELD_DEFAULT`) and a
        `@defaultOrder` beside an argument default value (`ORDER_DEFAULTS_DISAGREE`) are defects at
        their written positions (`ac81ab02ec`).
      * **S0a. A field with two `@orderBy` arguments is refused** `done` (`f2cc0a6e54`).
        `ORDER_ARGUMENT_REPEATED` at the second argument, with a minimal-pair fact document and
        `orderBy.adoc`.
      * **S0c. `@orderBy` is refused on every write** `done` (`a6afd862c7`). `READ_SURFACE_ON_WRITE`
        refuses it on a DML write as on a `@routine` write.
      * **S1. The ordering relations are written beside the old** `done` (`904b273fad`).
        `graphitron_occurrence_ordering`, `graphitron_occurrence_ordering_choice` and the choice's
        per-table children, keyed on the binding table, for reads only, claimed by fact documents.
      * **The routine write's input position has a relation of its own** `done` (`508eeb066b`,
        `05ca94ed12`). The input order a write reads its rows in (`WRITE_SHAPE`, `LOOKUP_KEY`) is no
        list's order; `graphitron_occurrence_input_order` states it, and the old order relations
        state no order for a plural routine write.
      * **How a mutation's result list is ordered** `done` (`d18de58d3a`). A plural mutation answers
        in the order of its input; a plural `@routine` write returning a table states the order its
        result keeps with `@defaultOrder` over the result's own columns; any other write answers in
        the order it hands its rows back, and `@defaultOrder` there is `DEFAULT_ORDER_ON_MUTATION`.
        `defaultOrder.adoc` § On a plural mutation backed by a routine states it.
      * **S2. Every choice follows the request's direction** `done` (`ade5101130`). A descending
        request turns each key from its written direction, `NULL`s kept last, in the store's and
        the walk's helpers. The walk's `uniformAsc` on `OrderBySpec.Fixed` and
        `PolymorphicOrdering.SlotOrder` is now read by nothing and goes with the walk's read path.
      * **S3. The readers move to the ordering relations, one at a time** `done` (`0c765638ed`,
        `bac3fa624c`, `9d2dd7364a`, `3688c9b30f`, `02e55fc29f`). `OrderMethodQuery`, `RootQuery`,
        `ProjectionQuery`, `RoutineWriteQuery` and the ordering defect rules read the occurrence
        ordering relations; outside their own writers nothing reads `graphitron_order`,
        `graphitron_occurrence_order` or the `graphitron_order_sort_key` family.
      * **S4. The old order relations are deleted** `done`. `graphitron_order`,
        `graphitron_occurrence_order`, `graphitron_order_index`, `graphitron_order_sort_key` and its
        `_hop`, `_landing` and `_column`, and `graphitron_order_completion` are gone with their rules,
        their grains and their gate rows; each fact document's claim on one is restated on the
        occurrence ordering relation stating the same fact, at its grain. `graphitron_order_input`
        stays, the ordering rules reading it.
    * **The root's `@orderBy` helper calls its choices' order methods** `done` (`923283c53e`, by R1274's
      landing 7f, taken 2026-12-18): roots', child lists' and child pages' choices, a root's connection
      page included, are one dispatch over the stored facts, `OrderDispatchQuery` and
      `OrderDispatchEmitter`, and `OrderByHelperEmitter` and `OrderKeys` are deleted. Each choice is one call with the request's direction, and the default's call answers when the
      client gives none.
    * **A child list's choices call their order methods** `done` (`422ea62176`). The arm runs only in
      `ProjectionEmitterExecutionTest` while `ORDER_CHOICE_ON_INLINE_LIST` refuses `@orderBy` on an
      inline list.
    * **A connection page calls its order's method** `done` (`331f20ea6c`) for a root in its default
      order: every `Ordered` carrier is an `Ordered.Page`, paging and seeking typed inside it, and
      cursors are unchanged. A root under `@orderBy` keeps today's helper until the helper node
      dispatches to the carriers' pages.
    * **A connection page selects an own column under its own name** `done` (`bad6e8660`). A regression of the
      node above, reported by a subgraph (Alf, 2026-12-16): the carrier put every sort field under
      `__cursor_<i>`, so a jOOQ computed column, which ORDER BY names bare and the select list must
      alias by its own name, failed on PostgreSQL in its default order while the `@orderBy` path,
      which keeps a plain column bare through `OrderKeys.cursorColumn`, worked. Ruled (Alf,
      2026-12-16), after the architect: the order method decides at emission, from the store's key,
      that a key on the table's own column is its cursor column bare and a path key is aliased, and
      hands the carrier its cursor columns; the `@orderBy` helper's move onto the order methods, which
      lets `OrderKeys` go, stays with the helper node.
    * **Execution tests are consumers of the shared database** `done` (`a816c37ed` and the two
      before it), taken up beside this node because its probe raced a writer. Ruled (Alf,
      2026-12-16): tests do not own the database and assume concurrent writers; a test may commit
      only rows it created; all tests run against the one database; a tenant is a connection, not a
      database. Open: `TenantFanOutExecutionTest` and `TenantDivinedRoutingExecutionTest` still
      create databases, since they read rows that differ per tenant through SQL with no tenant
      predicate; converting them needs per-connection row visibility in the fixture (row-level
      security keyed to a connection setting, say), after which the tenant-database helpers go and
      `SakilaDatabaseGuardTest` can refuse `CREATE DATABASE`.
    * **`@orderBy` on an inline list is accepted** `blocked`, on "The projection units are rendered
      from the store". The store's inline list applies a client's choice; the walk's multiset
      renders no order for one, so `ORDER_CHOICE_ON_INLINE_LIST` holds until no inline list is the
      walk's, then goes with its `orderBy.adoc` line: a `feat`.
  * **A path key joins through the generated path class** `blocked`, on "A table's generated path class is captured". An order method reads a key down
    a path as a correlated scalar subquery over its hops, a probe per sorted row at a root. jOOQ
    renders the same key as a join when it is read off the generated path class
    (`new LanguagePath(film, Keys.FILM_ORIGINAL_LANGUAGE_ID_FKEY, null).NAME`), which the spike showed
    in a root, a multiset and a scalar subquery. The class's name is the consumer's
    `GeneratorStrategy`'s, so it is captured, not spelled from a formula. The swap stays inside the order method, its signature over the generated table class
    unchanged, so no caller changes with it. FS main writes no `path:` order, so it serves sakila
    and later schemas.
  * **A table-only step in a sort key's path infers its key** `done` (`3688c9b30f`, `b6bd14bb59`). A
    table-only step in a sort key's path infers its key as a join path's does, and a function's result
    can match the given table on its primary key columns. Today an element naming a table and no key
    (`path: [{table: "language"}]`) states no hop and no refusal, for a table's read and a routine
    read's alike, so the root read holds the read back as `SORT_KEY_NOT_A_COLUMN`; and the three
    path-key rules skip an order read off a function's result, deferring to
    `ROUTINE_WRITE_PLURAL_ORDER_NOT_A_COLUMN`, which fires on a routine read's default order too and
    on no `@orderBy` choice. The join path's inference is not a relation to read: it is arms of
    `graphitron_join_path_step`'s rule over claim elements, walked per need by `Steps`, which raises
    `NO_ROUTE_FROM_DEPARTURE` and `ROUTE_AMBIGUOUS`. A hop the order states is a foreign key's
    (`graphitron_order_sort_key_hop` references `sql_referential_constraint`, and `RootQuery.Hop`
    and `LauncherCommands.hopOf` join on it), so a primary-key match out of a function's result has
    no row to be stated in and no join the root read renders. Closing it: the inference as an
    element-level relation both paths read, a hop supertype with a key subtype and a matched-key one,
    the root read joining a matched hop by its column pairs, and the skips and
    `ROUTINE_WRITE_PLURAL_ORDER_NOT_A_COLUMN` narrowed to a routine write, so a read draws one code.
    "The generator's key-projection route goes" waited on it. Landed as that closing: a hop supertype
    with a key and a matched subtype and its column pairs, `SORT_KEY_PATH_UNRESOLVED` and
    `ROUTE_AMBIGUOUS` raised at the element, and a routine read's matched path rendered at the root.
  * **A narrowed inline list is emitted from the store** `done`. Taken up by the R1228 session on 2026-12-29,
    after the single-child flip.
    An inline list an argument besides its `@orderBy` or a `@condition` narrows is the census's
    `NARROWED_LIST` line: the multiset renders no filter yet. It reads the conditions and the
    bindings that narrow it, the positive facts, rather than the reader's present test of any other
    argument, and the line closes with it. Whether an argument is compared at all is its row in
    `graphitron_occurrence_filter_term`. A child `@routine`'s arguments are what the routine is called
    with, not a filter narrowing its list, so the census counts the seven child routine lists as
    `NARROWED_LIST` only approximately; the node tells the two apart, a narrowing being a filter term
    and a routine argument a call parameter. The line's other members are lists limited by a `first`
    argument, lists with a `@lookupKey`, and lists narrowed by a filter or a `@condition`, which
    `graphitron_occurrence_taken` already tells apart. A narrowed single child is this node's too
    (Alf, 2026-12-27): it reads the same facts, `graphitron_occurrence_condition` and
    `graphitron_occurrence_filter_term`, and is the one `INLINE_CHILD` refusal no other node covered,
    `Film.inlineBundle.languageFiltered`, whose argument condition makes the single child narrowed.
    Taken up 2026-12-29. The store states every member already: the condition signature for a filter or
    `@condition`, the lookup key landing, the `PAGE` row of `graphitron_occurrence_taken` for `first`,
    and the session table type; what is missing is that the multiset reads them as positive facts in
    place of `ProjectionQuery`'s two "any other argument" queries, and calls the condition method and the
    keyset the root and the child load already call rather than a third rendering. Steps, each green
    and answer-preserving: the positive read, the condition call (closing the narrowed single child),
    the session, the lookup keyset shared with the root, and `first` read from its `PAGE` row. The walk's
    narrowed arms in `ProjectionUnitRenderer` (the inline `glueExpression` filter,
    `limitByFirstArgument`, `lookupMultisetArmBody` and `lookupInnerSelect`, `CallWrap.LookupMultiset`)
    go with "The walk's read path is gone". Ruled (Alf, 2026-12-29): (1) "enig": the child `@routine`
    lists are not narrowed, a routine argument being a call parameter; they move to a `ROUTINE_STEP`
    census line and a node of their own; (2) "ok": `LOOKUP_KEY_NODE_ID_FIELD_UNSUPPORTED` goes here, a
    child list rendering a node id in an input object from the landing the single child reads; (3)
    "enig. Plan-laget skal dissolves! Det er viktig! Emitters eier sine egne queries. Simplicity rules.":
    the condition method's name is minted emit-side, as `FieldHelperNames` mints the helpers, and
    `ConditionEmitter` and every caller read it there, not through `GeneratedUnits`.
    Landed 2026-12-30 as one answer-preserving refactor, in two steps as Alf asked ("Hvorfor så mange
    commits?"): `ProjectionQuery.Narrowing` is read positively and the two negative queries, with
    `SingleRead` and the `LookupKey` family, are deleted; `NARROWED_LIST` is gone, its seven routine
    lists on `ROUTINE_STEP`, eleven members and `languageFiltered` now waiting only on their callee
    unit (`CALLEE_NOT_EMITTED`), and seven rendered (`FanAlpha`, `FanBeta`, `FanItem`, `SessionStore`,
    `TooWide` emitted). `ConditionNames` mints every condition name, the participant's included, and
    `RootReadEmitter.Names` holds none; `LookupKeyset` is the root's and the inline read's one keyset; a
    unit reading the session takes `dsl`, and `ProjectionFlip.ReadsSession` is deleted. `plan` was
    touched by deletion only. Generated sources are unchanged. Ruling (2) did not land: retiring
    `LOOKUP_KEY_NODE_ID_FIELD_UNSUPPORTED` while the walk still renders the inline list in an unflipped
    unit and every split lookup list would compile a schema whose key column gets the encoded id
    undecoded. Ruled (Alf, 2026-12-29): "Det er greit å vente med LOOKUP_KEY_NODE_ID_FIELD_UNSUPPORTED,
    men burde vi vurdere hvor dyrt det er å flippe bort fra walken for det som blokker oss her først?",
    then "Ja" to the order: the child load's lookup, a node id down a path, the routine step, before
    the plan steps. The refusal goes once the units holding such lists flip and the split lookup is
    the child load's.
  * **A lookup key that does not identify a row is refused** `done` (R1228 session's, filed on Alf's
    ruling 2026-12-30). A `@lookupKey` answers one slot per key, so its keys, together with the columns
    the path from the parent binds, must cover a key identifying one row of the target table: its
    primary key or a unique key whose columns refuse `NULL`. The single child below the root is refused
    so already (`LOOKUP_KEY_NOT_IDENTIFYING`); the rule extends to lists, at the root, inline and split.
    Today a list whose key reaches several rows answers one of them and drops the rest, as
    `lookupKey.adoc` documents and the root, the inline read and the walk all do. Ruled (Alf,
    2026-12-30), asked whether to keep that and refuse at build later: "Nei, dette er feil oppførsel."
    then "Ja" to refusing it at build, as a node of its own taken before the child load's lookup, so
    no emitter keeps a first-row rule and none needs a run-time check. A breaking change: the manual's
    promise goes, and `RoleHolder.rolesByCode`, over `role_assignment` with no unique key, gains a
    unique `(holder_id, role_code)` in the fixture.
    Landed 2026-12-30 as `feat!`: `LOOKUP_KEY_NOT_IDENTIFYING` now judges every lookup reading one
    table, at the root and below, list or one value, inline or split. A key column counts as covered
    where a landing names it, or where the path's last step joins on it and every step before reaches
    one row (`reach_reason = 'KEY_ONE'`). `RoleHolder.rolesByCode` reads a new `role_holding` with a
    unique `(holder_id, role_code)`, `role_assignment` staying the keyless fixture; `CustomerAddressKey`
    gains the customer's id; `Query.customersByEmailAndAddress` is deleted. Left open, and filed below:
    a path fanning out and back to one target row per key is still accepted.
  * **A lookup whose path fans out is judged by what the path binds** `done` (R1228 session's, filed
    2026-12-30; landed with the switch 2026-12-31). A path reaching the same target row twice for one
    key is the same row, the keys covering its primary key (`LOOKUP_KEY_NOT_IDENTIFYING` refuses the
    rest), so it is placed once per key, at the root, inline and in a child load, as the walk answered
    (`RepeatedTablePathExecutionTest`, inline and split); the stop-gap and its resting place are the
    node "A keyed read's path is a filter" (`done` 2027-01-01). As filed: The rule above accepts a list whose keys alone cover the target's primary key, even
    where the path fans out and can reach the same target row twice for one parent, as
    `Language -> film -> film_actor -> actor` keyed by `actor_id`. The load then meets two rows in one
    slot and fails the field with an invariant throw at run time, a failure rather than a wrong answer,
    as Alf ruled for the single child on 2026-12-12. Refusing every step after a `KEY_MANY` would refuse
    `Film.actors(actor_id)`, which film identifies; the rule needs each intermediate table identified by
    what the parent binds forward and the keys bind backward, the functional dependencies along the
    path.
  * **A child looked up by keys is loaded by the child load** `done` (R1228 session's, 2026-12-29).
    Landed 2026-12-30 with the keyset as `refactor`: `LookupKeyset` reads
    `graphitron_occurrence_lookup_key_landing` and renders and scatters the keyset for the root, the
    inline read and the child load, a second row in one slot an invariant throw; `RootQuery` lost its
    lookup read and `RootReadEmitter.keyedList` and `ProjectionEmitter.positions` are gone.
    `ChildLoadQuery` has `Shape.KEYED_LIST` in its one-table arm, and `ChildLoadEmitter` joins one
    keyset per batch beside the parents' key. The six coordinates are loaded; disjunct (a) of the
    `LOOKUP` arm had only `Query.partiesByKey`, which `LOOKUP_DISCRIMINATED_UNSUPPORTED` refuses, so
    `ReadAdmission.Exclusion.LOOKUP` and its `CHECK` value are deleted. The walk's split lookup is
    deleted (`LaunchSource.CorrelatedLookupChain`, the lookup branch of `BatchedRowsFragments.body`,
    `LookupRows`' `ENV` arm and `scatterByParentAndKey`, `buildEmptyScatterHelper`, the input-rows block
    and `emptyScatter` gate in `TypeFetcherGenerator`); `plan/LauncherCommands` shrank, +16 -82. The
    walk's inline lookup (`lookupMultisetArmBody`, `positionsConverter`, still first row wins) goes
    with "The walk's read path is gone". `VOUCHER_GUARD_TARGET_UNSUPPORTED` lost its only witness, a
    lookup connection, and is pinned again over a keyless table.
    Ruled (Alf, 2026-12-30, "Ja"): `LookupKeyset` owns both the read of
    `graphitron_occurrence_lookup_key_landing` and the rendering of its keyset, as `ConditionNames`
    owns a condition's name; the root, the inline read and the child load each call it, `RootQuery`
    loses its lookup read, and no emitter reads through another's query.
    A `@splitQuery` child whose argument is a `@lookupKey` is loaded by `ChildLoadQuery`, the load
    binding the shared keyset `LookupKeyset`, the one the root and the narrowed inline list call,
    beside the parent's key. `ReadAdmission`'s exception `LOOKUP` and the walk's split lookup go.
    Six coordinates: `Film.actorsBySplitLookup`, `Film.actorsBySplitLookupGenerated`,
    `Film.info.castByKey`, `Query.filmDetailsBatch.actorsByLookup`, `RoleHolder.rolesByCode` and
    `TooWide.childrenByKey`. The session's order after the narrowed inline list, as it reports Alf's
    "Ja" to taking the nodes that dissolve the walk before moving what is in `plan`: this node; then
    "A node id down a path is projected from the store", which holds Customer back; then "An inline
    child whose path steps by a routine is emitted from the store", which holds Actor and Film back
    and with them Language and Store. `LOOKUP_KEY_NODE_ID_FIELD_UNSUPPORTED` goes once the inline
    units have flipped and the split lookup is the store's (Alf, as reported: "ok"). Steps (a) to
    (c) of paying down `plan` follow these three.
  * **An inline child whose path steps by a routine is emitted from the store** `done` (`a627268fa`, the
    sidekick's; filed on Alf's ruling, 2026-12-29). A child read inline down a path calling a
    table-valued routine is rendered from the store, the routine as the last step, between two
    tables, or its result read on to a table. A type bound to no table whose rows are one routine's
    result has a unit of its own over that result (`ActorFilm`, `ActorFilmCard`, `Tilgang`).
    `ROUTINE_STEP` is gone from the census. `Actor`, `Film`, `FilmActor`, `FilmSameRow`,
    `HostLabelsWithFilms`, `Language` and `PivotNestingHost` are emitted; none of the example's
    units has flipped by it, `Film` being held by its inner nesting. Left on the census:
    `Customer.addressNodeId` and the six `Store` lists calling `Customer`. Four things it leaves,
    none begun, each a node to be: which types have a projection unit, and over which table, is
    settled in Java (`ProjectionQuery.resultTables`) and should be a relation on the type, with
    `graphitron_occurrence_projection` reaching occurrences under a routine's rows, which also ends
    `SESSION_UNSTATED`, `graphitron_tabletype_session` covering table-bound types only (suspected
    and not confirmed: a root returning such a type with a session-reading condition below it
    generates code that does not compile); under a connection over a routine's rows the store states
    no columns for the node's fields, only under a field calling the routine itself, so a type
    reached through connections alone gets no unit; a type of routine rows whose occurrences differ
    in fields, a cycle being cut, gets no unit, a refusal and safe; and
    `ProjectionFlip.inlineReader` knows one occurrence for a routine's type, so `Film` cannot flip
    while `Actor.filmCardsSplit.film` stands.
  * **A node id down a path is projected from the store** `done` (filed on Alf's ruling, 2026-12-27). Held by the
    R1228 session, in the order given under "A child looked up by keys is loaded by the child load".
    A scalar `@nodeId` read down a join path, the census's `SCALAR_PATH` member `Customer.addressNodeId`,
    is the "node id down a path" the projection unit node leaves: the store emitter renders a column
    down a path as a correlated subselect over the steps' column pairs, but not a node id's key
    columns there. `Store.customers` waits on it, being an inline child whose callee, Customer's unit,
    refuses only on it and on the condition step, and so does every unit that waits on Store's.
    Landed 2026-12-30 as `refactor`: `ProjectionQuery` reads `graphitron_occurrence_node_id_carried`
    as the arm's node keys where every key position is carried, and the unit renders
    `CUSTOMER.ADDRESS_ID`, the column the walk's reader reads; no answer changes, generated sources
    unchanged. Customer and Store are emitted, and with the inline routine step landed beside it the
    emitter's refusal census on the example is empty: every unit is emitted. Customer and Store do
    not flip, each held `InlineChildHeld` (Address nests nothing) and past
    that reached outside the store. Ruled (Alf, 2026-12-30, "Det er ok, la oss få på plass flippen."):
    `SCALAR_PATH` stays, narrowed to a node id whose key the row does not carry (several steps, or one
    foreign key onto a key other than the node's), until the readers flip. Filed below: a carried
    column read past a condition on its step.
  * **A node id carried back past a condition on its step answers as if the condition held** `open`
    (R1228 session's, filed 2026-12-30). `graphitron_occurrence_node_id_carried` pairs a node id's key
    with the departing table's foreign-key column on a one-step path, without asking whether that step
    also carries a condition. Where it does, the filter, the lookup, the projection and the walk's
    foreign-key mirror all read the row's own column and answer the target's id even for a row the
    condition excludes, where a join would answer null. The rule should carry nothing back for a step
    with a condition, leaving the occurrence to its join (or `SCALAR_PATH` until that renders).
  * **An inner nesting field's fetcher reads the store's row** `done` (R1228 session's, filed on
    Alf's ruling 2026-12-30). `Film.info.meta` and `Film.projected.inner`, a nesting type inside a
    nesting type, are the census's `INNER_NESTING` hold: the absence is stated per occurrence, the
    walk's fetcher is one per definition. Ruled (Alf, 2026-12-30): "En per forekomst. Selv om vi kun
    skal emitte én fetcher så må denne kunne håndtere alle de relevante occurrences." One fetcher per
    nesting field, handling every occurrence that reaches it from the store's row. `NestsInner` and
    `ProjectionFlip.nestsInner` go with it.
    Landed 2026-12-30 as `refactor`. The mismatch was a key: the store keyed a nesting by its
    occurrence (`Film.info.meta`), the walk looked it up by its definition (`FilmInfo.meta`), the same
    string only for an outer nesting. `NestingFetchers` (emit) groups every nesting arm of the emitted
    units by its definition; a field with one occurrence keeps its source-only fetcher, one with several
    dispatches through `OccurrenceDispatch`, each arm reading its own unit's absence, and registers
    env-dependent through `FetcherOwnership`. `NestsInner`, `INNER_NESTING`, `nestsInner()` and the
    generator-only nesting lookups in `ProjectionFlip` are deleted; `nestsFlipped` checks nesting types
    at every depth, as the inner hold had guaranteed. No unit flips (Film now `InlineChildHeld`);
    generated sources unchanged. Left for the switch: an inner `@construct` under a flipped unit still
    throws in `requireEveryConstructEmitted`. `compareNestedFieldsShape` stays until the walk's nesting
    path is gone, its relaxation a `feat` after the switch.
  * **Every projection unit is the store's, and `ProjectionFlip` is gone** `done` (R1228 session's,
    filed on Alf's rulings 2026-12-30, "la oss få på plass flippen."). With the emitter's refusal
    census empty on the example, the holds left are the ones `ProjectionFlip` keeps because the
    generator chooses per unit (`NestsNothing`, `InlineChildHeld`, `NestingTypeHeld`,
    `ReachedOutsideStore`, `UNIT_NOT_FLIPPED`, the construct guard), and they go by switching every
    unit at once, as Alf asked on 2026-12-27 ("Hva hindrer oss fra å ta alle projections i samme
    sleng?"). The switch needs the walk's field readers and nesting bodies to read the columns under
    the aliases the store writes, and every `$project` caller still the walk's (node fetcher,
    multi-table, `_entities`, connection edges, payload lifts, the child loads still excluded) to meet
    the store unit's contract; `ProjectionCommands.produce`'s table loop, the flip check in `EmitPlan`
    and the walk's nesting fetcher go. Ruled (Alf, 2026-12-30): (b) the walk's remaining `$project`
    callers call the store unit in the switch, "Disse burde være ganske trivielle å flippe, men det er
    ok med et slikt mellomsteg."; (c) no census over the consumer schemas first, "Det er lettere å
    gjennomføre byttet og heller ta en ny runde om det viser seg at FS ikke kan oppdatere."; (d) the
    switch and the deletion of `ProjectionFlip` in one commit, "Enig." After the inner nesting node.
    Taken up 2026-12-30. Ruled (Alf, 2026-12-30, given in the planning session's thread: "Ja til de
    fem punktene og til de tre forberedende stegene."): where the walk's and the store's alias owners
    disagree the store's rule wins; the construct invariant is an invariant in `ConstructEmission`,
    not a stored defect; `requireEveryServiceKeyIsProjected` goes; the flip half of
    `EmissionCensusTest` goes, the refusal census standing guard; the arms of `ProjectionCommand` and
    `Contribution` no caller reaches go in the switch. The preparation landed as one `refactor`: the
    walk hands `dsl` to the units the store states read the session (`ProjectionSessionQuery`), its
    own closure (`withDslClosure` and its glue probes) gone; a construct reading its parent's row is
    checked at every depth in `ConstructEmission`, `ProjectionFlip`'s top-level copy, which threw for a
    construct declared on a nesting type, gone; `ProjectionWalkAgreementTest` pins that the walk's
    alias owner equals the store's at all 103 readers of the example. The owner itself stays on the
    model fields, filled in `buildBundle`, until the walk's readers go: with the two in agreement the
    walk reads the alias the store unit writes, and moving it now would cut across the record
    bindings work. Generated sources unchanged. Carried into the switch: an interface's
    `ParticipantColumnReferenceField` subselect is written both by the launcher and, once the unit is
    the store's, by the unit, the reader reading the launcher's; one of the two goes. The node and
    `_entities` path (`SelectMethodBody`) hands no unit `dsl`, so a session-reading entity or node type
    would not compile there, as before; the switch fixes it or files it.
    The switch itself was tried on 2026-12-30 (branch `wip/projection-switch`, not for trunk): every
    unit the store's, `ProjectionFlip`, the walk's units and its presence probes gone, +403/-3535, and
    nine execution tests answered differently. Two causes, each a node below, before the switch lands:
    the nesting null contract and a batched child's key. On the null contract Alf asked (2026-12-30):
    "Store skal vel allerede ha vesentlig mer gjennomtenkte regler for nullhåndtering av nesting i
    form av absence-modellen?", and ruled "Ja, følg fraværsmodellen og rett punkt 1 i store.": the
    switch follows the absence model where it differs from the walk's `NullContract` on purpose (a
    nesting holding only `@externalField`s, a reference whose target row is missing, null columns
    beside an empty list: each an object, not null), seven expectations changing as a `feat` with a
    changelog entry; and a non-null nesting field is never absent, fixed in the store.
    Landed 2026-12-31 as one `feat!`, after the three store gaps the first attempt met were closed
    (node below). Every unit is rendered by `ProjectionEmitter.emitEvery`, which renders a unit only
    where something live reaches it (a field of a type with no unit, the entity or node dispatch, or a
    live unit) and fails the run naming any live unit it cannot render; over all 827 fact documents no
    scenario reaches that throw, each document that does carrying its own stored defect. Gone:
    `ProjectionFlip`, `ProjectionRelation`, `ProjectionUnitRenderer`, `ProjectionCommand`,
    `Contribution`, `PresenceProbes` and the presence fragments, `ExternalFieldCall`, most of
    `ProjectionCommands`, the launcher's cross-table terms and three `SelectTerm` arms; `plan` lost
    some 890 lines net. Seven sakila execution answers changed to the absence model, as ruled; no
    other answer changed. `ParticipantColumnReferenceField` reads the alias the unit writes, carrying
    its owner and scope itself rather than adding an arm to `ProjectionCommands.projectionIdentity`.
    The launcher-ordering refusal had a stored defect already (`ORDER_CHOICE_ON_INLINE_LIST`); the
    node and entity path's missing `dsl` is unreachable (`SESSION_PROJECTION_PATH_UNSUPPORTED`). The
    fact documents now pin the source the store keeps at a connection's node level over a routine's
    rows (R1299, absorbed). Raised by the principles architect before handover and filed below, each
    naming what dissolves: `addressCollisions` refusing a nesting type's name the store no longer
    mints; a fanning lookup's dedupe (done 2027-01-01); liveness computed in Java; the inline-capture gate counting one
    wrapper; the participant reference's carried owner.
  * **A nesting is null exactly where its absence can be proved** `done` (R1228 session's, 2026-12-31
    to 2027-01-01, on Alf's clarification of the switch's breaking change, given in the planning
    session): "I approved the absence proof based null so if we can know that the nested object has
    no values, then we say that the object is null. If we can't then we shouldn't blank it out."
    Asked whether a value read in the parent's own statement counts as known, Alf (2027-01-01): "If
    we know should be well defined in the absence model." It is: `code-generation-triggers.adoc`
    states the provable members, a keyed reference, single or list, being absent only when its first
    step's key on the parent's side is. Against that definition the switch's three shapes follow the
    rule, and nothing is corrected: (1) scalars read through `presence_detail_host_id_fkey` count by
    `host.id`, never null, so the object stands where the detail row is missing or null; (2) a list
    counts by its key column the same way, inline, `@splitQuery` or loaded, so a null column beside
    an empty list stands; (3) an `@externalField` is unprovable. The walk's `PresenceProbes` nulled
    (1) and (2) by running the reads, which the definition excludes ("The query runs no unprovable
    member to decide"). The two corrections this node first proposed are withdrawn.
  * **`addressCollisions` refuses a name the store no longer mints** `done` (R1228 session's, filed
    2026-12-31, a regression of the switch, fixed the same day; `scenarios/nesting-name-beside-table-type`
    is generated with `Meta` under `Film` beside `FilmMeta`, and refused without the fix). `ProjectionCommands.addressCollisions` still counts a
    nesting type as minting `types.<Anchor><Nesting>`, so a nesting type `Meta` under `Film` beside a
    table type `FilmMeta` is refused though nothing collides; pivots still mint such a class. Per
    `defects-as-facts.adoc` ("A defect raised on a valid schema is a regression ... as its own
    commit") it is fixed next, as a `fix`: the nesting arm goes, the recursion that finds pivots under
    a nesting stays. Its resting place is a store defect over the case-folded names of the units
    `ProjectionQuery` states.
  * **A keyed read's path is a filter** `done` (R1228 session's, filed 2026-12-31 as "A fanning
    lookup is a semi-join the store states", the architect's; landed 2027-01-01).
    `LookupKeyset.scatter` placed a row met again at its slot once, so the database still returned a
    row per route and the safety throw could not tell a fan-out from a duplicated key match. Ruled
    (Alf, 2026-12-31, asked whether the fact model's "a `DISTINCT` that hides a fan-out" binds the SQL
    we emit): "Dedupe is a sign of a wrong query, we shouldn't allow it unless forced to by
    performance or complexity reasons." The filed plan, a stored fact at occurrence grain that a
    lookup's path fans out, was dropped at take-up: the architect found the `EXISTS` shape gives the
    same answer where the path does not fan out, so it needs no fact. Alf (2027-01-01, "Yes") signed
    off the page passage and took the fix next.
    Landed: every `@lookupKey` read below the root reads the rows its keys identify from the table its
    path lands on, the path between the parent and that table as a correlated `EXISTS`; inline list
    and single (`ProjectionEmitter`) and split child load (`ChildLoadEmitter`, the parents' index
    outside the `EXISTS`, the batch restriction inside it; `RootReadEmitter.Joined` carries the
    interior and the last hop apart). The root has no path and is unchanged. The scatter's equal-row
    skip is gone and its throw stands alone, naming `LOOKUP_KEY_NOT_IDENTIFYING`. A keyed single down a
    fanning path now answers where it failed on the second row (pinned `Actor.coStarFilm` in
    `scenarios/repeated-table-path`). `ReferencePathFanout` leaves `@lookupKey` occurrences out of its
    findings (pinned `Film.creditsById` in `scenarios/field-path-fanout`), with a boundary bullet in
    the manual's `@reference` page. `emitter-conventions.adoc` gains "One row per answer, no dedupe"
    and its single-child line states `limit(2)`. The signed passage's first two sentences were
    narrowed to rows the answer holds once, with a closing sentence keeping a plain list's declared
    fan-out, so it does not contradict the manual's "Duplicate rows through a junction"; Alf was told.
  * **A unit's liveness is read off `graphitron_result_table`** `done` (R1228 session's, filed
    2026-12-31 as "A unit's liveness is a stored relation", the architect's; landed 2027-01-01).
    `ProjectionEmitter.emitEvery` computed liveness by a fixed point in Java, parsing coordinates, and
    `PlanCompileGraph` rendered every unit to learn the same set. At take-up the architect found the
    set already stored: a table-bound type holds a `graphitron_result_table` row exactly where a
    producer, the entity or node dispatch, or a field read off such a row hands it one, so no new
    relation was added. A census over every generate-test-schemas scenario (332 graphs, 859 units)
    and every `emitEvery` call in the generator's tests found the two sets equal. Landed as
    `refactor`: `ProjectionQuery.live` answers the units whose type holds a row, read by the
    generator, `PlanCompileGraph` (which no longer renders), `TestSchemaHelper` and
    `ProjectionRenderTestSupport` (since gone); `ProjectionQuery.reaches`, `NODE_DISPATCH`, `ENTITY_DISPATCH`, the
    fixed point and the four copies of its intersection are gone, net -155. Liveness is pinned as
    `graphitron_result_table` rows in `scenarios/result-node-dispatch` and
    `scenarios/type-schema-reach-entity`. The node's last clause, a live unit that cannot be emitted
    refused at `validate`, followed on 2027-01-01: Alf ruled "We refuse without pk", R1274's session
    had already landed the refusal as `KEY_TABLE_WITHOUT_PRIMARY_KEY`, and `Reason.CHILD_PRODUCER_COLUMNS`
    became an invariant throw naming that defect, reached by no accepted scenario.
  * **The projection render tests read the fact documents** `done` (R1228 session's, filed
    2026-12-31 as "The projection render tests are counted by the inline-capture gate", the
    architect's; Alf, 2027-01-01: "Let's move tests to fact docs."; landed 2027-01-01).
    `ProjectionRenderTestSupport.renderProjections` captured inline SDL for 17 sites behind some 25
    walk-era pipeline tests, asserting rendered source with string `contains`, which the testing page
    bans. Triaged per the fact-documents procedure, a separate agent reviewing coverage: the parent
    key columns of split, lookup, pivot and discriminated children are `graphitron_occurrence_source_key_column`
    claims (`inline-list-lookup-key`, `pivot-read`, `discriminated-child-connection`, new
    `discriminated-child-key`); a column down two key hops, a list filter input, a converted `[ID!]`
    argument and a node id beside an override `@condition` are claims in `projection-unit`,
    `inline-read-narrowing` and `column-conversion`; new `node-id-key-column-beside-field` with an
    execution case that the packed column is projected once; `ProjectionQueryUnitTest` reads which
    types get a unit; the rest were deleted as duplicates, each citing its cover
    (`ProjectionEmitterExecutionTest`, the example's `GeneratedSourcesLintTest` and
    `MultiSchemaQueryTest`). `TablePipelineTest`, `CorrelationKeyArmPipelineTest`,
    `DunderFreeEmissionPipelineTest`, `ProjectionRenderTestSupport`, the three-argument
    `withStoreOver` and the arm assertion helpers are gone; the inline-capture ceiling is 58, from 60.
  * **The participant reference reads its owner from the store** `open` (R1228 session's, filed
    2026-12-31). `ParticipantColumnReferenceField` carries `aliasOwner` and `aliasScope`; when its
    fetcher reads the arm's owner from the store (`ProjectionQuery.aliasOwnerName`), the two
    components and `ProjectionWalkAgreementTest`'s participant branch go.
  * **A path whose first hop lands on a key is loaded by the store, and a non-null nesting field off
    the row is never absent** `done` (R1228 session, 2026-12-30). The switch's batched-child
    mismatch: `FilmBookmark.inventories` (two hops off the global `film_bookmark`, the first landing on
    the tenant's `film`) was keyed by the store on `film_bookmark`'s own key, which carries no tenant,
    so the store refused the load (`TENANT_SLOT`) and the walk's fetcher, keyed on `bookmarked_film`,
    read a column the store's unit no longer projected. Ruled (Alf, 2026-12-30, "Enig med 2."): the
    store loads it itself. A path whose first hop lands on a key is keyed on that key, read off the
    departure column on the parent's row; the parent-row tenant slot reads the key the store states,
    so `TENANT_SLOT`, its rule, enum value and CHECK value are gone, and `FilmBookmark.inventories`,
    `inventoriesConnection` and `film` and `FilmEndorsement.film` are the store's child loads. Two
    loads with no tenant (`Customer.storeAddressSplit`, `RapportLinje.sameReport*`) lose a join. A
    non-null nesting field hanging off a unit's row (`PivotNestingHost.labelsRequired`) gets no absence
    row: never absent, an object of nulls; under another nesting it keeps its row, its absence making
    the parent absent, which answers a clean null. Answers unchanged. Filed below, unverified by
    fixture: three shapes the new key can reach.
  * **A `$parentKeys` condition on a path whose first hop lands on a key is refused** `open` (R1228
    session's, filed 2026-12-30). Several hops, the first leaving the parent by its foreign key: the
    batch is now keyed on the target's key, and `condition_parent_keys` needs the parent's own, so the
    condition is refused, as on a single hop. No fixture shows it; one decides whether it should be
    supported.
  * **A child connection down such a path under a routine's rows is refused** `open` (R1228 session's,
    filed 2026-12-30). Its source key is now the target's, which `CONNECTION_UNDER_HANDED_RESULT`
    refuses. No fixture shows it.
  * **A tenant-routed child whose key names no parent tenant is refused** `done` (R1228 session,
    2026-12-31, landed with the node below). With `TENANT_SLOT` gone such a child reached the store's
    load and `FrameConnections.childRouted` threw a generator bug. Ruled (Alf, 2026-12-31, relayed from
    R1274's session): "We never chose generator-bug throws. That's a safety measure the user should
    never hit. We do defects in the store." No parent-row slot can route it (the source key of a path
    of several hops is the parent's primary key), so the store refuses it as
    `TENANT_FAN_OUT_KEY_UNSUPPORTED` at `occurrence-routes`, pinned by `defects/tenant-fan-out-unique-key`
    over new fixture tables `film_rack` and `rack_slot` (a two-hop path off `film_rack`'s unique
    `rack_film` refused, the one-hop near miss routed); the throw stays as a safety net naming the
    defect. The same test put to `ConstructEmission`'s every-row-construct-reached throw: it needs a
    `ROW` construct on a type no unit reaches, the class the node below closes; no fact document
    reaches it, not proven unreachable.
  * **The store states node-only types, routine rows under a connection and an inferred output node
    id** `done` (R1228 session, 2026-12-31). The three gaps the switch met, which `ProjectionFlip` had
    hidden by leaving those units to the walk; Alf said yes (2026-12-31, in the planning session) to
    "at du retter de tre hullene i storen før byttet". A type only `Query.node` reaches gets a
    `graphitron_result` seed and the node dispatch as its reach (`scenarios/result-node-dispatch`); a
    connection's node level over a type with no `@table` gets the table its path reaches
    (`connectionNode`, so `ActorFilm` under `Actor.films` has a unit); an output
    `@nodeId(typeName:)` with no `@reference` infers the one foreign key, as an argument does. Answers
    unchanged; generated sources differ only by an identity `ColumnValues.literal` dropped where the
    column is now stated.
  * **A pivot is stated at its occurrence and projected inline** `open`. A `@pivot` is the census's
    `PIVOT` line, held back because the only pivot fact is the field-grain `graphitron_result_pivot`,
    which L12 marks deprecated with nothing at the occurrence to replace it; `Film` and `FilmActor`
    carry pivots, so every unit that reaches them is held back with them. A pivot is one SelectField,
    a per-slot aggregate over its attribute table; under `@splitQuery` the same SelectField runs
    over the rows a source lift brings back, so the split delivery is the batched child read's (L3)
    and not a pivot question. No pivot is refused.
    * **P1. A `@pivot` application is decoded** `done` (`f0f4697a3`). `graphitron_ast_pivot_entry`
      states each application's discriminator column, value column and vocabulary as written, one
      row per application, written by `GraphitronFieldEntries` and pinned by
      `scenarios/pivot-application`; whether the columns exist is the resolution's question, and
      its reader is P2.
    * **P2. A pivot and its slots are stated at the occurrence** `done` (`e64fca842`).
      `graphitron_occurrence_pivot` states a pivot occurrence's `on:` and `value:` columns, resolved
      through `sql_column_spelling` on the table its path reaches and held to
      `graphitron_join_path`'s own copy of that table, and `graphitron_occurrence_pivot_slot`, the
      `PIVOT_SLOT` binding, the token each slot picks its rows by. Written by `OccurrencePivots`,
      before the node ids and the columns. The column rule excludes every field under a field
      claiming `PIVOT`, on the claim and not on the slot's binding, so a slot with no token, or
      under a pivot whose column is unknown, binds no like-named column either. The absence rule
      reads the `PIVOT` claim instead of `graphitron_result_pivot`. A fetcher answers a database
      enum by its literal when any use of its field reads such a class, or one the store states no
      binding for: `EnumLiterals.literalFields` replaces `pivotResultTypes`. `readsAny` stays for a
      read by name, whose class nothing states; `valueColumnMapsToScalar` went with P4. With it, `Paths` deletes and re-inserts a join path that lands on a new
      table, also where its origin changes between written and derived, which the foreign key
      needed.
    * **P3. A pivot is rendered from the store** `done` (`c6fb5a156`, the sidekick's). An inline
      `@pivot` is rendered by `ProjectionEmitter` as one correlated multiset of its slots'
      aggregates, off `PivotQuery` (`graphitron_occurrence_pivot`, its slots and `sql_column`), so
      `PIVOT` leaves the projection census and a pivot's type is no callee in `ProjectionFlip`. A
      pivot occurrence with no pivot row on an accepted graph is an invariant failure. Every pivot
      field's own unit, which a split pivot's batched read and a walk-rendered projection call, is
      written by `PivotUnitEmitter` straight from `GraphQLRewriteGenerator`; `mintPivotUnit`,
      `ProjectionCommand.PivotUnit` and `SelectTerm.Aggregate` are gone. A slot's token is compared
      as the column's type (Alf: "Dette bør være trivielt å håndtere vha jOOQ sin val(verdi,
      DataType)? Ellers defer."): text, numbers, booleans and database enums; a token the column
      cannot hold is `PIVOT_SLOT_TOKEN_UNREADABLE`, judged by the type jOOQ exchanges with the
      database, and any other `on:` type is the deferral `PIVOT_ON_TYPE_UNSUPPORTED`. A boolean
      value is folded by `bool_or`. A selection of no slot answers one row, where it answered one
      per matching row. Left in `plan`, each only naming the unit's address: the call from a
      projection the walk renders, waiting on the last table type's unit to flip;
      `LauncherCommands.batchedPivotRow`, waiting on the split pivot's batched read coming from the
      store (`ReadAdmission`'s and the child-load census's `PIVOT`); and
      `ProjectionCommands.walkAddresses`, waiting on the address collision check being a stored
      defect. Not done or not tested: a `@pivot` under a nested type, the node above; a Boolean
      column a converter binds to String still gives `max` over a boolean as `value:` and fails in
      PostgreSQL, as before; a Boolean behind a converter is tested on the generated code alone, the
      test database having no such column; and two tokens unlike as text and alike as numbers, "1"
      and "01", draw no `PIVOT_SLOT_TOKEN_REPEATED`.
    * **A `@pivot` under a nested type is deferred or supported by the store** `open`, held by no
      session. Found by the sidekick writing P3 on 2026-12-29: only the walk refuses it
      (`GraphitronSchemaValidator`, "not yet supported under NestingField") and the store says
      nothing, so the walk's refusal cannot be deleted until the store states a deferral for the
      form or renders it.
    * **P4. A pivot's author errors are stored defects** `done` (`8c9934467`, the sidekick's). The
      walk refuses no pivot the store refuses: `PivotError` with its twelve arms, the gates in
      `FieldBuilder` and the validator's distinct-token check are gone, and nothing in `plan` was
      touched. `PIVOT_AT_ROOT` and `PIVOT_OFF_HANDED_ROW_UNSUPPORTED` cover every pivot whose
      occurrence has no source under a type of a class a producer hands over: nested at any depth
      in a record a member holds, under what a `@service` on a `@service`'s object returns, and
      under a field only a getter taking its argument could answer. One refusal stays in the walk,
      as a deferral: a pivot over a type a `@routine` or a mutation returns too, which the store
      accepts (`undecided/pivot-type-of-a-routine`); the type has one fetcher per field, reading
      the routine's column off the pivot's record, so with a slot `title` and a slot `nob
      @field(name: "TITLE")` both would read `title`. It goes with a node to be, "A type a pivot
      and a `@routine` both return has a fetcher per producer". An `ID` slot over a value class
      neither `Number` nor `String` is not judged by the store and is now accepted, pinned by no
      document. Read and not run: a type no field reaches, holding itself and a `@service` field
      of a type a pivot is in, leaves the store silent and the walk taking the type for
      class-backed, and the generator stops on an `IllegalStateException` where a refusal stood
      before. How it came, each becoming a defect a stage writes:
      Landed (`119043c0e`, `7c6e94a40`, `e9175eabf`): what a `@pivot`'s field, projection type and
      path say that no pivot can be, in `graphitron_pivot_entry_defect_rule.sql` at path-claims
      (`PIVOT_PROJECTION_NOT_OBJECT`, `PIVOT_WITHOUT_PATH`, `PIVOT_VOCABULARY_NOT_ENUM`, and the
      deferral `PIVOT_PATH_UNSUPPORTED`) and at table-types (`PIVOT_PROJECTION_BOUND`,
      `PIVOT_SLOT_NON_NULL`, `PIVOT_SLOT_NOT_SCALAR`, `PIVOT_SLOT_TYPES_DIFFER`), on an interface's
      field too (Alf, 2026-12-28: "Kontroller"); an argument on a `@pivot` field is
      `ARGUMENT_UNBOUND` ("Avvis"), where the client's value was dropped silently, a field a
      `@service` or a `@routine` answers excepted, its arguments being the call's; and `PIVOT` is a
      claim of the `BINDING` family with no row in `graphitron_claim_inclusion`, so beside
      `@service`, `@field`, `@externalField`, `@nodeId`, `@construct`, `@mutation` on the `Mutation`
      root and `@routine` at the root or below it the field is `CLAIMS_CONFLICT`, a pivot in
      conflict drawing the conflict alone, and beside `@lookupKey` it is `CLAIMS_CONFLICT` where the
      key is a claim (the `Query` root, a split field) and `ARGUMENT_UNBOUND` at the argument
      elsewhere. The MCP schema tool lists a `PIVOT` claim on every pivot field. Alf's words on the
      claims, 2026-12-28: `@service` beside `@pivot` is "Egen feil, disse to direktivene kan ikke
      kombineres", raised as the shared conflict ("A"); "1. Ja @pivot kan ikke kombineres med @field
      2. Ja 3. Ja", the second being that a `@condition` on a pivot field is an error, the third
      that `@externalField`, `@nodeId` and `@construct` are conflicts too; and "Jeg mener @pivot
      ikke skal kunne kombineres med hverken routine eller lookupkey." A projection type a
      `@routine` also returns is allowed ("Ok"), so the walk's refusal of it becomes no defect. The rest of the first slice is `88dc4a4a0`: a `@pivot` declared a list or a connection is `LIST_OVER_ONE_VALUE` at the field, at path-claims; under an object a `@service` or an `@externalField` returns it is `PIVOT_AT_ROOT`, and under a table record either hands over, filling a type without `@table`, the deferral `PIVOT_OFF_HANDED_ROW_UNSUPPORTED`, both in `graphitron_occurrence_pivot_entry_defect_rule.sql` at occurrence-depth-defects. A pivot under an object no longer draws `MEMBER_UNRESOLVED` beside it. Left before `PivotError.RecordBackedParent` can go, held by no session: a pivot in a plain type that a member of a service's object fills from a table record (`FilmRatingShelf.film` under `film: Plain`). The occurrence has no source, since `graphitron_occurrence_source_claim_object_member_rule.sql` excludes record classes and no other rule claims it, so the store is silent and only the walk refuses it; read from the rules and not run, the fix likely a `HANDED` source claim for such a member. The second slice landed (`f6cf0770f`), all of it at occurrence-bindings: a pivot's `on:` or `value:` naming no column is `COLUMN_UNRESOLVED` at the argument, with the nearest columns suggested, and one several columns share is `COLUMN_AMBIGUOUS`, with no pivot code of its own; `PIVOT_VALUE_TYPE_MISMATCH` at `value:`; and `PIVOT_SLOT_NOT_IN_VOCABULARY` and `PIVOT_SLOT_TOKEN_REPEATED` at the `@pivot`, a detail per slot. `sql_number_binding` states which classes the columns bind to are numbers, captured in the catalog walk. Two schemas the walk let through are refused now: an `on:` or `value:` reaching two columns that differ only in case, where the walk read the generated name, and an `Int` or `Float` slot over a class of the author's that is no `Number`, which the walk could not load and so accepted. Not tested: a value column bound to a class of the author's through a converter, the test database holding none. Left before `PivotError` goes: the member a record fills, above, and a slot carrying a directive of its own (`@nodeId`, `@externalField`), which is ignored today and unruled. An enum value column is valid for `String` and `ID` (a
      database enum's class pairs with both in `graphitron_scalar_enum_literal`); the stored rule
      must keep admitting it. For P3: a non-text `on:` column and a `Boolean` `value:` are handled
      rather than refused where jOOQ makes it simple ("Dette bør være trivielt å håndtere vha jOOQ
      sin val(verdi, DataType)? Ellers defer."): `DSL.val(token, column.getDataType())` renders the
      comparison rightly, a token that does not convert to the column's type needing a defect at
      build since it would otherwise compare to `null` silently; a `Boolean` value renders `bool_or`
      under the filter, `max` over a boolean being the fault.
    * **A `@condition` on a `@pivot` field is rendered** `open`, held by no session. Deferred as
      `PIVOT_CONDITION_UNSUPPORTED` at the `@condition` (`e9175eabf`; Alf, 2026-12-28: an error for
      now, a change of its own). Before it, a `@pivot` field over one foreign key with a
      `@condition` drew no defect, the pivot was the same with the condition and without it, and its
      method was called by nothing, where the same condition on a plain list field was rendered. A
      pivot can take a predicate; this node renders it and deletes the deferral.
  * **An input object is read once, by a reader of its own** `open`. One generated typed record per
    input type, built from the argument map with its node ids decoded, enums converted and lists
    walked, so a condition, a lookup's rows and a service's fills read `filter.range().fra()` rather
    than each spelling its own `instanceof Map` ladder over the wire (Alf, 2026-11-08). A node id
    decodes through one method per node type and policy beside `NodeIdEncoder`, strict or
    not-this-participant, rather than through private copies in every class that reads one.
  * **The root query fetchers are emitted from the store** `open`.
    Each root read is rendered by an emitter that owns its query, one query per shape read at the
    occurrence and admitting exactly the roots its emitter renders, so no shared verdict routes a root
    and nothing the store states is rebuilt as the walk's launcher, ordering or participant types (Alf,
    2026-12-01: an emitter knows best what it needs and in what form, root reads take no exception, and
    code that reads badly means the shape is wrong; `fact-model.adoc` § "One base, many views"). Every
    root read's fetcher is a `public static` method on its query type's `<TypeName>Fetchers`, as every
    fetcher is (`emitter-conventions.adoc` § Return types). Every
    root shape the store states whole is the store's today through `RootQuery`'s
    one verdict, so what is left is that split, the children below, and the held-back shapes under
    "The walk's root read arm retires, but for the fan-out"; how each shape arrived is in
    `git show e07a2dba7:roadmap/derived-read-cost-is-a-shape-problem.md`.
    * **A root read over one table is read by its emitter's own query** `blocked`, on "An order is one emitted method, called by the root's helper and by a child's query".
      A root's list, record, page or lookup over a table or a routine's rows is admitted by
      `RootReadEmitter`'s own query, which states the order it calls rather than that order's keys, so
      `RootReadEmitter.renders`, the nullable fields of `RootQuery.Emitted` and `storeRootRow`'s lookup
      guard go.
    * **A root over several tables is rendered from its own query** `blocked`, on "An order is one emitted method, called by the root's helper and by a child's query".
      Its branches, node-id dispatches and order across participants are read by a query of its own and
      rendered by an emitter of its own, so `TypeFetcherGenerator.storeMultiTableMethods` and
      `orderingOf` and `FetcherEdgeCommands.storeRowOf` stop rebuilding `ParticipantRef`,
      `PolymorphicOrdering` and `HelperRef.Decode`. A union root whose participant condition takes an
      input bean and reads the session, which the walk's branch call refuses and the store's calls
      directly, is pinned by a fact scenario when the translation goes.
    * **A discriminated root is rendered from its own query** `done` (`2e5331d0c5`, `4e82faa93f`, by R1274): every discriminated query root, list, single and connection, single- and joined-table, is rendered by `DiscriminatedRootEmitter`, and `RootQuery`'s joined read, `BaseTerm` and `LauncherCommands.discriminatedSourceOf` are gone; under `@orderBy` it calls `OrderByHelperEmitter` until "The root's `@orderBy` helper calls its choices' order methods" lands. As planned: Its
      discriminator column, participants, cross columns and detail tables are read by a query beside
      `DiscriminatedQuery`'s, so `LauncherCommands.discriminatedSourceOf` and the discriminated arm of
      `storeRootRow` go; the detail-to-shared key `RootQuery` reads becomes a relation when the child
      discriminated flip reads it too. A participant's one-hop `@reference` scalar is read by then
      through the participant's projection unit, its cross columns retired store-side by R1253, so
      the walk's one-hop special case goes with this node rather than being re-classified first:
      `ParticipantColumnReferenceField`, `LauncherCommands.crossTableTerms`, the
      `CrossTableTerm` branch and `DiscriminatedTableFragments.crossTableProjections`, and the
      `ScalarSubselect.gate` they carry beside the participant row gate. Its facets come with it, the
      facet base carrying the same known-value restriction as the page.
    * **A faceted root connection is rendered from its own query** `done` for every store-read root (`0aa267af88`, by R1274): `RootFacetsQuery` reads `graphitron_occurrence_table_facets` with steps as records of their own, `LauncherCommands.storeRootRow` and its facet translation are gone, and `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` no longer fires on a root routine connection. Left for L4: `FacetsQuery`, `FieldFacets` and `rootCatalogRow`'s facet arm went with the walk's root arm (2027-01-01), no root being held back; left is the refusal on a child connection stepping through a routine; an `@orderBy` choice follows the helper node as the discriminated root does. As planned: Its
      facets and the steps each one groups across are read by a query of its own, so
      `storeFacetPlanOf` and its `hopOf` go, and with them the walk's other reads of `FacetsQuery`,
      in `rootCatalogRow` and the batched and interface result shapes. With it the store lifts
      `FACETED_ROUTINE_CONNECTION_UNSUPPORTED`, a faceted routine connection grouping over its call,
      and `defects/root-routine-read`'s `filmsForActorFaceted` returns to a near miss. Its query is
      the facets query keyed by producing occurrence that already serves batched and discriminated
      producers; the flip renders a child's per-parent facets and a discriminated connection's, whose
      base carries the known-value restriction, from it as well. The flip reshapes that query rather
      than reading it as it stands: its facet steps take records of their own rather than
      `RootQuery`'s pairs and join method, the column pairs folded per step with a multiset, and the
      per-field collapse `LauncherCommands` does over it goes with the launcher rows. The reshaped
      query starts from `graphitron_occurrence_table_facets`, the connections whose facets are
      generated, and lifting `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` widens that relation's rule (or
      adds a sibling relation for facets grouped over a call) and deletes the carrier rule's routine arm.
    * **A root's condition call and its compile edges read the store's rows** `open`. No walk caller
      of a condition is left (its root arm's condition call went with it, 2027-01-01, and the facet
      fragments `ConditionCommand` carried for it); what still reads `ConditionCommand` rows is
      `PlanCompileGraph.addConditionEdges` and `FetcherEdgeCommands`, while the classes are rendered
      from the store. Until they move, a wrong edge shows only as a missed recompile in a dev loop.
    * **A unit takes the statement's connection exactly where the store says** `open`.
      `graphitron_tabletype_session` states it, read by the `@service` lift and by the root fetchers
      through `GeneratedUnits.typeClass`, while the generated compile holds it to the walk's closure,
      which also marks a unit from a presence probe's filter over a field fetched by a query of its own;
      the store makes no such mark, and the probes go with the units.
    * **No root verdict is shared, each reader reading the store itself** `blocked`, on "A root read over one table is read by its emitter's own query", "A root over several tables is rendered from its own query", "A discriminated root is rendered from its own query", "A faceted root connection is rendered from its own query" and R876's "A node fetcher's root method reads its own query".
      `RootQuery.read`'s one verdict reaches `LauncherCommands`, `LauncherRelation`, `RootFrame.Rows`,
      `FetcherEdgeCommands`, `TypeFetcherGenerator`, `RootReadEmitter` and `OrderByHelperEmitter`,
      a shared query the rule admits no exception to (Alf, 2026-12-01). Once each emitter admits its
      roots by its own query, the frame reader reads `FrameQuery` alone, the walk keeps a root no
      emitter's query admits, and `RootQuery` with its `Result` goes (`NotYet` and `Reason` are gone already). With it
      goes `LauncherRelation`, which since the walk's root arm went (2027-01-01) launches nothing and only
      carries the carrier, two slices of `RootQuery` and the connections to the fetchers, and
      `LauncherCommands`, which builds it.
    * **The fetcher is called a fetcher** `open`. "Frame" is not graphitron vocabulary (Alf,
      2026-12-01, in `pipeline-overview.adoc`), so as the root emitters split, `FrameEmitter`,
      `FrameQuery`, `FrameConnections` and `RootFrame` are renamed for the fetcher they render, a name the
      walk's `rewrite.generators.FetcherEmitter` does not keep from them (Alf, 2026-12-01), and the word leaves their javadoc, the architecture docs and
      this item's nodes, recorded under `## Retired vocabulary` when it lands. The names are
      `FetcherEmitter`, `FetcherQuery` and `FetcherConnections`, in a `refactor` commit of their own now;
      `RootFrame` is not renamed but goes with `RootQuery`.

* **The walk's root read arm retires** `done` (the fan-out is the store's too: `RootQuery` admits `SCATTER` and `FrameEmitter` renders it). Every root the store accepts is stated whole: no root is held back (2027-01-01), each reason `RootQuery` held one back for being a store refusal, now a generator-bug throw naming it. A `@pivot` at a root is `PIVOT_AT_ROOT`; a read across a tenant's tables and global ones, or a tenant's read no route reaches, has no connection and is `TENANT_READ_ACROSS_SCOPES` or `UNROUTED_ROOT_READ`; a root select is minted only for a type with a `@table` or an interface or union with a member on one, so it misses its table only where its `@table` resolves none, `TABLE_UNRESOLVED`, or where the graph holds no catalog at all, about which `TABLE_UNRESOLVED` deliberately says nothing: a generating run whose `<jooqPackage>` names no catalog the graph holds is `JOOQ_CATALOG_UNREAD` at the package, a configuration defect found when the walk's arm went (a `DevMojoTest` round whose catalog the loader found on an entry the run did not name reached the throw; the walk had read the catalog off its own loader). That defect was R1200's goal, whose open question `graphitron_configuration_defect` answers, and R1200 is discarded as delivered (Alf, 2027-01-01); it covers a catalog only a transitive entry holds too, as the capture reads none from one; a connection has a default order, the table's key where none is written, or is `LIST_ORDER_UNDETERMINED`; a routine read the store cannot read whole was already a throw. Each was confirmed by running a schema of the shape through the store (2027-01-01): the refusal fires and the read reaches the arm only in a graph the generator refuses before reading its roots. `RootQuery.NotYet` and `Reason` are gone, and with them the censuses' held roots. The walk's root arm went in a landing of its own: `TypeFetcherGenerator`'s two root table arms are throws, and the launcher family no root reached once a store was present, which only store-less test harnesses still minted, is deleted (`LauncherCommand`, `Invocation`, `ResultShape`, `FacetPlan`, `FieldFacets`, `FacetsQuery`, `RootLauncherRenderer`, `DiscriminatedTableFragments`, `OrderingBlock`, `LauncherCommands`' rows and the tests that pinned them). `LauncherRelation` carries what the run still hands the fetchers: the carrier, the store's root reads and node fetchers, and the connections. With the walk's `rows<Field>` formula gone, so is the refusal of two root fields whose names upper-camel alike: the store names a root's body `<field>Rows`, which tells them apart, and a probe of `fooBar` beside `FooBar` generated and compiled strictly. `RESULT_EXPRESSION`, a binding kind nothing wrote, goes from the store's check constraint with it.
    * **A root read of a query type not named Query gets its fetcher** `done` (audit 2026-12-30: `b6998d9a8`, `BuildContext.isQueryRoot` reads the schema's binding, held by `ServedSchemaTest`; a stale comment and skip stay in `TypeFetcherGenerator.requireEveryRootFrameRendered`). With `schema { query: Api }` the store states `Api.allFilms` as an emitted root read, framed, and the walk classifies no field there (`FieldBuilder` reads the query root as the type named `Query`), so no fetcher is rendered for it and the field answers nothing. Rendering each root its emitter's query admits closes it; the closure check in `TypeFetcherGenerator` skips such a root until then.
    * **A type named like a root that the schema does not bind generates as an ordinary type** `done` (audit 2026-12-30: `b6998d9a8`). With `schema { query: Query }` beside `type Mutation @table(name: "film")`, the store states no mutation root (`graphql_root_operation` reads the written definition alone), and the walk still takes `Mutation` for the mutation root by its name (`TypeBuilder`'s root names, `FieldBuilder`, `RecordBindingResolver`, `GraphitronSchemaClassGenerator`), so a field returning it is refused as returning no Graphitron type and its fields as mutation fields without `@mutation`. Alf, 2026-12-01: "If we specify the root operation type name for Query then we must specify all root operation types." Dispatching by what the store states closes it; the scenario pinning such a schema waits for it.
    * **A root routine read as a connection or in a chosen order is the store's** `done`. `recentFilmsForActorConnection`, `tilgangerConnection` and `tilgangerSortert` are rendered by the store's root read through the same connection and order code a table's read takes, the routine's call its FROM and the table its rows are read off what the order, seek and count read; `ROUTINE_SHAPE` is gone. `scenarios/root-routine-page` pins a page over the routine's own rows, one over the films a step reaches and an `@orderBy` read, and `RootReadEmitterRoutineTest` runs each, the catalog terminus counted over the joined chain. A faceted routine connection, whose facets the faceted fetcher would group over the bare result table, is deferred in the store as `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` (Alf, 2026-12-09) and is a generator-bug throw in `RootQuery`.
    * **A root routine parameter filled from a node id's key column is the store's** `done`. `actorFilmsFiltered`, `filmsForOptionalActor` and `filmsForOptionalActorFilter` are rendered by the store's root read, through one routine-argument query and renderer (`RoutineArgumentQuery`, `RoutineArgumentEmitter`) that the routine write shares; `ROUTINE_ARGUMENT` is gone, and a parameter the reader does not take (a built input, no fill) is a generator-bug throw, the store refusing both (`PARAMETER_MISMATCH`, `PARAMETER_UNFILLED`). The optional ids are pinned in `scenarios/argmapping-key-column`, and `RootReadEmitterRoutineTest` runs the emitted read.
    * **A root routine parameter filled from a generated scalar's component is the store's** `done`. `graphitron_argmapping_landing_deferral` exempts a call whose producer is a root `ROUTINE`, read or write alike, so `GENERATED_SCALAR_SITE_UNSUPPORTED` holds only a `@condition` and a child routine step, and the store's root read decodes the component through the shared renderer. `Query.noteAlong` in `scenarios/generated-scalar-call`, over the echoing `note_along_path`, is run by `GeneratedScalarCallExecutionTest`, which drives the store-emitted read; `Query.filmsByRoutine` is a near miss in `defects/generated-scalar-binding`, and `generatedScalar.adoc` names the query root.
    * **A root routine read filtered on another table is the store's** `done`. A routine's path step is a join, never a filter, its conditions going in its ON (Alf, 2026-12-09): `RootReadEmitter` renders each step's condition methods there beside its column pairs, so a step written as a condition alone is a join on its condition, and `ROUTINE_HOP` is gone. A condition method stated off the rows' table is a generator-bug throw: the store states a root's signature on the table its field binds, which `scenarios/root-routine-page` pins for a routine read filtered on film, on a `@reference` to language and by a `@condition`.
    * **A root read across a tenant's tables and global ones is emitted from the store** `done` (audit 2026-12-30: emitted, as the census has it), on "A read across a tenant's tables and global ones is decided in the store". The multi-tenant example's `filmHoldings` is held back as `TENANTED` until then.
    * **A Query-root routine read in a tenant graph is routed** `done`. A Query-root `@routine` in a graph with a tenant column is a tenant's read whatever tables it binds, its body being opaque (`graphitron_occurrence_read_scope` states it `TENANT`), and is routed by the `@tenant` on the argument or input field carrying it: `graphitron_occurrence_tenant_named`'s marker arm and `TENANT_SITE_UNSUPPORTED` admit its call beside a root service's, and `graphitron_occurrence_connection` and the route defects take it beside the mutation root's. One with no marker is refused as `UNROUTED_ROUTINE_READ`; a mutation `@routine` keeps `ROUTINE_WRITE_TENANT_SCOPED`, and its marker stays refused. The walk's tenant fold leaves the routine's routing to the store as it does a service's (`TenantBindingIndex.storeRouted`). Pinned in `scenarios/tenant-routes` and `defects/unrouted-routine-read`, executed against two tenants in `TenantDivinedRoutingExecutionTest`. `tenant.adoc` and `tenant-scoping.adoc` still call `$tenant` the preferred form, which R1262 owns; a list-valued `@tenant` on a routine has no case yet.
    * **A Query-root routine read returning a payload is rendered from the store** `done`. A Query-root `@routine` returning an object with no table, whose one list data field re-reads a table's rows, is the store's: the routine's producer is `ROUTINE` with an `OBJECT` result, the data field a `COLUMNS` lift keyed on its table's primary key matched by name out of the routine's rows (`graphitron_occurrence_producer_lift_handed_rule.sql`, `MANY` whatever the field declares, a routine's rows being unbounded). `RoutinePayloadQuery` and `RoutinePayloadEmitter` call the routine once and capture the keys through `RoutineCaptureQuery`, which the routine write now shares, then read the table by them on the read's connection. A Query-root `@routine` is a store-owned field like a root `@service`: `classifyRootRoutineChain` is gone, and each refusal the walk gave there has a store defect. What is not rendered yet is refused: several re-reading fields, a payload in a list, a field beside the data field, a re-read walking past its table (`ROUTINE_READ_*`), a single data field (`MANY_KEYS_INTO_ONE`), a connection (`CONNECTION_UNDER_HANDED_RESULT`). Pinned in `scenarios/root-routine-payload`, `defects/routine-read-payload` and `scenarios/tenant-routes`, run by `RoutinePayloadExecutionTest` and sakila's `Query.actorFilmsPayload`. The walk going silent on these reads took `list-order-not-unique` and `connection-order-not-unique` with it, so both rules moved whole to the store as engine lint statements over `sql_row_key` (Alf, 2026-12-13), `FieldBuilder.warnOrderNotUnique` and `OrderByResolver`'s `keyless` flag deleted: a type's `@node` key no longer silences them, as `sort-results.adoc` already said, and `#tableKey` stays outside them.
    * **A Query-root routine read reaching a discriminated table is rendered from the store** `open`, its blocker, "A discriminated root is rendered from its own query", done. A Query-root `@routine` whose `@reference` path ends on a single-table discriminated interface, bare or as a connection's node (`Query.contentsViaFilm` and `Query.contentsPage` in `defects/routine-read-polymorphic-return`), is a shape the store defers for now as `POLYMORPHIC_RETURN_UNSUPPORTED`, with every interface or union a Query-root routine read returns. `RootQuery` reads the path's terminal table already, and throws on a routine read over participants a discriminator tells apart; `RootReadEmitter` renders no discriminated root, the walk's discriminated arm doing so with no routine source since the walk's routine route went. Lifting the refusal, with a scenario and an execution test, closes it.
    * **A list at the root reads its table's #tableKey order** `done`. `LIST_ORDER_UNDETERMINED` no longer refuses a root read of one catalog table whose `#tableKey` key the store states (Alf, 2026-12-13): a list reads it whatever the table's keys, a connection only where a unique key identifies the row, so a connection over a table with no identifying key stays refused (`defects/routine-read-keyless-terminal`, `Query.rolesPage`). The emitters carry the store's choice instead of their own `PRIMARY_KEY`/`WRITTEN` kind, `OrderMethodEmitter.methodName` naming `#tableKey` `tableKey`, so `RootQuery.orders()`, `OrderMethodQuery` and `ProjectionQuery` drop no choice for a missing primary key. A read below the root still waits on "An order is one emitted method, called by the root's helper and by a child's query", a participant of a read over several tables has no key to line up with the others', and a routine's own result keeps needing `@defaultOrder`. A written `@defaultOrder` or `@orderBy` on a connection over a table with no identifying key is taken at its word and completed by nothing; the default is what must never be wrong (Alf, 2026-12-13), and the `connection-order-not-unique` lint stays as it is.
    * **A table's row key is stated once** `done`. `sql_row_key`, written by `RowIdentifyingKeys` beside `sql_constraint.identifies_row`, names the key a table's rows are identified by: the primary key, else the first identifying unique key in the generated model's enumeration, `sql_constraint.key_position` (Alf, 2026-12-13, over the fewest-columns-then-name tiebreaker the ordering rules had invented). The ordering-key, ordering-key-column and completion rules and `LIST_ORDER_UNDETERMINED` join it instead of ranking a table's keys inline. `graphitron_occurrence_identifying_key_column`, the looked-up child's ranking, still ranks on its own (primary key, node key, then `key_position`) and could read `sql_row_key` for its catalog part.

* **A connection's producer returns the connection, and its fields read it** `open`.
  The producers return the class generated for their connection type, built from `ConnectionsQuery`
  with its count and facets closures; how that landed is in R876's history. What is open is how the
  fields read it: each field of a connection, its edge, `PageInfo` and the facets types gets a
  `public static` fetcher on its type's `<TypeName>Fetchers` (`QueryFilmsConnectionFetchers.edges`,
  `PageInfoFetchers.hasNextPage`), where `ConnectionsEmitter`, `FacetsEmitter` and, for `PageInfo`,
  `FetcherRegistrationsEmitter` register lambdas today (Alf, 2026-12-01, `emitter-conventions.adoc` § Return types).
  What stands from the design, with the principles-architect:
  * One class per connection type and one per edge type, not generic: graphql-java registers a
    fetcher per type and field, so what differs per producer (table, condition, ordering, the
    tenant's `DSLContext`, how a hit's `node` is fetched) is supplied by the producer as closures
    over the values it already bound, never as a type parameter or an argument bag. A page's
    elements are jOOQ `Record`s, as the generated code holds them (Alf, 2026-11-12).
  * A cursor is computed from the element and the ordering, a keyset position, never from the
    element's index in the page. Cursor encoding and decoding, whose bytes the manual promises, stay
    as one small generated utility.
  * `totalCount` and facets read the producer's bound arguments, and the closure builds their
    conditions when its count or facets member is read. An author's own fields on a connection or an
    edge type, and whether they may read an argument, are left for later (Alf, 2026-11-11).
  * A connection type's shape (its class, the positions it fills, its facets record's components) is
    a fact of the type; what fills `totalCount` and `facets` is a fact of the producing occurrence
    (`graphitron_occurrence_producer_connection`, `graphitron_occurrence_producer_facet`), since two
    fields returning one connection type can take different arguments (Alf, 2026-11-18).
  * A field an author adds to `PageInfo` beyond the specification is refused (Alf, 2026-11-11); the
    refusal is owed, with an existing code if one fits and the reference page that states it.
  * The moved fetchers keep the routing `ConnectionsEmitter.register` does today: a field that runs a
    statement on request, one `graphitron_producer` states as `COUNT` or `FACETS`
    (`ConnectionsQuery.Connection.pageFreeFields()`), answers its failure through the error router.
  * **A facets type's fields are registered from the store** `done`. `FacetTypesQuery` reads each
    facets type a connection's `FACETS` position names (`graphitron_field_position`), with the type's
    own fields in order, and `FacetsEmitter` writes the `Facets` class from it, as `ConnectionsEmitter`
    writes `Connections`: a record per facets type and facet value type, and one `register` handing
    every field its component. So a facets type registers whoever minted it. The plan's facets command
    and the walk's two arms went. The components are the type's facet fields, no longer what a producer
    surfaces, which also fixes generated code that did not compile: a faceted connection only an
    unreached type returns has a facets type and no producer, and `Connections` named a record nothing
    wrote (`scenarios/facets-type-fields`). A producer reads its record's name, order and bucket types
    off the same fields (`ConnectionsQuery.byField`), so a facets type the author declares in an order
    of their own is filled by name (`scenarios/facets-type-declared`), and `emit` spells neither name.
    Undecided: a field an author adds to a declared facets or facet value type beyond the shape is
    accepted, answers null and has no fetcher, as before; whether it is refused, as one on `PageInfo`
    is, waits for a ruling. Like
    `Connections`, the class registers an unreached type's fields too; both follow the rule that such
    a type gets no fetchers once their registrations move to `<TypeName>Fetchers`.
  * **`@asFacet` behind an authored connection type** `open`.
    `@asFacet` does not need `@asConnection`, and using it hands the facets shape to graphitron,
    which mints the facets type and the connection type's `facets` field, an authored connection
    type included (Alf, 2026-11-13). The store can mint them, and the type gets its schema class, its records and its
    registrations from the store. Shipped without it (Alf, 2026-11-18), since minting in the store alone
    then left the type unwired. What is left is the mint and one reader: every facet arm of
    `graphitron_field_minted_candidate_rule.sql` joins `graphitron_connection_carrier`, which holds
    `@asConnection` fields alone, `graphitron_field_minted` withholds a minted field from a type the
    author declared, and `FacetsQuery` takes the bucket type from `graphitron_connection_facet`, which
    has no row for an authored connection, where the facets type's own field states it;
    `asFacet.adoc` says authored connections do not gain facets yet. With it goes
    `CONNECTION_FACETS_FIELD_DECLARED`'s restriction to types no `@asConnection` mints. Until then an `@asFacet` filter taken only by fields returning authored
    connection types is `AUTHORED_CONNECTION_FACET_UNSUPPORTED`, a deferral, not
    `FACET_SURFACED_NOWHERE` (Alf, 2026-11-18); the deferral goes with this node. Open from the former R606: where derived types
    live, and the derived stratum's provenance; first-occurrence-wins dedup of a duplicate facet
    name stays the walk's refusal, the store counting a facet reached before dedup.
  * **The runtime connection vocabulary goes** `open`, the walk's launchers retired:
    `ResultShape` and `RESULT_EXPRESSION` are gone with the walk's root arm (2027-01-01), and so is
    the facets' carriage on `LauncherRelation`; the connections' carriage stays where the
    producer renderers read them. The facets records and the
    producers' facets closures read the store; the facet plans'
    groupings and condition fragments are still built from the classifier's facet specs, until R876's "A connection's facets are a producer of their own".
    The facet plans the batched and discriminated arms bind go with it.

* **A write's re-read reads what was committed, for every write shape** `open`. Update and insert are
  pinned (`DmlReprojectionExecutionTest`), and a delete reads nothing back: it answers the ids its
  `RETURNING` gives, and a re-read of a deleted row is `REREAD_OF_DELETED_ROWS` (`mutation.adoc`).
  Left: an execution test pins the delete's returned ids and the service re-read.
* **A batched child read is one load over a keyed derived table, emitted from the store** `open`.
  Every field has a fetcher. A child producer's fetcher calls `DataLoader.load` with its source key,
  and the generated loader holds the batch and the field's arguments; it either starts a query
  whose first `FROM` is the batch as a derived table `VALUES (idx, key...)`, or calls the service and,
  for a table-bound target, lifts. The same keyed derived table serves the load, the lift after a
  service or a write, and a lookup; `idx` orders the answer and maps each row back to its key, one or
  many rows per key (Alf, 2026-12-03). A root's DataLoader, where one is used, is not a load. The
  spike (`spike/load-shape`, `ab8a8b6213`) and the architect's review (2026-12-04) shaped the nodes
  below; the rulings:
  * The _load_ is the batching: the DataLoader collects a child's keys, and the lift runs once over
    them. A _lift_ is the keyed continuation behind every cut, one graphitron decides or the result a
    service or a write hands back, and means the same wherever it appears. Its origin is whose key the
    batch holds, and `code-generation-triggers.adoc` § Producer says so.
  * A per-parent page is cut by `LATERAL`, ordered outside by a `row_number()` ordinal the order
    method's own sort fields compute inside, so the method stays the one place keys are spelled
    (Alf, 2026-12-04). An unpaged list is a plain join. The count is its own query.
  * Every interface, with a table of its own or over several tables, is read as a page query and
    then one or more follow-up batch queries fetching the participants' own rows: the narrow page
    stays, and the participants' projections are no longer joined to it (Alf, 2026-12-16, replacing
    the ruling of 2026-12-03 that a polymorphic child is one load with each participant's projection
    joined to a narrow `UNION ALL`). L5 is the half over several tables; R1274 is the half with a
    table, and builds the slice of L3 and L4 a child connection over a joined-table interface needs.
  * `@pivot`'s projection is a SelectField; under `@splitQuery` it is a load whose projection is that
    SelectField (Alf, 2026-12-04).
  * `LOOKUP` stays a producer kind, keeping its semantics, and is rendered through the same keyed
    derived table (Alf, 2026-12-04).
  * Not stored as a new kind or relation: a lift under a row graphitron selected and a lift after a
    call are the source's existing basis, `SELECTED` or `HANDED`, on
    `graphitron_occurrence_producer_lift`, which gains what it lacks.
  * Origin is whose key the batch holds, and a call and the lift after it each have their own. A
    service call has source origin: its batch holds the parent's keys, even where the service's source and
    target are one table. A service returning the target's records, directly or in a slot named for
    the field, gives a target-origin lift; one returning another table's records gives a
    source-origin lift.
  * **L0. The load and the lift are named as ruled** `done` (`28b15e4106`). A `docs` commit to
    `code-generation-triggers.adoc` § Producer and the store's DDL and rule comments; target and
    source lift go to "Retired vocabulary" below.
  * **L1. The load's origin and its first `FROM` are stated** `done` (`81750d5ff1`).
    `graphitron_occurrence_producer_lift` gains `origin` (`SOURCE`, `TARGET`), which its rule
    computes today and drops, and the hop the query starts at: the first hop where the key equals its
    columns and it carries no condition, else the source's table. Origin stays apart from how the key
    is read (`read`) and how many keys a parent holds (`arity`). A fact document claims a first hop, a
    conditioned first hop and a self-referencing key, and the page's rule changes with it.
  * **L2. One keyed derived table renders every store-side batch** `done`, with L2a, L2b and L2c. A
    plain-value helper, the spike's `KeyedValues`, builds the derived table for `RootReadEmitter`'s
    lookup, `QueryNodeEmitter`, `LiftEmitter` and the split query, `SplitRowsMethodEmitter` and the
    batched-rows fragments it renders through, whose parent input is the same keyed derived table;
    `LiftEmitter`'s `FOUND` marker and parent column go. Its index column takes the declared `__idx__`
    alias, and it builds rows without an unchecked generic array cast. Split along risk on take-up
    (architect, 2026-12-10); the spike branch is not on origin, so `KeyedValues` is designed afresh.
    * **L2a. `KeyedValues` renders the root lookup's and `Query.node`'s derived table** `done` (`ca509c71f`). It owns
      the `__idx__` label, the cells and the `ON` predicate, and builds rows by `Rows.toRowArray` over
      one typed key row per position; `RootReadEmitter`'s inline copy and `OrderKeys.LOOKUP_INDEX_ALIAS`
      go, and `ValuesJoinRowBuilder`'s cell and `ON` spelling delegate to it while walk callers last.
    * **L2b. A lift reads a local `KeyedValues` table** `done`. The `<Table>Source` class, `PARENT`
      and `FOUND` go, `SERVICE_KEY_TOO_WIDE_UNSUPPORTED` counting the key `+ 1`, and every hop is an
      inner join. A lift whose path is plain to-one hops answers a `null` where no row is, placing each
      row at its index; one with a filtered or to-many hop answers the rows found, so a row gone after
      such a hop answers nothing (Filip, 2026-12-16; `code-generation-triggers.adoc`, the
      routine-write paragraph). Decided once by `LiftQuery.Row.slotted`, and pinned by
      `LiftReachExecutionTest` over `scenarios/routine-write-reach`, whose fan-out case answered a
      `null` before.
    * **L2c. The split query's parent input is `KeyedValues`** `done`. Every walk derived table is a
      `KeyedValues`: `BatchedRowsFragments`' `parentInput`, shared by the correlated prelude and the
      `@splitQuery` pivot, and its `@lookupKey` sibling; `MultiTablePolymorphicEmitter`'s parent input
      and its per-participant stage 2, root and child; the `_entities` dispatch (`SelectMethodBody`);
      the DML re-read's list arm (`ReentryRowsFragments`); and the inline lookup multiset, whose
      `LookupRows` helper now returns typed key rows. `ValuesJoinRowBuilder` goes rather than surviving
      for callers R1274 and L5 delete, since a surviving builder would be a second spelling of the
      derived table with its own index label; `ReservedAliases.IDX` is `KeyedValues.INDEX`, and every
      reader takes the index by that label. The rows carry no unchecked cast; the key restriction's
      per-column arrays still do. Pinned where it runs, by the existing execution tests of each shape.
  * **L3. A batched list or single child is loaded from the store** `open`, its blocker lifted on
    2026-12-29 when "A child read inline is emitted from the store" landed its single children
    (`5b375cf304`); it waited on that for the single child alone (Alf, 2026-12-17: the store takes
    every child shape, plain `@table` children included, the discriminated load being the plain load
    with its participants' restriction, selection and lookups). The list is on trunk (R1274's
    landing 7i): one statement for the batch, `KeyedValues` joined to the rows its key reaches, ordered
    by `__idx__` then the order's sort fields, bucketed per parent, each restricted bound column also
    compared to the batch's values for the planner. The single child moves with the inline single
    child's flip, in the same commit (R1274's ruling AJ). It reads its parent's key off whatever row fetched the parent, so it does not wait on
    "The root query fetchers are emitted from the store". It calls whichever `$project` unit the flip
    chose (Alf, 2026-11-25). A loader is named by the response path, and by the tenant where the
    connection is routed; the arguments are held by the loader, not used to name it, so two aliases
    with equal arguments and different selections do not share a projection. Whether a field read off
    its parent under one occurrence and loaded under another dispatches or is refused is decided
    here.
  * **L4. A child connection page is a `LATERAL` load** `open`: what is left is the connections
    "Every child read the walk still loads is the store's" names. Its
    first slice is on trunk (`a675653f71`): a discriminated child connection, single- or
    joined-table, is one keyed page per field through `KeyedValues`, cut per parent by `LATERAL`,
    ordered by a `row_number()` ordinal, `totalCount` grouped on `__idx__`, admitted by one query
    (`DiscriminatedAdmission`) naming each exclusion; plain children, conditions, routing,
    multi-hop paths, `@orderBy` and per-parent facets followed in R1274's landings 7b to 7i. It reads the ordering relations S1 wrote, never
    `graphitron_occurrence_order`, which S4 deleted, and its per-parent order is asserted on its own,
    not against the walk's windowed page, which has no outer order and is not fixed.
  * **Every child read the walk still loads is the store's** `open`. Absorbed from R1274 (Alf,
    2026-12-28: "Absorber delene av R1274 som handler om å fase ut walken inn i R1228"), which keeps
    what its consumer needed and landed as its landings 1 to 7i; the session that drove those
    landings goes on with the nodes below until Alf says otherwise. The read admission is a stored
    verdict, and `ReadAdmission.Exclusion` names what the walk still loads: only `KEY` is left
    (2026-12-31). `SINGLE_RECORD`, `TABLE_PARTICIPANTS`, `TENANT_SLOT`, `ROUTINE_STEP`, `PIVOT`,
    `LOOKUP` and `ROUTINE` are gone, each with its node. Each landing deleted an exclusion and the walk pieces it was the
    last reader of, and `EmissionCensusTest` counts the remainder by reason. The rulings that came
    with the work, all on R1274: no child shape is refused to empty the walk, the store takes every
    shape the walk still reads (S); the load is not discriminator-specific, a discriminated child
    being the plain load plus the participant restriction, selection and lookups (T); a walk piece
    goes when no stored exclusion can still route a shape to it, not when the example's census shows
    none on it (AK); a child page over a path keeps the path's join, so a target row reached twice
    is answered twice (AA); a tenant fan-out on a field a routine answers is deferred as
    `TENANT_FAN_OUT_ON_ROUTINE` (AO), two questions on it still open in R1274's text; every list `CONDITION` and `KEY` held back is taken, for every list (AM); `$parentKeys` means the parents' primary keys and nothing else (AN). `batchedRow` and `LaunchSource.CorrelatedChain` outlive these
    nodes while `@lookupKey` children and the `@splitQuery` pivot read them (R1228's nodes).
    * **A child whose path ends in a routine's rows is loaded.** `open`, the load landed: the store
      states the table each lift reads off, `graphitron_occurrence_lift_table`, its landing type's
      table or, where that type is bound to no table, the routine result its field's rows are,
      written with the lifts (the architect: state it once rather than resolve it in each reader;
      Alf, 2026-12-31: the stage order is ours to move where that helps; a reference to the
      occurrence's table binding was tried and dropped, since a re-read of a call's records lands
      as each participant, whose table the call's occurrence is not bound to);
      the keyed page reads it, `ROUTINE_STEP` is gone, and `Actor.filmsSplit`, `filmsConnection`,
      `filmsConnectionSplit` and `filmCardsSplit` are the store's, `RoutineFieldExecutionTest`
      green across the flip. `defects/tenant-fan-out-not-loaded` now pins the backstop on a fanned
      `@splitQuery @pivot` (PIVOT). The walk's batched routine child read
      (`FieldBuilder.classifyChildRoutineChain`'s `BatchedTableField` arm) served a routine child
      under a parent with no primary key; the store refuses that shape now (Alf, 2027-01-01), so the
      arm is a deletion candidate, not something that goes with `KEY`. R1274's
      landing 7j2, ruling AF. A path stepping on from the routine to a table is loaded already, the routine called per
      row it departs; `ROUTINE_STEP` holds a path ending in a table-valued routine's rows, read as a
      type bound to no table, whose projection the keyed page does not select. As planned: Children
      stepping through a table-valued routine (AF), connection and list: each parent's page calls
      the routine with the parent's values for the parameters its path binds, keyed per parent as
      7a's page is, and joins on from the routine's rows as the path states; the order, condition
      and facets of 7b to 7g read as they do over a table. `ROUTINE_STEP` goes, and with it the
      walk's batched routine child reads. A connection's node level over a routine's rows has its
      `graphitron_occurrence_source` (`connectionNode`, `afaaebec21`), which closed R1299; that item
      was absorbed here (Alf, 2026-12-31: "Ja, absorber."), its pins on the kept source landing with
      the switch.
    * **A child over participants on tables of their own is one narrow `UNION ALL` page per
      parent.** `done` (list, record and connection, `TABLE_PARTICIPANTS` gone; the walk hands every
      child over participants to the store at `e45f50c6f6`, and root and child render through one
      renderer at `a2276ad2e3`). R1274's landing 7k, ruling Z; it is the slice of L5's page a keyed load
      needs. each parent's page a narrow `UNION ALL` keyed per parent, one branch per participant
      table answering the participant's type, its key on its own table and the order's columns, the
      slice of R1228's L5 page a keyed load needs; the participant selection and lookups are 7a's
      unchanged. `TABLE_PARTICIPANTS` goes, and with it the walk's multi-table child reads. The
      store half is on trunk from R1228: `graphitron_occurrence_lift` holds one `SOURCE` lift per
      need, keyed by (graph, coordinate, `landing_type`) with the participant as `landing_type`,
      every lift of a coordinate binding its one source key (the parent's primary key where there
      are several needs, `KEY_TABLE_WITHOUT_PRIMARY_KEY` where the parent has none), starting
      `FIRST_HOP` only where the need's first hop leaves by that key and `KEY_TABLE` otherwise (both
      branches of `FilmActor.credits` start at film_actor); a lift row is one branch, and a
      coordinate's lifts are one page rendered as one statement. No reader renders them yet, and
      `ChildLoadQuery`'s refusal of an admitted coordinate with more than one `SOURCE` lift goes
      when `TABLE_PARTICIPANTS` does, rather than widening. Two things 7k settles that are not
      stored: the order among participants, whose tie-break on type name lives only in
      `MultiTablePolymorphicEmitter` and wants stating as a fact the page and the walk read alike
      before the walk's half goes; and whether `PARTICIPANT_KEYS_DIFFER_IN_ARITY`, which misses
      `@service`, `Node` and a field with a `DISCRIMINATOR` participant, is still needed. The shared
      source key settles the parent side, but each branch also selects its participant's own key for
      the lookups, and one `UNION ALL` needs those columns to line up, so the refusal, or a padding
      the page states, stays the question for the participant side.
      Owed when this read moves: a `@condition` taking a record on an interface's or a union's field
      over several tables, which R876 adds to the walk's `MultiTablePolymorphicEmitter` through the
      shared `ArgumentConversion` together with the refusal of a `Map` (Alf, 2026-12-29: "skal
      avvises samtidig som støtte for records etc legges til"), is rendered by the store's page too,
      so the support does not go with the walk's emitter. The same holds for L5's root page.
        Taken up by the R1274 session on 2026-12-29. R876 was suspended and taken up again the same day (Alf, 2026-12-29); its record
        support for a `@condition` over an interface or union on several tables landed before that,
        for root fields alone (`d3f0ab1269`, with `INPUT_AS_MAP` in `5e4e6a5342`): the record
        support is the store's condition units, which the page calls per branch, so nothing is built
        in `MultiTablePolymorphicEmitter`. A condition on a child over participants, which the walk
        does not apply today, is rendered per branch or refused, never dropped.
        Landed first (`8fbd4bca9f`): the order among participants is stored.
        `graphitron_occurrence_participant.participant_rank`, from 1 per occurrence and unique,
        ranks the participants by type name compared by character code when the store is written
        (`scenarios/participant-rank`: declared `Mid | apple | Zebra`, ranked `Mid`, `Zebra`,
        `apple`, which neither the declaration nor a case-folding collation gives). No reader yet:
        the page selects it as a number in each branch.
        Landing 1 is in (`e07513b5c4`, the R1274 session's): a list or a single record over
        participants on tables of their own is loaded by the store, under a table row and under a
        producer's object, one `UNION ALL` per batch, each branch where the lift binds the source
        key, filtered by the participant table's condition method, then one lookup per participant.
        A filter or `@condition` on such a child now applies, where the walk dropped it silently.
        The parent row projects the source key at every cardinality, `TABLE_PARTICIPANTS` holds
        connections alone, and the walk's batched list arm and its whole inline path over
        participants are deleted. Nothing was added to `plan`; `ProjectionCommands.loadKey` reads
        `load.key()` for `load.correlation()`, a load over several tables having no one correlation.
        It landed following the walk in two places where 9.4 differs, and Alf has ruled 9.4 the
        reference; both are step 0 of landing 2, each held by a test whose expectation is read off
        the tag (planner's reading of `v9.4.5` `FetchMultiTableDBMethodGenerator`): the list is
        ordered on the participant's key and then the type name, where 9.4 orders on the type name
        first and then the primary key within the type (`.orderBy($type, $innerRowNum)`); and a
        single record answers the parent's first row in that order, where 9.4 limits to two rows so
        that more than one fails. The list's order is corrected (`d94cf09a8d`): type name, in the
        database's collation, then key, as 9.4, and the tests that held the walk's order are
        corrected with it. The single record refuses a parent reaching rows on two participants
        (`5d05444b7f`, its own commit, to be reverted alone should the first row have been meant):
        9.4 fails in the database, a subquery of more than one row, and the load fails in Java with
        `TooManyRowsException`, so graphitron's default handler shows the client the same masked
        error and a handler matching on the class sees another. No row was seeded, `Store.contact`
        holding the case of exactly one. Step 0 is so done. The walk's two refusals in the way of
        landing 2 are stored defects (`078e3ae69e`), refusals still and nothing widened, on the
        planner's advice and not Alf's word: `PARTICIPANT_KEY_ON_PARENT_IN_A_LIST_UNSUPPORTED`, a
        list or connection whose path to a participant leaves the parent's table outside the row
        key, and `PARTICIPANT_FIRST_HOP_FILTER_UNSUPPORTED`, a condition beside key and table in the
        first element. `FieldBuilder`'s checks stay as invariants naming the codes, and five walk
        tests are deleted. Landing 2 then, in order, after the R1228 session's "A child looked up by
        keys is loaded by the child load", which it is built on: `Load` sealed, one table or
        several, the branches shared with `RootQuery.MultiTable` and the second stage through
        `ParticipantLookupEmitter`; connections over participants with 9.4.4's cursor and order,
        held by R1279's baseline test with its expectations read off the tag, `TABLE_PARTICIPANTS`
        and the walk's batched connection arm deleted. Its first step is in (`e844547e2a`): `Load`
        holds a sealed `Reads`, `OneTable` or `OnTables`, the participants as `RootQuery.Branch` and
        a path. Two departures from the first proposal, both agreed with the architect: the second
        stage keeps a lookup of its own, `ParticipantLookupEmitter` being shaped for joined-table
        participants and its reuse turning a row that vanishes between the statements from nothing
        into a row of nulls; and `PageValues` keeps `OnTables` with no table of its own, four
        readers calling `page()` for every load. Owed with connections, on the architect's word: the
        order, type name then key in the database's comparison, stands as data as
        `RootQuery.MultiTable` has `Ordered`, not written into the emitter; and table, condition and
        dispatch may move from `PageValues` to a sealed component where connections make it worth
        it. The order is 9.4's by Alf's ruling above and not the stored rank, which orders the
        branches inside the query alone; an order by rank would be a new generation under R1279.
        Landing 2 is in (`61a5c3b5c3`): the store loads a child's connection over participants on
        tables of their own, one `UNION ALL` of index, type name and key per batch, each parent's
        page numbered by `ROW_NUMBER` partitioned on the parent, seek and limit, then one lookup per
        participant the page reaches and one grouped count. Order and cursor are 9.4.4's: type name
        in the database's comparison, then key, the cursor the unpadded base64url of
        `{"typeName":"Customer","fields":[5]}`, written compact and decoded with or without spaces;
        `ConnectionHelper` has the typed cursor beside the array one. Held by
        `GraphQLQueryTest.addressOccupantsConnection_pagesAsGraphitron94`, its expectations read off
        the tag and not run on 9.4: a first page, a cursor inside a type, a cursor at the edge
        between two, and a hand-written 9.4 cursor with spaces. Deleted: `TABLE_PARTICIPANTS` (rule
        arm, check, `ReadAdmission`) and the walk's batched connection arm,
        `MultiTablePolymorphicEmitter.emitBatchedConnectionMethods` and its helpers, some 600 lines;
        `TypeFetcherGenerator`'s two arms are an invariant. The order stands in the emitter as a
        constant and not as a stored fact, the architect holding that right, it taking no input and
        not varying by occurrence; a stated order on such a page is refused already. Widened, and
        ruled by Alf after it landed (2026-12-30: "Jeg har bedt om at grensen på 22 fjernes og at
        det skal være lik oppførsel. Så ja, grensen fjernes."): the classifier's ceiling of 22
        columns on a multi-table child's parent key is deleted, the store's `KeyedValues` reading
        wider keys as `RowN`, and the tests that refused 22 columns accept them. The root's order
        and cursor are untouched, and the manual now says so: a child keeps 9.4's cursor and the
        root refuses it (`sort-results`, `connections`); that difference does not stand (Alf,
        2026-12-30: "Jeg ser ikke noen grunn til at det skal være mulig at rot og barn oppfører seg
        forskjellig her? Burde ikke dette være den samme koden som håndterer markørene?"). The
        planner's "do not touch the root before L5 and R1279" read too much into what Alf put out of
        scope, which was a version and new cursor forms and not following 9.4; the rewrite not yet
        standing where 9.4 stands, bringing the root to 9.4 restores what clients hold. Landing 3,
        the R1274 session's and before its clearing of the components the walk alone read: a root
        field over participants on tables of their own, list, connection and single record, is
        emitted from the store by the code a child's is, one emitter and not two alike, the same
        `UNION ALL` page, the same typed cursor and the same order, the root differing only in
        having no parent key to partition on. Today the walk renders it
        (`MultiTablePolymorphicEmitter`, the array cursor, key then `__typename`) with
        `RootQuery.MultiTable` passed through `plan` (`LauncherRelation.multiTables`,
        `LauncherCommands`, `FetcherEdgeCommands.storeRowOf`); both go, `plan` left smaller. Held by
        tests as the child's, their expectations read off the tag, and the manual's sentence that
        the root refuses 9.4's cursor is corrected. Next from the R1274 session: the components on
        `InterfaceField`, `UnionField` and their batched forms the walk alone read
        (`participantJoinPaths`, `parentKeyLift`, `parentKeyOwnerTable`, `parentResultType`) and
        `FieldBuilder.resolveChildPolymorphicJoinPaths`, after checking that every join form that
        path refused is a stored defect. One thing the root has that a child refuses and 9.4 had
        not: a stated order over several tables (`RootQuery.Ordered`, `@defaultOrder(fields:)` and
        `@orderBy` with named values, lowered to slots per participant, eleven tests in
        `MultiTableOrderingExecutionTest`). Ruled by Alf on the R1274 session's proposal
        (2026-12-30: "Ja, jeg klarer ikke å se at dette er problematisk. Det er enklere å forstå lik
        oppførsel."): one emitter for root and child with the order as data. With no stated order,
        or the primary key's, it is 9.4's order and typed cursor. With stated columns it is the same
        page and seek, the order's columns first and then the tiebreak, type name and then key,
        where the walk had key and then type name, so two tables order alike everywhere; the cursor
        is the array one over those columns, a typed cursor not carrying sort values and 9.4 having
        none to match. Cursors the rewrite's root over several tables cut before this are no longer
        read, and the commit says so as breaking. Landing 3 is in (`28f33cf342`, breaking): a root
        field over participants on tables of their own, list, connection and single record, is
        emitted from the store by `ParticipantsPage`, the code a child's load shares: the same
        `UNION ALL` page, 9.4's typed cursor and 9.4's order, type name and then key; one record
        reads at most two rows and refuses a second. A stated order pages on its columns and then
        the same tiebreak under the array cursor. `MultiTablePolymorphicEmitter` is deleted whole,
        some 1100 lines, the walk's root and inline-child arms are invariants, and the root no
        longer passes through `plan`: `LauncherRelation.multiTables`, its loop in `LauncherCommands`
        and `FetcherEdgeCommands.storeRowOf` are gone, the root read off `RootFrame.Rows`. Held by
        `ParticipantsPageExecutionTest` (`scenarios/participants-page`, the emitted page compiled
        and called against SQL stating 9.4's order) and `GraphQLQueryTest`'s literal 9.4 cursors;
        the manual (`sort-results`, `connections`) and the comment on `participant_rank` are
        corrected. The rewrite's earlier root cursors over several tables no longer read. Roots in
        `TENANT` scope are admitted with it, both run against a database per tenant in
        `TenantDivinedRoutingExecutionTest` and neither reading the wrong one: `filmHoldings` reads
        each participant at the divined tenant, and `globalThings` reads the default source touching
        no tenant's database, or every participant on the pool the source picks (`0e55ff8565`).
        Left, and the R1274 session's next, as one node with its clearing of the components the walk
        alone read: the walk still builds and validates the root leaves `QueryInterfaceField` and
        `QueryUnionField` (`GraphitronSchemaValidator.validateQueryInterfaceField`,
        `validateQueryUnionField`), and the ordering fold (`FieldBuilder.foldParticipantOrderings`,
        `PolymorphicOrdering`, `OperationMember.PolymorphicOrderBy`,
        `MultiTableOrderingLoweringTest`) has no reader and can still refuse a schema the store
        would generate, two verdicts on one schema; `FieldBuilder.firstUnsupportedFilterArg` refuses
        filters for an emitter that is deleted; and `nodeIdArgDispatches` on the walk's leaf, with
        `MultiTableNodeIdDispatchParityTest`, goes if nothing reads it. Each refusal is a stored
        defect before its walk side is deleted. After that, a step of its own: one query for root
        and child, `ParticipantsPage` being shared while its input is still two records,
        `RootQuery.MultiTable` and the child's lift rows. The root half of that clearing is in
        (`596c6aae7`, then five commits ending `9c63185fce`). Two stored defects where generated
        code would otherwise be wrong: `PARTICIPANT_KEYS_DIFFER_IN_TYPE` compares the binding type
        too, so two participants' keys of one database type under different converters are refused,
        and `REFERENCE_FOR_NOT_A_PARTICIPANT` refuses a `@referenceFor` on a child field naming a
        type that is no table-bound participant. Gone as stricter than the store needs: the refusal
        of a filter reading the session on a root over participants (`Query.occupantsOfPrincipal`,
        run in `SessionHookExecutionTest`), of order columns differing only in type name, and of a
        bare `@nodeId` argument decoding another node type per participant under an authored
        `@condition`; the refusal of a node id decoded to a record there was dead code. The mixed
        contract under `@condition(override: true)` cannot arise in the store, which marks each
        occurrence under an override whole, and went with no defect. `@reference` beside
        `@referenceFor` on one `@nodeId` leaf is allowed (Alf, 2026-12-30: "Linje 108 er utdatert og
        faller bort."), the walk's refusal gone, held by `Query.stockByLanguageMixed` in
        `MultiTableNodeIdRouteExecutionTest` and the fact document
        `node-id-reference-beside-reference-for.graphqls`, `referenceFor.adoc` corrected. The walk
        drops the root over participants whole, `QueryInterfaceField`, `QueryUnionField`, the
        lowering of participant filters and orderings, `NodeIdArgDispatch` and the `OnParticipant`
        and `PolymorphicOrderBy` arms, and hands each such root to the store on sight; the tenant
        fold reads what the root passes on from the store's connection
        (`ConnectionQuery.storeOwnedOutcomes`), as for a `@service` and a root `@routine`. Every
        refusal a schema can reach is a stored defect, and a generator throw is a safety net for a
        state no accepted graph reaches (Alf, 2026-12-30: "We never chose generator-bug throws.
        That's a safety measure the user should never hit. We do defects in the store."): the
        not-yet arms of `RootQuery.multiTable` are such throws, each naming the defect or foreign
        key that keeps its state out (`UNROUTED_ROOT_READ` and `TENANT_READ_ACROSS_SCOPES`,
        `FIELD_WITHOUT_FETCHER`, the participant's and node id's keys), and the reason `POLYMORPHIC`
        is gone. The child half is in, as one landing: the walk hands a child over participants on
        tables of their own to the store on sight, under a table parent, a parent holding an object
        of a class and a nesting type, and the parent's projection selects the key each of the
        store's child loads reads off its row (`ProjectionCommands.ParentKeys`, beside the
        `@service` keys, one key per field per projection unit, the load's replacing a leaf's), so `InterfaceField`, `UnionField`, the batched leaves,
        `ParticipantCorrelation`, the record parent's hub derivation, the per-participant route
        resolution, `addParticipantTypeClasses`, `TargetShape.Union` and the placement gate on
        `@referenceFor` are deleted. Two stored defects first: `NO_KEY_FROM_PARENT` refuses a child
        over participants under a parent holding an object of a class with no member returning the
        records its participants' paths start at (the walk's "typed accessor" refusal), and
        `REFERENCE_FOR_MISPLACED` a `@referenceFor` on an argument or input field of a field
        returning one type, so the walk's argument gate went too. `ChildLoadQuery.read` throws on any
        other child read over participants the store holds back, naming the refusal that keeps each
        reason out: a routine's or a service's rows of several types, a `@pivot` returning a union,
        and a routing by the parent row's tenant, which has no first key of the field to fan out by.
        A child over participants checks a node-id argument its participants decode as more than
        one node type as the root does (Alf, 2026-12-31: "Yes, give the child the same guard."): an id
        no participant decodes is the client error naming them, as the `@nodeId` reference promises
        for any field over participants, where the child answered an empty list. Whether an argument
        is told apart by its type is the stored `graphitron_occurrence_node_id_several_types`, which
        the root counted again in Java; root and child read it through one `RootQuery.dispatches`,
        and the walk's decode coverage leaves every field the store owns whole to the store.
        Root and child over participants on tables of their own now read the same facts and render
        through one renderer. `ParticipantsQuery` is the one store read of a field's participants,
        one `Member` each in rank order (type, table, condition method, selection, bound) with the
        node-id dispatches; `RootQuery.MultiTable` and the child's page (`PageValues.OnTables`) both
        hold it, and the child's `OnTables` adds only each participant's lift path, by participant.
        `ParticipantsPage` builds every participant's statement, the order and cursor columns and the
        page request once, a sealed `Scope` (`Root` with its order slots, `Child` with the paths)
        telling where rows are read from; `root` and `child` keep only their framing.
        `ChildLoadEmitter`'s own participant renderer is gone. `ParticipantsPageExecutionTest`
        compiles and calls both scopes over `scenarios/participants-page`. In the deletion commit
        after it, `RootQuery.Branch` folded into `ParticipantsQuery.Member`, one record per
        participant, and the child keys each lift's path by the participant it lands as, its
        reconciliation checks of facts the store already holds (a participant's lift lands on its
        table; every such lift is a participant's) gone; the load's own check of a path per
        participant its page selects is the one left.
        Split in two landings by the R1274 session (2026-12-29). The first is the list and the
        single child over participants: one load with a branch per lift in `ChildLoadQuery`, a
        narrow `UNION ALL` of rank, type name, key and index per branch and a typed lookup per
        type in `ChildLoadEmitter`, the condition per participant through the method
        `ConditionUnitRenderer` already writes for each binding table, `TABLE_PARTICIPANTS`
        narrowed to connections, and the walk's batched list branch and
        `MultiTablePolymorphicEmitter.emitBatchedListMethods` deleted. The second is connections:
        `TABLE_PARTICIPANTS` goes whole and the walk's batched connection branch with it. The
        walk's multi-table root does not read the rank with the first landing: the root orders
        and builds its cursor on `__typename`, so the rank would change the cursor text a client
        holds, which a child list, having no cursor, does not need. The planner's plan to change
        it in the second landing as breaking is withdrawn (Alf, 2026-12-29: "Dette er ikke en
        trygg endring. Jeg mener jeg nylig gjorde en analyse av dette sammen med en annen agent.
        Vi må være bakoverkompatibel med det som virker i Graphitron 9.4 (se tags i
        gitlab.sikt.no/fs/graphitron)."). The analysis is R1279's "A baseline against 9.4.4":
        the reference is 9.4.4 (tag `v9.4.4`, `cd5d7c73`) and not the walk, and a multi-table
        interface's cursor there is a shape of its own, `{"typeName": ..., "fields": [...]}`,
        ordered by type name and then key. So a connection over participants, a child's and the
        root's, writes and reads a cursor carrying the type name, and orders its participants as
        9.4.4's order on the type name does. The rank orders the branches only where it is shown
        to give that same order, the collation 9.4.4's SQL ordered under against the rank's
        character codes; otherwise the type name orders as before.
        Bounded by Alf the same day: "Det viktige med markører er at vi støtter gamle. Vi er fri
        til å utstede nye. Her er det naturlig å tenke en form for versjonering eller lignende.
        Dette mener jeg forøvrig er out of scope for arbeidet vi gjør nå. Videre mener jeg at
        walken trolig gjør markører feil." So reading old cursors, by a version or the like, is
        R1279's and not this node's, and the baseline test is not the second landing's first step.
        This node does not make that work larger: the root's cursor and order are not touched
        here, and wait for L5 and R1279. Tightened by Alf, the planner having read the first
        statement as leaving a child's connection free to cut a cursor of its own: "Jeg mener vi
        ikke bør endre utseende uten å innføre versjonering og at vi derfor bør søke bakverk
        ikke gjøre en brytende endring på nåværende tidspunkt." ("søke bakverk" as transcribed,
        read as backward compatibility.) And, the planner having then held the store to the walk:
        "Bare for å være veldig tydelig: 9.4 er autorativ. Walken er uviktig. Storen skal følge
        9.4." So the reference for every cursor and order the store cuts is Graphitron 9.4
        (`v9.4.4`, `cd5d7c73`; `v9.4.5` leaves the multi-table generator as it is) and never the
        walk: where the two agree it is chance, and where they differ the store follows 9.4. A
        connection over participants, a child's as the root's, cuts 9.4's cursor, the base64url
        of `{"typeName": ..., "fields": [...]}`, reads it as 9.4 does, and orders as 9.4 does,
        the type name as a text literal the database sorts and then the row's place within its
        type, with the seek `typeName >= cursor's` and the key compared in the matching branch
        alone (`FetchMultiTableDBMethodGenerator`, `QueryHelper`). The second landing's test
        holds the store to that: the cursors and page order 9.4 gives, for a first page, a page
        after a cursor inside one type and one at the edge between two, run on 9.4 where it can
        be and else written off the tag's code and said to be read, not run. The first landing's
        list order is checked against 9.4's list branch the same way before it lands. A version
        and new cursor forms stay R1279's, and where the walk departs from 9.4 it is reported
        there. A form the store cannot page as 9.4 does not land. The first landing was corrected on the same ruling before it landed (R1274 session):
        a child list over participants orders on the key and then `__typename`, the database's
        comparison of the text as the walk did, and the rank orders the branches inside
        `ChildLoadQuery` alone, where nothing sees it.
    * **The inline discriminated child is the load.** `done` (2026-12-29, `bdf35e165b`): answer-neutral,
      it landed ahead of the flip under ruling (4) of 2026-12-29, the walk's fetcher having had no
      presence collapse; the `SINGLE_RECORD` exclusion skips a discriminated participant, and the
      three walk helpers are deleted. The filter refusal it leaves is owed under "A child read inline
      is emitted from the store". Its plan: R1274's landing 7j: the inline discriminated child steps
      aside: the store already states it as a child producer, so it is the load of 7i, and
      `buildTableInterfaceFieldFetcher` with `buildJoinPathCondition` goes once its last reader has;
      a single inline discriminated child flips with every single child in one commit (AJ). A
      `feat`: one statement per parent becomes a load.
    * **A child routed by a column on its parent row is loaded.** `done` (2027-01-02). The tail of
      R1274's landing 7i, ruling AP. The store half landed with "A path whose first hop lands on a
      key is loaded by the store" (2026-12-30): `TENANT_SLOT`, its rule, enum value and CHECK value
      are gone, `ConnectionQuery` reads the `PARENT_ROW` slot's place in the parent's key and
      `FrameConnections.childRouted` renders the load per tenant present
      (`FrameEmitter.Connection.ParentRowRouted`), executed by `TenantDivinedRoutingExecutionTest`.
      The walk's tenant-slot child reads had no caller left and are deleted: `TenantDslEmitter`
      whole, the connection key `TypeFetcherEmissionContext` held for its
      `readsHandedDownKey` and the `connectionKeyShape` parameter `TypeFetcherGenerator.generate`
      threaded through for it; the owned-connections class name is now read off
      `ConnectionRuntimeClassGenerator.ownedConnectionsClass`, the class that renders it.
      `TenantBinding.ParentRowBound` stays, the tenant fold still deciding refusals with it, and
      goes with `TenantBindingIndex` under "The generator builds no schema". Not covered by this
      node and still refused: a nesting-type field routed by its parent's row,
      `TENANT_FAN_OUT_NESTED_UNSUPPORTED` (Alf, 2026-11-15), filed as R1312
      (`nesting-field-routed-by-parent-row-tenant`).
    * **"No key" is no row.** `in progress` (the R1274 session, 2026-12-31). A producer taking keys
      off its parent's value is a row of `graphitron_occurrence_source_key_subject`, the supertype,
      with its basis (selected, handed, member, service) and the table its keys would be a key of;
      `graphitron_occurrence_source_key` is the keyed subtype, `key_constraint NOT NULL`, its table
      its subject's by a composite foreign key. The four rule files fill one wide stage, the subject
      and the keyed rows both derived from it, so the key is chosen once.
      `KEY_TABLE_WITHOUT_PRIMARY_KEY` moved to occurrence-bindings as a subject with no keyed row, and
      the readers lost their empty-constraint branches. `KEY` now means "not a subject", so a
      condition-only first hop off `stint` is refused at the field and no longer held back. Of the
      backstops over the exclusions, `CHILD_READ_PARTLY_LOADED` and `VOUCHER_GUARD_TARGET_UNSUPPORTED`
      still reach a path through a routine under `stint` and keep it as their example;
      `TENANT_FAN_OUT_NOT_LOADED` is deleted, since every remaining `KEY` class is refused for fan-out
      already as far as a fact document can show: the fan-out rule excludes routine paths and
      `TENANT_FAN_OUT_ON_ROUTINE` refuses them. The architect's handover (2026-12-31) found no fan-out
      refusal proven for a source over several tables or a handed record whose path finds no start,
      and no valid schema reaching the arm through either was found; the census of those two classes
      below checks their fan-out too. Also from the handover: the subject's identity holds its key
      table, pruned leaf to root and merged root to leaf, and its grain named the routine exception
      until Alf refused that shape (2027-01-01).
    * **The exclusions `LOOKUP`, `ROUTINE` and `KEY` hold nothing.** `in progress` (the R1274
      session, 2026-12-31). `LOOKUP` is gone. `ROUTINE` is gone: it was mis-scoped, firing on any
      write or call producer over participants a discriminator tells apart, which the read rule
      admitted though their rows are their frame's and no reader acted on the row (a query-root
      `@routine` over an interface is `POLYMORPHIC_RETURN_UNSUPPORTED`, a child `@service` with
      participants `SERVICE_CHILD_POLYMORPHIC_UNSUPPORTED`). The read rule's discriminator arm now
      admits only a select or a lookup, and `defects/polymorphic-routine-or-write-return` pins that
      `Mutation.insertContent` is no read. `KEY` is a producer no source-key rule states: a handed record whose
      path finds no start, a source over several tables, or an object whose class has no member
      for the key (`NO_KEY_FROM_PARENT` when it reads over participants, on tables of their own or told apart by a discriminator). Each is taken or refused by a stored defect, so none
      is left to the walk. The architect's advice (2026-12-31): split `KEY` by cause rather than
      answer it with one code. "'No key' is no row" went first and took the condition-only first hop
      off `stint` out of `KEY`. A path stepping through a routine under a parent with no primary
      key is refused (Alf, 2027-01-01) as `KEY_TABLE_WITHOUT_PRIMARY_KEY`: the selected rule's
      routine exception is gone, so such a producer is a subject with no key, and the split and
      connection forms no longer reach the throw in `ProjectionEmitter.emitEvery`
      (`CHILD_PRODUCER_COLUMNS`) the sidekick found; `defects/key-table-without-primary-key-routine`
      pins the four forms, the inline read its near miss. The census had found the shape nowhere but
      two fact documents. `CHILD_READ_PARTLY_LOADED` and `VOUCHER_GUARD_TARGET_UNSUPPORTED` now take
      their examples from an object whose class has no member for the key. The architect's handover
      (2027-01-01): keep those two arms and `NO_KEY_FROM_PARENT` until `KEY` holds nothing, then
      delete the three together with their documents as the exclusion relation empties; the voucher
      example is reached only beside `VOUCHER_GUARD_WITHOUT_ACCEPT` and `VOUCHER_ACCEPT_UNGUARDED`.
      Whether any valid schema still reaches `ProjectionEmitter`'s `CHILD_PRODUCER_COLUMNS` for a
      source with no primary key is for the census too; its javadoc names that cause. Answered
      (2027-01-01): none does, and the reason is now an invariant throw naming
      `KEY_TABLE_WITHOUT_PRIMARY_KEY`. The census (2027-01-01, every fact
      document's store read at once, and the example) finds no handed record and no source over
      several tables among the `KEY` rows: a child of an interface or union over several tables is
      read per participant, one table each, and none reaches `KEY`. Every `KEY` row in the corpus is
      refused at its own field (`NO_KEY_FROM_PARENT`, `ROUTINE_STEP_UNDER_OBJECT_UNSUPPORTED`,
      `PIVOT_SLOT_DIRECTIVE`), save in the deliberately broken `defects/entry-family-bare`. The one gap the census found, a child over participants a discriminator tells apart under an
      object whose class has no member for the key, is closed: `NO_KEY_FROM_PARENT`'s read-admission
      arm now matches every participant (`defects/no-key-from-parent-discriminated`), and the
      generator's safety net throws on any held-back read over participants. No accepted graph
      now holds a read back, so `graphitron_occurrence_read_exclusion` is gone with its readers
      (`ReadAdmission.Exclusion`, `ConnectionQuery`, `ChildLoadQuery`'s `Loads.excluded`), and the
      backstop arms go as second findings that tell the author nothing new: `CHILD_READ_PARTLY_LOADED`
      with its code, and `VOUCHER_GUARD_TARGET_UNSUPPORTED`'s read-admission arm (the code stays, the
      fetchers stage's refusal of a marker on a union, a plain interface or a `@service`).
      `NO_KEY_FROM_PARENT`'s participant arm reads the source key's absence directly. The walk's
      load of child reads is gone too, as a commit of its own: every batched child in the example
      is a store load (95 of 95), so `TypeFetcherGenerator`'s two batched arms throw as safety nets,
      no launcher row is minted for a child (`Launch.BATCHED_CHILD_CATALOG`, `Invocation.Batched`,
      the correlated `LaunchSource` arms and the batched glue go), and the machinery only those arms
      reached is deleted: `BatchedRowsFragments`, `SplitRowsMethodEmitter`, `DataLoaderFetcherEmitter`,
      `RowsMethodCall`, `KeyRestriction`, `BatchedGlueQuery`, `BatchKeyField.emitsSingleRecordPerKey`,
      the key-extraction family in `GeneratorUtils` and the walk's loader-name and voucher helpers in
      `TenantDslEmitter`. The walk's `FieldBuilder` refusal of a free-form DTO parent goes with the
      walk.
    * **The walk's joined-table route is deleted.** `done` (2027-01-01). The walk holds a participant
      on a table of its own as no participant of its interface: `TypeBuilder.buildParticipantList`
      skips it, and it is classified as an ordinary table type with its own `$project`, which is what
      the store's lookups call, its alias namespace bare as before. `ParticipantRef.JoinedTableBound`,
      the `ParticipantRef.TableBacked` capability it shared with `TableBound`, and
      `TypeBuilder.resolveJoinedTableParticipant` with its three walk refusals are deleted; the store
      resolves the join on its own terms and refuses as `PARTICIPANT_JOIN_UNRESOLVED`,
      `PARTICIPANT_JOIN_AMBIGUOUS`, `PARTICIPANT_REFERENCE_NOT_AN_IDENTITY_JOIN` and
      `PARTICIPANT_REFERENCE_ON_SHARED_TABLE`, so a join the store accepts (a foreign key covering a
      unique constraint of the participant's table, or one no inherited field's `@reference` names) is
      no longer refused by the walk. Ruling M's interim filter, `DiscriminatedPageQuery.pageOnlyParticipants`
      and the page-only filter in `GraphQLRewriteGenerator.capturedFrom`, goes with the refusal it
      silenced, which also removes round 5's fault (it hid every walk error at such a type).
      `DiscriminatedPageQuery.joinedRoutes` is not deleted but widened, on the principles architect's
      reading that the runtime type resolver still needs every value's member: it is
      `DiscriminatedPageQuery.discriminatorRoutes`, read off `graphitron_discriminated_participant`
      for every member of every discriminated container, and the schema class routes from it alone,
      the walk's half of the routing deleted. `JoinedTableReprojection`, `LaunchSource`,
      `DiscriminatedTableFragments`, `BatchedRowsFragments.joinedDetailJoins` and
      `discriminatedReentrySource` went in earlier landings (Alf, 2027-01-01: "Delete" for the
      reprojection). R752 is discarded with it; R1253 is unaffected. Checked: the union root
      `scenarios/discriminated-root-order`'s `toldSubjects` over `Person` and `AppAccount` never took
      the joined branch (a union has no interface table) and reads as before; the test tier and the
      execution tier pass with routing from the store.
      The next landing (2027-01-02) dropped what the walk's discriminated leaves still carried
      for no reader: `discriminatorColumn`, `knownDiscriminatorValues` and `participants` on
      `ChildField.TableInterfaceField`, `ChildField.BatchedTableInterfaceField` and
      `QueryField.QueryTableInterfaceField`, with `FieldBuilder.knownDiscriminatorValues`, and the
      no-op `GraphitronSchemaValidator.validateParticipants`. The type-level participant lists stay:
      `TableInterfaceType`'s feeds the cross-table index and the alias namespace, and
      `InterfaceType`'s and `UnionType`'s are built by `TypeBuilder.buildParticipantList`, the pass
      that refuses a non-table member, and are left to whoever retires that pass.
  * **L5. A multi-table page is a narrow `UNION ALL`, then its participants' lookups** `done` (audit 2026-12-30: `ParticipantsPage.root` renders it), on
    "A root over several tables is rendered from its own query" and the participant decision in "The
    projection units are rendered from the store". An interface or union whose members live on tables of
    their own (`recognized_by = TABLE`) reads a narrow `UNION ALL`, one branch per member table, answering
    the per-row shape the joined-table page answers (its position, discriminator, the participant's key
    positions and the page-resident columns); each participant's projection is then a follow-up batched
    lookup, not joined to the page (Alf, 2026-12-16, replacing the ruling of 2026-12-03). The lookups,
    which read `(idx, key positions...)` off a page row whatever page produced it, are on trunk (R1274's
    landing 5) and are reused unchanged. The keyed, per-parent page of a multi-table child, connection,
    list or single, is R1274's landing 7k (Alf, 2026-12-18), plugged into its keyed child page body as a
    page source, so L5 is the root's page. `PolymorphicLiftQuery`'s per-participant statements go with
    whichever lands last.
  * **L6. The lift after a service or a write reads through the keyed derived table** `open` (audit 2026-12-30: its blockers are in; the `MERGE` design is not written, and it frees no walk code), on
    L2 and "A DML write's fetcher is emitted from the store". An `UPDATE` or `DELETE` returns `idx`
    from the input's derived table. An `INSERT` cannot through `RETURNING`; `MERGE ... RETURNING`
    names the source's `idx` from PostgreSQL 17 (Alf, 2026-12-04). Tried on PostgreSQL 18.7, 2026-12-04:
    it returns each input's `idx` with the row it wrote for a `GENERATED ALWAYS` identity, a default
    `uuid` in a composite key, a key a trigger fills, a partitioned table and an updatable view, and
    10,000 rows mapped back without a miss. jOOQ 3.20.11 has no `returning` on `MERGE`, so the
    statement is jOOQ's `mergeInto` inside a `resultQuery("{0} returning {1}", ...)` template, coerced
    to typed fields. Two input elements naming one row are refused at the fetcher (Alf, 2026-12-04):
    a plain `UPDATE` applies one of them silently, while `MERGE` fails the statement with "cannot
    affect row a second time", which the fetcher reports. A re-read in the same statement does not see
    the merged rows, so the lift is its own statement keyed on the returned `idx` and key. A write
    with several input rows, insert, update or delete, answers in its input's order, by that `idx`.
  * **L7. A self-referencing hop's reverse direction has its column key row** `done` (`81750d5ff1`).
    `graphitron_join_path_step_column_key` has no row for `Category.children`'s step, category back
    to category on `parent_category_id`, whose columns on the departure are category's primary key:
    `field-key-row` holds 3 rows across its 4 `Category` steps, the forward hops' alone. Its reader is
    the producer lift rule's one-hop key `t`, under a row graphitron selected, which for this step
    finds nothing and falls through to the source's primary key: the same key and origin today, by
    the fallback rather than by the step's own fact.
  * **`@asConnection` on a field under a handed result is refused** `done` (`ade0f19580`). A child
    connection whose rows are lifted off a result graphitron was handed, a service's, a write's or a
    routine's, has no query graphitron owns to page; it is refused as
    `CONNECTION_UNDER_HANDED_RESULT`, the case being `Occupants.addresses` in
    `facts/defects/connection-under-handed-result.graphqls` and `facts/undecided/type-backing.graphqls`.
  * **A root field returning one row by a non-unique key is refused** `open`. The ruling below the
    root (`code-generation-triggers.adoc`) is extended to roots on trial, to see which of our schemas
    it hits before it ships. Such a field is a keyed select, not a lookup (L8).
  * **L8. A lookup is a plural identifying field** `open`. A field that takes a list of keys and
    answers a list in the same order, at the root or under a parent, is a lookup, as is a write with
    several input rows; a field taking one key is a keyed select. The two re-reads the store calls
    `LOOKUP` today are lifts, which the source's basis already states: a handed record's and a
    payload's returned keys (`fetchers/graphitron_producer_candidate_rule.sql`, the record-backed
    parent arm and the `RECORDS` arm). Those arms go, `@lookupKey` and `Query.node` make a lookup
    only on a list, and `RootQuery`'s admission of a single-record lookup goes. The field-grain
    producer relations are R876's; this node changes what their rule assigns, and the occurrence
    readers that test `kind IN ('SELECT', 'LOOKUP')` under a child are left reading `SELECT`.
  * **L9. A plural identifying child field is loaded** `open` (audit 2026-12-30: child lookups are loaded; what is left is L8's relabelling), on L3 and L8. Every parent in the
    batch has the same argument list, so the loader holds it once; the statement reads the parents
    from `VALUES (idx, parent key...)`, joins the argument's keys with their positions, and orders by
    parent, then position.
  * **L10. Whether graphitron runs a query is read off the basis** `open`. Each place that decides it
    reads the source's basis rather than inferring it: the producer kinds `LIST_ORDER_UNDETERMINED`
    lists (`graphitron_occurrence_read_order_entry_defect_rule.sql`), `ERRORS_IN_A_ROW`
    (`graphitron_occurrence_result_shape_entry_defect_rule.sql`), the Mutation-root stand-in in
    `graphitron_occurrence_ordering_choice_rule.sql`, and `CONNECTION_UNDER_HANDED_RESULT`. No
    relation changes.
  * **L11. A path step's written and inferred keys are one relation** `done` (`b4802fbf64`).
    `graphitron_join_path_step_key` and `graphitron_join_path_step_inferred_key` have one key and one
    payload and every reader coalesces them, so they become one relation with a kind column, written or
    inferred. Its writer is `Steps`; its readers are the to-one and participant-detail rules,
    `LiftQuery`, `RootQuery`, `ReferencePathFanout` and the MCP's `SchemaQueries`.
    `fact-model.adoc`'s list of step subtypes and `SupertypeSignatureGateTest`'s note keeping them
    apart change with it, as do the fact documents claiming either.
  * **L12. A deprecated relation is marked, and no emitter reads one past a frozen roster** `open`.
    A meta relation states that a relation is deprecated, one row each, keyed to `meta_relation`,
    with the relation that replaces it where one exists; a relation without a `meta_relation` row is
    declared first. A gate scans `graphitron/src/main/java` for the store relations the emitters read
    and fails on a deprecated one not on its roster, which only shrinks. Marked: the field-grain producer family (`graphitron_producer`, `_routine`, `_write`,
    `graphitron_fetcher`, `graphitron_result_pivot`), `graphql_poly_member`,
    `sql_name_matched_key_column` and `graphitron_argument_reachable_input`. A relation an item still
    has undecided is left to that item. This item makes a relation possible to delete; the item that
    owns it deletes it.
  * **L13. The emitters read the occurrence producer, not the field's** `blocked`, on L12.
    `ConditionQuery`, `ProjectionQuery`, `RoutineWriteQuery`, `OutboxQuery` and `ConnectionsQuery`
    move onto `graphitron_occurrence_producer` and its subtypes, and the roster shrinks with each.
    `ServiceEmission`'s read of `graphitron_fetcher` wants every fetched field, readers included,
    which no occurrence relation states yet; that is decided here.
  * **L14. A lift is the keyed continuation behind every cut, ours or a service's; a split is where
    graphitron cuts and decides what the parent carries** `done` (`4846ca9b23`). A split query is a
    split followed by a lift; a record handed over is a lift with no split of graphitron's, the
    service or write having cut, so the parent carries only its primary key. The lift's key is the
    first key on the path whose columns the parent carries. The handed lift rule drops its
    reachability limits: a path off a handed table record takes any first step, written or inferred,
    with a condition or none, back to the record's own table included, keyed on the record's
    primary key with source origin; an empty path stays the re-fetch with target origin.
    `NO_KEY_FROM_PARENT` is raised only where no primary key is held. The classifier parses a
    handed path as a selected one and keys it on the primary key, through the parent's own row
    where the first hop does not leave by that key. A lookup is not a lift: its keys are the
    arguments, conditions on the target.
  * **L15. A cut graphitron decides writes a sentinel in the field's slot, and one fetcher returns
    the value or loads** `open`. Where graphitron cuts, a split, a child connection, a voucher guard
    or a tenant fan-out, the projection writes into the field's own slot a sentinel carrying the
    key the lift needs, in place of the value, and the field's fetcher returns the value or loads
    on the sentinel's key. The key travels in the slot, so the parent projects no key columns for
    its child (`ProjectionQuery.liftColumns` and the split key derivations go); the store states
    per edge only whether it can be cut and the key, a field read off a handed record takes its
    key from the record's primary key, since graphitron wrote nothing into that result, and a call
    under a projection loads on the sentinel the same way.
  * **L16. The projection's depth guard cuts instead of refusing** `blocked`, on L15. Past a
    configurable depth, counted from each producer's start, the recursive projection writes the
    sentinel where `TableAliases.MAX_DEPTH` refuses today, so a statement's size is bounded and the
    query's depth is not; only an edge on a recursion can be cut this way, which the store derives.
  * **L17. Each table-bound type has a `$lift` beside `$project`, and every lift calls it**
    `blocked`, on L15. `<Type>.$lift(...)` builds, without running it, the statement from a batch of
    keys `VALUES (idx, key...)` joined to the type's table, `$project` for what it selects, ordered by
    `idx`; the loader runs it. A target lift is keyed on the type's own primary key, from keys or
    from table records, which a handed record reduces to; a source lift is keyed on the key a
    foreign key of the type's table references, and answers many rows per key. The two are the
    lift's origin, `TARGET` and `SOURCE`. The hops before the last are walked where the sentinel is
    written, so no lift walks a path, and a write's returned keys, `Query.node` and a lookup by
    primary key call it too.
  * **L18. A self-referencing step's reach follows the side its columns leave on** `done`. Half the
    premise held. The store was right: a step from a table to itself has its column pairs oriented by
    the occurrence's cardinality (`Steps.keyColumns`), a single-valued field toward the row the key
    points at and a list or connection back to the rows pointing here, as the walk always did, and
    `graphitron_join_path_step_to_one_rule.sql` reads that orientation. The emitted join was not: a
    lift joined every hop riding a key on the key's constant, and on a key from a table to itself
    jOOQ's `onKey` picks the side, walking to the parent whatever the store stated. Every lift hop now
    joins on the store's column pairs, naming the alias it leaves from, so the store's orientation is
    the only one; `LiftQuery.Keying`, the key-constant columns `LiftQuery` read for it and its refusal
    of a key with no published constant are gone, and no store emitter calls `onKey` (architect,
    2026-12-18, over a shape that kept the constant where the table was not rejoined, which also missed
    a later hop leaving a table the statement holds twice). The walk's renderers
    join the same way since R1245. A single-record routine write rides every such step forward
    in the store too, so `ROUTINE_WRITE_PATH_FANS_OUT` was never reachable through one; the fault was
    a list write whose path ends on the key, which read the parents where the store states the
    children. Pinned by `LiftReachExecutionTest` over `facts/scenarios/routine-write-reach.graphqls`,
    whose `filmCategoryChildren` answered `Genre` before, and by `facts/scenarios/field-key-row.graphqls`
    claiming each of `Category`'s steps' reach. Whether a written step should be able to state its
    direction, which a list reached through another step's fan-out cannot today, is R1280.
  * **L19. A path's reach is stored once, at the path's grain** `done`, by R1274 ahead of the rest of
    its landing 7i, agreed with R1110, whose refusal of a single-valued field over a path reaching several rows by a key (`SINGLE_VALUE_PATH_TO_MANY`) reads `graphitron_join_path_fan_out`. Each step states why it reaches what it
    does, `graphitron_join_path_step_reach` (`KEY_ONE`, `KEY_MANY`, `CONDITION`, `ROUTINE`), total because
    its rule selects every step and its `NOT NULL` reason lets no row go without one: a table's primary key ridden to itself, which stated nothing before, reaches
    one row, and a step calling a table-valued routine reaches the set the call returns. Each path
    states `graphitron_join_path_reach`, its reach (`ONE`, `SEVERAL_BY_KEY`, `UNJUDGED`) and apart
    from it whether a condition filters it, since a filtered path reaching one row still reaches at most
    one; and, where a key fans it out with no condition of its own, its subtype
    `graphitron_join_path_fan_out` names that step. `graphitron_join_path_step_to_one` and
    `LiftQuery.Hop.toOne` are gone: the lift's slot is `reach = ONE` and unfiltered, its order adds the
    terminal key wherever the reach is not `ONE`, and `ROUTINE_WRITE_PATH_FANS_OUT` reads the fan-out
    step, so a single-record routine write through a key step carrying a condition is accepted, the
    condition being the author's word that one row is meant (R1110's ruling 2); a condition keeping
    several rows breaks the word and the read refuses it with jOOQ's `TooManyRowsException`, the root
    single by `fetchOptional` and a slot of the lift's scatter on a second row, so no row wins silently.
    A step joined by a condition is the condition's whether or not an overload settles, and a condition
    beside a key that settles on none leaves the key fanning out, so such a single draws the fan-out
    beside its own `CODE_REFERENCE_METHOD_NOT_FOUND`, both true of what was written. Pinned by
    `scenarios/join-path-step-reach`, one case per reason, `scenarios/routine-write-reach` with
    `LiftReachExecutionTest`, and `defects/routine-write-path-fans-out`'s near misses. L3's source lifts
    are its third reader.
  * **L20. A key wider than jOOQ's typed rows works for every producer that lifts** `done`. Alf ruled
    2026-12-27 that such a key works rather than being refused, superseding the defect this node
    first proposed (architect, 2026-12-16). R876's session C made `KeyedValues` build a `RowN` per
    position past `KeyedValues.MAX_KEY_COLUMNS`, `KeyRecord` read a key cell by column past jOOQ's
    typed degree, and the order carrier seek untyped rows; `SERVICE_KEY_TOO_WIDE_UNSUPPORTED` and
    `LOOKUP_KEY_TOO_WIDE_UNSUPPORTED` are gone, pinned by `WideKeyExecutionTest` over
    `nodeidfixture.too_wide` and `too_wide_child`. The root re-reads read their keys through
    `KeyRecord` once the fold renders them by `ChildLoadEmitter`; the wide write's execution test is
    the fold's.
  * **L21. A child page off the records a child-position service or `@externalField` hands is the store's lift**
    `open`. Since R1228's payload step the store states a given start for these pages (Alf, 2026-12-25:
    every producer whose output is given starts at the handed table, at the root or under a parent),
    pinned by `facts/scenarios/child-service-lift.graphqls` (`Language.filmCards`, `Inventory.filmCard`);
    the walk's `ChildField.BatchedTableField` still renders them, joining the handed keys straight to
    the first hop's table and honouring neither the stored start nor the lift's answer. They move onto
    `LiftQuery`'s population and `LiftEmitter`, and `ChildServiceLiftExecutionTest`, green under both
    rules today, then tells them apart. The walk's `LOAD_MANY` (`DataLoaderFetcherEmitter.dispatchCall`, keyed by
    `buildProducedRecordsKeyMany` and `buildAccessorKeyMany`) also still leaves a miss out of a list a
    service fills on a payload and of a class-backed accessor list, against the 2026-12-25 ruling that
    every handed record answers in its own place; `handle-services.adoc` and `service.adoc` state the
    exception and `ServiceListGapExecutionTest` (`carrier_*`, `nullableElementCarrier_*`,
    `errorsCarrier_*`, `accessorMany_*`, `idCarrier_*`) pins it. It goes when these lists move onto the
    store's lift, and the caveat with it.
  * Not tested by the spike, each owed by the node it lands in: tenant fan-out and handed-down
    connection keys, a `@condition` or a `@routine` as the first hop, composite, converter-bound and
    enum keys, nested loads, `BatchSizeLimit` splitting, cursors from the `LATERAL`'s columns, a
    per-parent `totalCount`, and multi-table polymorphic paging.

### `generate` renders from the store and the emitted schema `open`

`generate` renders the emitted schema (the schema as written plus what graphitron mints into it
at capture) and the datafetchers from the store, writes a file only when its content changes and
sweeps a file no longer produced. It opens no store, captures nothing and builds no schema of its
own, so its output is fixed by the store, the emitted schema and the run's configuration.


* **The generator builds no schema** `blocked`, on "No emitter reads a leaf". The walk goes with
  `KeyNodeSynthesiser`, `ConnectionPromoter`'s expansion, what is left of `AttributedRegistry`,
  `FederationLinkComposer`'s rewrite of the written schema and the walk's reflective `JooqCatalog`,
  whose per-lookup scans cost a sis dev round about 8 s. `EmittedRegistryAgreementTest` goes with
  `ConnectionPromoter`. The schema `ConnectionPromoter.rebuildAssembledForConnections` rebuilds has two
  readers left inside `GraphitronSchemaBuilder`, `rejectUnregisteredScalarReferences` and
  `EntityResolutionBuilder.build`, besides being handed on in `BuildResult`; each is served from the
  store or goes before the rebuild does (taken over from R10).
  * **The authored pagination default change is announced** `open`. When the walk's schema stops
    shipping, an authored `first` no longer gets the page size as its default; the manual or the
    changelog says so.
* **The shadow tests go with their walk side** `blocked`, on "The generator builds no schema". `RoutineSpentInputShadowTest`
  and `NodeTypeShadowTest` are deleted.
* **A generated helper's name cannot collide with a field's fetcher** `open`, for what is left.
  Landed (`7657bc297`): a fetcher class's helpers are named by `FieldHelperNames` as the field's
  name, a `$` and a part, which no GraphQL name may hold, so none can be a neighbouring field's
  name: `Call`, `Lift`, `<Type>$Lift`, `Load`, `Rows`, `Record`, `Cells`, `Answer`, `Written` and
  the outbox names. The fault it fixed: a field `createFilmPayload` beside a field
  `createFilmPayloadCall` generated two members of one name and the class did not compile
  ("reference to dataFetcher is ambiguous"), measured with two `INSERT` fields on `Mutation`,
  2026-12-28. Left: `rows<Field>` and `<field>OrderBy`, which the walk still writes, go with it,
  after which the refusal of two fields differing only in the case of a first letter (`films`,
  `Films`) can loosen; and the fixed name `graphitronContext` is not covered, so a field of that
  name would draw "already defined", read and not run.
* **A `@mutation` outside the `Mutation` root is refused** `done` (`a2de34de23`, breaking). Ruled by
  Alf on 2026-12-29: "Ja, mutation skal kun fungere på mutation-roten, og den er en rotnode."
  `MUTATION_MISPLACED` is raised at the `@mutation`, in `directive-applications` beside
  `MUTATION_WITHOUT_VERB`, on a field of any type but the one `graphql_root_operation` binds as
  `MUTATION` (read off the field definition the application is written on, as
  `SERVICE_TRANSACTION_OUTSIDE_MUTATION` reads it), a type nothing reaches included.
  `defects/mutation-misplaced` holds four cases: a `Query` field, a `@table` type's field returning
  a scalar and one over a `@reference`, and an unreached type's field, and nothing on `Mutation` or
  `extend type Mutation`; `scenarios/producer-root-by-binding` no longer carries `Query.addFilm`.
  Guidance page and a constraint on `directives/mutation.adoc`.
* **The corpus goes** `blocked`, on "The shadow tests go with their walk side". The corpus
  documents and `CorpusStore` are deleted, each reader becoming a fact document or going with the walk
  it tests; `CorpusExpectations` and `CorpusDocuments` stay, the fact documents' assertions and loader.
* **The generator's inputs are values** `open`. `GraphQLRewriteGenerator` takes a `StoreHandle`,
  the `CapturedSchema` and the run's configuration, and its constructor over `CapturedGraph` goes.
* **The generator writes nothing to the store** `blocked`, on "The generator builds no schema". The
  dev loop loads the generator's own findings through `ReportFacts`, the walk's refusals into
  `rejection_validation_error` and its advisories into `build_warning_`, so a reader that never
  generates (an MCP server that only captures) sees neither; each becomes a defect a stage writes
  from captured facts, and `ReportFacts`, `RejectionFacts`, `BuildWarningFacts` and the `rejection_`
  arm of `diagnostic` go (Alf, 2026-12-19: the generator is not allowed to write to the store).
  * **The walk's refusals and advisories with no stored defect are listed** `done` as a list,
    measured on `73883ede5` (2026-12-29, the sidekick; no code changed), `open` for the gaps below.
    Every schema runs through the whole generator, so a gap is a schema the store accepts and the
    walk refuses. All 414 schemas of the test suite the walk refuses or warns on were run, with
    witnesses written for the rest; a dead site rests mostly on reading. Of 201 sites in `rewrite`,
    134 are gaps, 46 covered by a stored defect, 20 dead and 1 unknown
    (`GraphitronSchemaValidator:433`, an array in a DataLoader key, the catalog holding no such
    key); many gaps share a rule. The witnesses and the table by site are in the sidekick's
    container and come with each node as it is taken. Line numbers are of `73883ede5`: FB
    `FieldBuilder`, SB `GraphitronSchemaBuilder`, V `GraphitronSchemaValidator`, TB `TypeBuilder`,
    NL `NodeIdLeafResolver`, RD `RoutineDirectiveResolver`, SC `ServiceCatalog`, TI
    `TenantBindingIndex`.
    * **A field read off a getter of a service's object keeps its filters, and refuses a condition
      on its path** `done` (`c6694b68e`, breaking). Before it, where a field took its records from a
      getter on an object a `@service` returns, every filter on the field was lost: run against the
      database on 2026-12-29, `language(name: String): GlobalLanguage` in the payload of
      `rateFilmsWithLanguage` answered `English` to `language(name: "No such language")`, the field
      having no row in `graphitron_occurrence_binding_table` since its path need lacked a start
      table. The binding is stated now, and an argument on a column, a `@condition` on an argument
      and one on the field hold, for a single value and a list (run against the database). A record
      the field's own filter excludes is left out of a list, the rest in the source's order, not
      answered null; F2 was ruled for rows that do not exist. Such a field also leaves out a record
      whose row is gone, even when the request supplies the filter no value, where an unfiltered
      field still answers null in its place; what a `@service` or a write itself returns keeps null
      in its place. Refused, ruled by Alf on 2026-12-29 ("Ja til 1. A på alle.", 1 being this
      landing): a condition anywhere on such a field's path, `PATH_CONDITION_UNDER_OBJECT`, its
      method taking two tables where the object has none to give as the first, which also closes
      `FieldBuilder:4824`; and `@lookupKey` on its argument, `LOOKUP_KEY_UNDER_OBJECT`, the key
      having been ignored before. Left standing, unruled: a path with no condition under such an
      object is ignored, a wrong key included.
    * **Four refusals ruled on 2026-12-29 are stored defects** `done` (`d0e067e10`, breaking), each
      ruled by Alf to a question put with refusing as A: "A på alle."
      `TENANT_ROW_TO_GLOBAL_UNSUPPORTED` refuses a payload field over a global table reached from a
      tenant's record a write or a `@service` handed over; a record an `@externalField` hands over
      has the same start and is not judged, unruled. `PIVOT_SLOT_DIRECTIVE` refuses every graphitron
      directive on a slot but `@field`. `PIVOT_OFF_HANDED_ROW_UNSUPPORTED` covers a table's record a
      member of a service's object holds, and a plain object nested in it at any depth, since P4 (`8c9934467`). `WRITE_RESULT_HOLDS_ONLY_KEYS` covers an `ID`
      field with `@field` in a write's payload, beside `@nodeId` and in a payload a `@service`
      returns too; a member that is no `ID`, of a payload a class also backs, is still let through,
      as before. `scenarios/write-payload-child-connection` no longer holds `languages`, whose facts
      are in `defects/tenant-row-to-global`.
    * **A child over participants keeps its filters, wherever its parent's keys come from** `done` (audit 2026-12-30: `lowerParticipantFilters` is gone, and `Address.occupantsNamed` is loaded by the store and run in `BatchedChildExecutionTest`),
      held by the R1274 session and folded into the 7k node "A child over participants on tables of
      their own is one narrow `UNION ALL` page per parent" on 2026-12-29, the getter being one case
      of a hole that page closes. Found by the R1274 session, read off a scratch fact document and
      the walk's code: the walk lowers filters per participant on root fields alone
      (`FieldBuilder.lowerParticipantFilters`), so a child such as `Address.occupantsNamed(name:
      String @field(name: "first_name")): [AddressOccupant!]!` under a `@table` parent drops its
      argument silently, and no stored defect refuses it; no example schema has such a field. For
      that child the store has everything, a binding, filter terms and a lift per participant, and
      `TABLE_PARTICIPANTS` holds it back. For the getter, `Query.occupantsBatch.occupants(name:)`,
      the participants and the argument's need per participant are there, and the field's own need,
      first hop and binding are not: the same missing path need as "A `@referenceFor` path under an
      object is followed by the store", which the R1274 session takes with it. Model preparation
      first, without `ChildLoad*`; the page then renders the filters per branch for both. No refusal
      in between (planner, 2026-12-29: work that is deleted again). Was:
      **A union or interface read off a getter keeps its filters**, held by no session.
      `OccupantsBatchPayload.occupants(name: String @field(name: "first_name"))` builds and the
      generated code never names the argument (run through the generator on 2026-12-29, not against
      a database). The candidate has `key_of` `SOURCE`, so the field gets no binding; "A field read
      off a getter of a service's object keeps its filters, and refuses a condition on its path"
      does not reach it.
    * **A list a service hands over keeps the service's order, and an order declared on it is a
      defect** `done` (`2fe77ae1d`, breaking). Ruled by Alf on 2026-12-29, first "Alle lister må
      være sortert riktig.", then, narrowing it: "Avgjørelsen gjelder ikke resultat fra service. Vi
      trenger ikke å støtte omsortering av service. Da bør vi heller gi en defect på forsøk på order
      by eller default order. En service er selv ansvarlig for sin egen sortering."
      `ORDER_ON_SERVICE` is raised at a `@defaultOrder` or an `@orderBy` on the list a `@service`
      returns, on a list a getter of its object hands over, and on a payload's list of the records
      it returned or of their ids. `graphitron_occurrence_handed_order` states which lists these
      are, and none of them states an ordering or a choice. `ORDERING_ACROSS_PARTICIPANTS` stands
      aside for a service's list, `LIST_ORDER_UNDETERMINED` for every handed list. No example schema
      field is hit. The order itself is pinned by execution tests for the root list, the child list,
      the getter's list and the payload's list. The first ruling stands for every list graphitron
      itself reads. Ruled by Alf on 2026-12-29, to the sidekick: an order directive on a list from
      an `@externalField`'s object is refused too ("1. Sortering på lister fra externalField skal
      avvises, dette er samme regel som lister fra service"), `done` (`ee7d249e4`, the sidekick's): a
      `@defaultOrder` or `@orderBy` on a list an `@externalField` answers, or on one the object it
      returns hands over, is `ORDER_ON_SERVICE`, and `graphitron_occurrence_handed_order` states
      both; and a type reached both from a service and from a table row stays refused at the field
      ("2. Behold avvisning"), although the order would hold under the row. Left standing: `ORDER_INPUT_SHAPE`, `ORDER_INPUT_LIST`,
      `ORDER_ON_LOOKUP` and the connection refusals can be drawn beside `ORDER_ON_SERVICE` on one
      field.
    * **No schema the store accepts stops the build with an exception** `done` for the shapes found
      (`45e8250fa`, `910d64da1`, `0b6e2b540`, the sidekick's, breaking). The schemas found to pass
      the store and then throw in the walk are refused by it: a child `@routine` read inside its
      parent's query with a filter, a `@condition` or a `first`
      (`ROUTINE_INLINE_FILTER_UNSUPPORTED`), or a parameter read through a list
      (`PARAMETER_MISMATCH`, `ROUTINE_ARGUMENT_PATH_UNSUPPORTED`); a member of a union or interface
      on the handed record's own table (`PARTICIPANT_ON_HANDED_RECORD_UNSUPPORTED`); a connection's
      edge or `PageInfo` read as rows (`CONNECTION_PART_READ_AS_ROW`); a `@lookupKey` input holding
      an input object, or a field only its own `@condition` reads
      (`LOOKUP_KEY_NESTED_INPUT_UNSUPPORTED`, `LOOKUP_KEY_FIELD_CONDITION_UNSUPPORTED`);
      `@scalarType` or `@generatedScalar` on a built-in scalar (`SCALAR_BUILT_IN_REDEFINED`); and
      one table's connection off one handed record under a type with no `@table`
      (`CONNECTION_OFF_HANDED_RECORD_UNSUPPORTED`). A class that cannot be linked is reported at its
      `@externalField`; a `@service` on one generates. Breaking: `SERVICE_CONNECTION_UNSUPPORTED` is
      `SERVICE_CONNECTION`; `@scalarType` on an extension of a built-in scalar, and a single routine
      parameter bound to a list on a child field, were accepted and are refused. Not proven
      complete: it covers the shapes found. Not checked: a child `@routine` under an object nested
      in a table type, and `@orderBy` on a single value from a child `@routine`.
    * **An `@asConnection` over a list graphitron was handed is never supported** `done`
      (`0b6e2b540`, the sidekick's, with the node above). Ruled by Alf on 2026-12-29. To the
      planner: "Jeg har sagt at vi aldri støtter asConnection under et handed result."; "Ja, regelen
      er uten unntak. Den gjelder for mottatte lister uavhengig av innholdet. Det gir ikke mening å
      gi connection-paginering over en liste som vi ikke selv har generert."; "Regelen gjelder
      selvsagt ikke for rader Graphitron-generert kode henter fra databasen selv."; and, shown the
      example, "Dette er en lift." To the sidekick: "Hvorvidt det er interface, union eller noe
      annet så ser jeg ikke noen verdi i å støtte @asConnection på en handed liste."; "Det er godt
      mulig noen vil be om denne funksjonaliteten på et tidspunkt, men jeg ser ikke noen grunn til
      at vi skal forskuttere dette behovet. Det er smalt og trolig dårlig design."; and of
      `occupantsConnection`, "Dette er en lift og er selvsagt ikke underlagt ruling angående leverte
      lister." The line is who made the list, not what it holds. A connection over a list graphitron
      was handed is refused whatever its elements are (`CONNECTION_UNDER_HANDED_RESULT`,
      `SERVICE_CONNECTION`), a union read by a getter returning a list pinned as refused. One read
      by a lift from one handed record is graphitron's own: a union's or an interface's is paged as
      before (`AddressOccupantsRecordPayload.occupantsConnection`,
      `OutcomePolymorphicChildExecutionTest`, untouched), and one table's is not generated yet, the
      node below.
    * **One table's connection off one handed record is generated** `open`, held by no session.
      Under a type with no `@table`, a connection over one table's rows read by a lift from the one
      record a producer handed is graphitron's own list and valid by the rule above; the generator
      throws on it, so `CONNECTION_OFF_HANDED_RECORD_UNSUPPORTED` refuses it for now. The node is
      done when it pages and the defect is gone.
    * **A `@condition` on an argument a child `@routine` already binds is refused by the store**
      `open`, held by no session. Only the walk refuses it (`RoutineDirectiveResolver`);
      `ROUTINE_BOUND_INPUT_FILTERED` covers the root alone. A walk refusal that remains, found by
      the sidekick on 2026-12-29.
    * **A `@referenceFor` path under an object is followed by the store** `done` (`c38bff92b1`, the
      R1274 session's). Found by the sidekick on 2026-12-29, and read by the planner on Alf's word
      that this was modelled already: the start was in the store, as
      `graphitron_occurrence_source_key_candidate`, and the path did not read it. A field read off
      an object over participants on tables of their own is now needed per participant from the
      records its member hands over: the new claim `fieldMemberHanded` (priority 35) reads the
      depth's one source key candidate of `key_of` SOURCE and starts each participant's need on its
      table, the object being no table's row; `PathNeeds` stages no object need on the union beside
      them. So the field lifts once per participant (`KEY_TABLE`, as every lift off handed records
      starts, now true of an ACCESSOR key of the source too), binds each participant's table and
      states its filter terms there (`scenarios/multitable-child-handed`; `field-key-row`'s
      `occupantsBatch.occupants` and `handedReferredFilm.film` follow). A `@referenceFor` under the
      object is followed from those records: a condition typed for tables the path does not depart
      from is `NO_ROUTE_FROM_DEPARTURE`, a key not reaching its member `NO_ROUTE_TO_TARGET`, where
      the walk threw in `classifyParticipantRoute` (`defects/reference-for-under-object`, with a
      correct route drawing nothing). The architect, consulted at the fork, chose this over giving
      the field a source table, which would have misstated the source and removed the
      `source_object` the candidate rule reads. The read stays the walk's under `TABLE_PARTICIPANTS`
      until the participants page lands, which renders these filters per branch.
    * **The handed member an occurrence reads is decided once, as a staged fact** `open`, held by no
      session. The architect's point at `c38bff92b1`: the test that an occurrence has one source key
      candidate now stands in five rules (`source_key_member`, `accessor_path`,
      `depth_entry_defect`, `fieldMemberHanded`, and `binding_table`, whose `key_of` TARGET arm
      lacks it). It belongs as one staged fact, the handed member decided per occurrence, that all
      of them read.
    * **No schema both accept generates code that fails** `open`, held by no session. Read in
      generated code, not run against a database: a filter enum in an input field with a value the
      jOOQ enum lacks (`valueOf` throws at the call; as an argument the walk refuses it); `[Int!]`
      into a single `Integer` parameter of a child `@routine`, a `ClassCastException` at the call; a
      step with a key and a condition whose method returns `String`, which does not compile; a
      `@service` returning `String` into an object type; `$source.nope` in a `@routine` under a
      service's object, no error and no fetcher; `@asConnection` on a declared connection whose
      `totalCount` is `String`; `{key: "film_language_id_fkey", table: "actor"}`, the contradicting
      table ignored. Not looked at in generated code: an unknown collation, a doubled argMapping at
      a root `@routine` and in a `@service`, a scalar `@reference` along a to-many key, an interface
      with an implementer without `@table`.
    * **Each group of gaps gets its stored defect** `open`, held by the sidekick from 2026-12-30
      after its reads off the parent (the gate on the classifier, see the audit at the head of the
      graph), a node per group as it is taken. Recounted at `e75f52ba07`, one line per refusal,
      methods, enums and tenants left out: 151, of them 47 the store seemed to refuse already, 78
      needing a stored defect, 6 dead and 20 looking needless or accepted by the store. Methods (the
      service and condition catalogs, `ExternalField`, TB:1016), enums (`EnumMappingResolver` and
      its readers) and tenants (`TenantIndex`, FB:916, V:287) are R876 C's. Landing order: (1) the
      covered and the dead sites, done; (2), done but for what is named below, `@asFacet`, `@error`, scalars, types, `@splitQuery`,
      array keys; (3), done for its groups, a child's and a mutation's `@routine`, `@lookupKey`; (4) `@nodeId`, paths,
      polymorphic children; (5) the shared nested type. Name collisions, classes, advisories and
      assembly go in landing 2 where a SQL rule with no new mechanism says them. The cap of 22
      columns is ruled gone by Alf: each site goes once the code it guards bears more.
      Landing 1 tried each covered and dead site on small schemas through the whole pipeline. 24 are
      gone, each a throw naming the stored code where there is one, or, for a query root nothing
      fetches and a `typeId:` with no stored id, the field left to the store: the return type and
      list checks of a primary key step, tables no catalog holds, a condition method taking other
      tables, `@referenceFor` naming no participant and its collected route errors, a `typeId:` with
      no stored id, a `typeName:` that is no node, the three child `@routine` refusals and the root
      routine's parameters, a keyless record parent, a type handed over two ways, a root nothing
      fetches, an untabled member of a discriminated interface, `@scalarType` on a built-in, the two
      handler checks, and `@defaultOrder` that resolves to nothing. 29 stay. Four are covered and
      stay with their arm or by ruling. The other 25 were reached on graphs the store accepts, so
      they need a defect or an answer in the walk; one is kept in doubt, unreached.
      Two causes stand behind most of those. A path written under a class-backed parent is judged by
      nothing in the store. A field inherits the path of the same-named field of an interface its
      type implements in the store and not in the walk, so the walk refuses a field the store has a
      path for; that one wants the walk's reader gone rather than a defect. Under both some earlier
      throws are reached as well, an `IllegalStateException` on an accepted graph: an ambiguous key,
      a key not leaving the table stood on, a primary key column missing in one of the tables, and a
      participant with no route to infer. The three of them reached under a class-backed parent are
      refusals in `BuildContext` until the store judges the path.
      Ruled by Alf, all four for landing 4. The store judges a path written under a parent that is a
      Java object, with the defects it has under a table, and the three refusals go with that. A
      field inherits the path of the interface: the store is right, and the walk is not mended. A
      set, an array, any `Iterable` and an `Optional`, of a scalar too, are containers, so the
      walk's check for a `List` alone goes once the emitted read of each is shown to work. A node id
      may be encoded from a member right under a `@service`: the store accepts it where the class
      has the member.
      Landing 2 took 22 sites on `SCALAR_TYPE_MISSING`, `SCALAR_TYPE_INPUT_UNRESOLVED`,
      `ERROR_TYPE_SHAPE`, `ERROR_HANDLER_SHAPE`, `FACET_BINDING_MALFORMED`, `FACET_NAME_REPEATED`,
      `CONNECTION_TOTAL_COUNT_NOT_INT`, `NODE_KEY_COLUMN_ARRAY`,
      `SPLIT_QUERY_ON_NESTING_UNSUPPORTED` and `TYPE_NAME_CASE_COLLISION`, widened to two minted
      names; `@defaultOrder(fields: null)`, a crash, is `ORDER_SURFACES`. Newly refused are an
      `@error` type and a connection-shaped type of an ill shape that no field reaches, which the
      walk never looked at. Ruled by Alf: refusing a type of the wrong form that nothing uses is
      fine, which holds for the `@error` and the connection-shape defects here. Newly accepted is a
      federation scalar the `@link` imports by name or alias. Left of its groups: the two
      `DATABASE` handler checks, taken by `outbox-refusal-claimed-by-error-handler`; V:376, which no table reaches; V:113; the types
      SB:839, FB:844 and TB:1135; a class with no member (FB:4282), which needs the store to tell a class read and
      found empty from one not read; V:1182; and assembly, unplaced.
      Ruled by Alf, 2026-12-31. Two filters of one name are accepted when at most one of them is a
      facet, so the walk's check (SB:1319) is gone, an execution test holding a plain argument and a
      second input's field beside the facet; two facets of one name stay refused. `@asFacet` needs
      no `@field` where the field's own name is the column. The seven advisories follow
      `excludedTypes` as the other lint rules do, `done` in landing 3b.
      Landing 3 took 21 sites, the whole of a child's and a mutation's `@routine` and of
      `@lookupKey`. New are `ROUTINE_STEP_UNDER_OBJECT_UNSUPPORTED`, a routine's own rows as a type
      with no `@table` under what code handed over, `ROUTINE_WRITE_RE_READ_PATH_UNSUPPORTED`,
      `LOOKUP_KEY_REFERENCE_UNSUPPORTED`, `LOOKUP_KEY_LIST_FIELD_UNSUPPORTED` and
      `LOOKUP_CARDINALITY_DISAGREES`; twelve codes a root had are widened to the child or the
      mutation, and `RESULT_SHAPES_CONFLICT` to a type a routine's rows are read as and had from
      elsewhere too; `LOOKUP_KEY_UNBOUND` no longer stands beside
      `LOOKUP_KEY_NESTED_INPUT_UNSUPPORTED`. Ruled by Alf: the root's rule that a list of keys
      answers a list and one key one value holds below the root as well, `done`.
      Refused though it generated: a list field beside another key and a child's key over a path,
      code that failed or read wrong rows; a child's `@lookupKey` argument only its overriding
      condition reads, the root's own rule; a lookup below the root whose keys and answer disagree on
      being many; a type two routines' rows are read as, whose code did not compile; and an enum
      value the routine's Java enum lacks. Accepted though the walk refused it: `@splitQuery` on the
      field a routine write's payload re-reads, a routine step under a handed record that ends on a
      table, and a routine's rows as a type holding one table-bound field; an array parameter in a
      routine read inside its parent's query generates since the store's renderer converts it. A node
      id key over a foreign key back to its own table keys on that column, where it keyed on the
      primary key. A type undeclared under a connection or a `@splitQuery` is no longer a crash.
      Stored where the emitter threw, on trunk before it as well: a `@lookupKey` below the root
      answering one value in a query of its own with no `@splitQuery` written, under a handed record or
      behind a voucher (`LOOKUP_SINGLE_SPLIT_UNSUPPORTED`); one over participants, a list or one value
      (`LOOKUP_KEY_ON_UNBOUND_TYPE`, `LOOKUP_DISCRIMINATED_UNSUPPORTED`, which were the root's); and a
      routine write's payload that is a row and an object elsewhere (`RESULT_SHAPES_CONFLICT`).
      Landing 3b, `done`, took what was found beside the count and the eight sites ruled on.
      Stored where an emitter threw: a `@lookupKey` on a payload's data field whose records a
      `@service` or a query-root `@routine` hands over, a list of them or behind a key
      (`LOOKUP_KEY_UNDER_OBJECT`); a write's payload that is an object of a class elsewhere, whose
      fields no one reader answers (`WRITE_RESULT_HOLDS_ONLY_KEYS`); and another subgraph's id on a
      handed record of a type with no `@table` (`NODE_ID_FOREIGN_NOT_ROW_FIELD`); and a field read
      off what its parent holds that nothing reads, an object-shaped one under a jOOQ record of no
      table first among them (`FIELD_WITHOUT_FETCHER`), so the generator's stop on such a field is an
      assertion no schema reaches. Whether a class is a jOOQ record and a table's is
      `graphitron_record_class`, once for every rule asking. A field left to
      the store that the store neither emits nor refuses now stops the build wherever a request can
      reach it, where only one with a fetcher row did and the rest were dropped and answered null;
      no schema of the corpora reaches it. An errors field tells what its producer threw from the
      object's own member by what it is handed, so a type returned by a `@service`, held by an
      object and holding itself answers its errors at every depth, where the returned object
      answered null below the first and the held one threw. Ruled by Alf and built: a getter's
      parameter taking an input object as a `Map` is `INPUT_AS_MAP`, and a node id right under a
      `@service` returning a jOOQ record of no table is answered. The seven advisories are five rules
      of `lint-findings`, `table-on-input-ignored` and `errors-sigil-redundant` new ids for the two
      that had none.
      Ruled by Alf on the sites the store accepts or are needless, for landing 4: the walk's refusal
      goes at BC:2239, FB:606 and NL:274, each after a test against the database (V:183 went with the
      walk's launchers); TB:936, 948 and 972, raised only where no field reaches
      the interface, are deleted; and a stored "not supported yet" stands for a nested type whose
      field reads or leads differently under two tables (V:924, V:1011) and for `@pivot` over a type
      a `@routine` also returns (FB:875), support for them coming in landing 5. A member without
      `@table` is refused under a field read from tables, for unions and interfaces alike, `@error`
      members exempt (TB:1080; Alf, 2027-01-01: "H. Agree"), a defect at the field and not the type,
      breaking for an interface, `done` in landing 3b as `PARTICIPANT_WITHOUT_TABLE`. Run through the whole pipeline, no field in the example, the documents or the
      walk's tests generates with one, `@error` types are exempt already, and an interface of a table
      and a plain type does generate, its plain member never answered.
      Left, 65, counted again after landing 3b, R876 C's methods and R1274's launchers, by line at `e75f52ba07` (FB
      `FieldBuilder`, BC `BuildContext`, NL
      `NodeIdLeafResolver`, V `GraphitronSchemaValidator`, TB `TypeBuilder`, SB
      `GraphitronSchemaBuilder`, OB `OrderByResolver`, IB
      `InputBeanResolver`): PK step in a path, 7 (BC:2212, BC:2251, BC:2472, BC:2477, BC
      primaryKeyColumnsHop; accepted by the store or needless: BC:2239, FB:606). Paths, 13
      (BC:1601-1667, BC:2035-2058, BC:2261, BC:2347, BC:2226, 2298, 2328, 2366, 2398, BC:2404,
      V:580, NL:534, FB:617, FB:3718, TB:859, NL:583, BC:2321). `@referenceFor`, none, its two
      gone in `e45f50c6f6`. `@nodeId`, 15 (FB:4893, FB:4908, NL:550,
      FB:1315, FB:5021, FB:3882, FB:3541, FB:3572, NL:304, V:602, NodeIdDecodeCoverage:70;
      accepted by the store or needless: NL:274, IB:615; covered, staying: FB:3877). More than 22
      columns, 4 (accepted by the store or needless: FB:2068, NL:325, V:570, V:589). Array column as
      key, 1 (V:376). `@pivot`, 1 (accepted by the store or needless: FB:875). Polymorphic children, 4
      (V:146; accepted by the store or needless: TB:936, TB:948, TB:972); seven more went with the
      walk's children over participants, `e45f50c6f6`. Shared nested type, 9 (V:669, V:753, V:985,
      V:1042; accepted by the store or needless: V:831, V:909, V:913, V:924, V:1011). Name
      collisions, 1 (V:113). Types, 3 (SB:839, FB:844,
      TB:1135). `@error` types, 2 (TB:1591 (DATABASE, both), TB:1591 (DATABASE, class)).
      Classes, 3 (FB:4282, V:1182; covered, staying: FB:3876). Sorting, 1 (covered, staying:
      OB:668). Advisories, none. Assembly,
      1 (SB:1367, 1370). Follow-on lines of another refusal are not counted, nor are
      the four below that R876 C leaves.
      Methods, R876 C's, censused at `476d4b5397`, each site tried on a small schema through the
      store. Covered and now a throw naming the code: a path step's condition no declaration of
      which takes two tables (`CONDITION_NO_OVERLOAD_FOR_PAIR`), and an argument's argMapping path
      naming nothing (`ARGMAPPING_PATH_UNRESOLVED`). Newly refused, the walk's site a throw: a `@condition` none of
      whose methods is static, or none of which takes a table, and an `@externalField` lifter
      returning a raw `Field`, all `CODE_REFERENCE_METHOD_UNFIT`; an argMapping on `@externalField` or
      `@enum` (TB:1016), `ARGMAPPING_NOT_TAKEN`; and an `@externalField` naming no class,
      `CODE_REFERENCE_INCOMPLETE`. Gone in landing 3b: the walk's refusals of an argMapping on
      `@externalField`, of a `@condition` naming no class or method, and of every argMapping a directive
      gives no meaning or that does not parse, with the sites each sigil was admitted at
      (`ArgMappingSigil.Site`): the store refuses each, and the walk reads only what it accepted. None
      was among the 65. Left: a class the codegen loader does not find, covered by
      `CODE_REFERENCE_CLASS_NOT_READ` but the stand-in failure of sixteen walk tests, most of them
      the input-field fan-in's; a class the generator's own loader cannot link, which the store
      never links and which goes with the walk; and an input object into a parameter that is
      no bean, refused by the store on every shape tried but not on every arm `decideCarrier` has.
      Enums, R876 C's, censused at `eabb45e4f1`, each site tried on a small schema through the
      store: done. `ENUM_CONSTANT_MISSING` is widened to a filter argument, input field or lookup
      key whose column a Java enum binds, and to a `@condition` parameter and a member of a class a
      condition builds; a filter input field and a `@condition` parameter the walk never checked
      are refused for the first time. The walk's comparison of a GraphQL enum's values with a Java
      enum's constants is deleted, `WireCoercionError.EnumConstantDivergence` and `EnumValidation.Mismatch` with it, and
      a child `@routine`'s enum parameter, which the walk deferred, generates.
      Tenants, R876 C's, censused at `bee752574e`, each site tried on a small schema through the
      store, ruled by Alf on 2027-01-01: done but for what is named below. `TENANT_ROUTES_NOTHING`
      is widened to a `@tenantFanOut` in a build with no tenant column and on a read of a global
      table's rows; `TENANT_FAN_OUT_TENANT_FIXED` refuses a fanned read whose own required value
      names its tenant; `@defaultTenant` is no longer declared. A read of a tenant's table and a
      global one under a tenant's row, which the walk refused as cross-scope, and a marker on an
      interface's field generate, each shown by an execution test. A marker on a field of a nesting type or a
      class- or record-backed parent, which `FrameEmitter` cannot scatter ("a scattered child is
      loaded by its parent's row", tried on one of each), is deferred by the store as
      `TENANT_FAN_OUT_UNDER_OBJECT` (Alf, 2027-01-01: "Ja legg inn utsettelsen"), the walk's
      refusal a throw naming it. The walk's unread declined
      readings, its tenant-column conflict and its marker table are deleted. Left: a marker under a
      fanned or tenant-bound ancestor, the node below; a `$session` condition on or under a fanned field, deferred
      (`validateSessionConditionsUnderFanOut`) until the fan-out emitter reads the store; and the
      unrouted and optional-only rejections of the fold, covered by `UNROUTED_ROOT_READ`,
      `UNROUTED_CHILD` and `TENANT_SLOTS_OPTIONAL_ONLY` but interleaved with the arms its tests
      pin, which go with the fold.
    * **A fan-out under a fixed tenant is refused by the store** `open`, held by no session. A
      `@tenantFanOut` below a field that already fixes the tenant (a required argument naming it, a
      routed `_entities` entry, another fanned field, a root bound on any one of the paths reaching
      the type) fans out over nothing, and `TENANT_FAN_OUT_TENANT_FIXED` is to say so, as it says
      it for a read's own required value (Alf, 2027-01-01: "B. ok"). It is not an occurrence's
      fact: `Film.inventories` is one occurrence however `Film` is reached. What is missing is a
      stored fact at type grain, the types reached below a field that fans out or fixes the
      tenant, written upstream of the rule that reads it rather than folded inside it. Until it is
      stated the walk keeps `TenantBindingIndex`'s any-path folds (`anyFannedAncestor`,
      `anyBoundAncestor`) and their two refusals.
    * **The walk's dead refusals are deleted** `done`, held by R876 C (Alf, 2026-12-29: "C kan ta de
      døde avvisningene"), which deleted 37 of the walk's 44 duplicated refusals in `e9178027ec` and
      `91ebcbcb46` and keeps seven with grounds. Weakest grounds first:
      V:1080 (rests on a code comment), 1115, 683, 1321, 417, 1049, 1233, 1291; SB:977; TB:1712;
      BuildContext:1480; FB:1789, 2199, 2427, 3077, 3258, 5744, 5753; RD:258; and
      DependencyVersionWarnings:78, a pom advisory rather than a schema's. `ServiceCatalog:185` is
      covered by `CODE_REFERENCE_METHOD_AMBIGUOUS` but stricter than it, refusing also where the
      other overload is private.
      Done (refactor(R876): the walk's dead refusals are gone, df03e94657), R876 C: the other sites
      are deleted or invariant throws. Left: V:1080, reached on accepted graphs (one nesting type's
      `@nodeId(typeName:)` read off its own key under one parent and through a join under another)
      and co-refused there by the walk's NodeIdEncodeKeys deferral, so it goes when that deferral is
      stored; BuildContext:1480, reached by a catalog whose schema has no Keys class, which the store
      records and does not refuse; DependencyVersionWarnings:78, reachable and the only warning of
      the lag; `ServiceCatalog:185`, left as found.
    * **Five of R876's duplicated refusals stay in the walk, each for a stated reason** `open`, held
      by R876 C. Of the 44 sites R876 counted, 37 were deleted at `91ebcbcb46` and six of the seven
      kept then have since landed as stored defects (`de160acd52`, `8d44d6ffc2`, `058d53f439`,
      `7f7b3f519b`). Left, by line at `91ebcbcb46`: `FieldBuilder` about 1722, the NestingField
      catch-all, whose reaching shapes are not listed and need a reading first; `TypeRegistry` about
      84, the demotion on an incompatible repeat, a general guard that also catches conflicts inside
      the walk no stored code covers, and goes with the walk; `OrderByResolver` about 693, where the
      arm with no ground is deleted and the refusals carrying a ground of their own stand, each with
      a stored code not yet gone through; `TypeBuilder.validateExceptionClass`, nameability of an
      `@error` class, kept because the store refuses no `@error` class it never read; and
      `FieldBuilder` about 6310, the cardinality refusal in the polymorphic hub, which R876's count
      missed. Reported by R876 C on 2026-12-29; its reconciliation files are not in the tree.
    * **A node id's parameter takes the container the store states** `done` (`de1e0e81a`, and `8ff9a92a6`: a `Set` of records and an array of them are taken for a node id, Alf on 2026-12-30 as R876 C reports it, "Ja vi godtar set og array"; the slot's shape and landing class come of one stored container column). Open and put to Alf or Filip: the reshaping rule still settles a container of its own beside the node id's, the two disagreeing for a `Collection` (a list against refused) and for a routine taking many (an array against a single), harmless today; proposed, one container per declared Java position, read by both. R876 C's, from the
      shared argument emitter (`058d53f439`). `graphitron_occurrence_binding_extraction` states a
      binding's element and container (SINGLE, LIST, SET, ARRAY), and `ArgumentConversion` writes
      every other binding from the two. A node id decoded into a parameter (`NODE_ID_RECORD`) still
      decides List or Set from the parameter's Java type inside
      `NodeIdDecodeEmitter.parameterHelper`, a decision the store already holds. The helper reads
      the stored container instead; witnessed by an execution test of a `Set<FilmRecord>` and a
      `FilmRecord[]` parameter taking `[ID!]`.
    * **Whether a declared class is an array is captured, not parsed** `done` (`0cbd45c76`: `code_method_parameter_array` and `code_write_slot_array` with its component class, read by the rules that parsed `[]`), R876 C's. The
      extraction rule and its neighbours decide ARRAY and the element class from the class name's
      text (`RIGHT(..., '[]')`, `element_stated`). The code family captures the declared parameter
      and member classes, so whether one is an array, and its component class, is a fact of that
      capture: capture it there (`code_method_parameter`, `code_write_slot` and the routine's
      delivery) and have the rules read it. Upstream of the binding rules; no behaviour changes.
    * **A value read through lists is read typed** `done` (`1e7f8a20f`; `OutboxEmitter` still calls the untyped `throughLists`, a small follow-up), R876 C's. `FillEmitter.readThroughLists`
      walks an argument path through nested lists as untyped `Object` with casts, the one place left
      that the shared conversion's "typed, straight-line, one cast per map read" does not hold (Alf,
      2026-12-28: "Her er det mye casting og det skal ikke være nødvendig"). It reads each level as
      the list its GraphQL type states, so the generated code declares a typed local per level.
    * **The throws in `plan` and `render` the validator alone holds back have a stored defect**
      `open`, held by no session. Of 71 throws no schema tried reached one. Five are held back only
      by `GraphitronSchemaValidator` and need a stored defect before it is deleted, that they throw
      being read: ConditionCommands:94, ProjectionCommands:302 and 738, ProjectionRelation:31,
      LauncherRelation:119. The facet throws in `LauncherCommands` are not settled; the rest count
      as internal assertions.

### An emitter reaches a fact one way `open`

An emitter owns its query and its emission: it reads the store with jOOQ at the grain of what it
emits and renders from the rows, with no command layer and no leaf of the classified model between
them. The gate is behaviour, so execution and compile tests hold each move, and no test reads
generated Java or SQL as text.

* **No test reads generated Java as text** `open`. Each assertion on a generated body is replaced by
  compile or execution coverage ahead of the conversion of the emitter it reads, and
  `testing.adoc`'s renderer-test guidance is rewritten to match. Per emitter, not one sweep: a ratchet
  test counts the readers and only falls, and a test of a walk renderer is deleted with the renderer.
* **The walk's tests are sorted, moved or deleted** `open`, held by no session, its first landing
  after the R1228 session's swap so the swap is not rebased over it. Mapped on 2026-12-31 by two
  readers over the 373 test classes of `rewrite`, `plan` and `render`, by header, method name and
  topic, not case by case, and not run: 133 classes (1080 methods) test no walk and stay, 118 (425)
  test only the walk's own records and commands and die with it, 88 (665) are covered by a fact
  document, an `emit` test or an execution test on the same subject, 21 (98) pin what nothing else
  pins, and 13 (174) are unsorted. Only some 15 of the covered are certain, their own header naming
  the store's defect, so coverage by subject is no licence to delete. In four steps. (1) What stays
  is moved: the tests of classes that live in `graphitron-model` (`JooqCatalog`, `ArgMappingSigil`,
  `model.schema`, config, lint, diagnostics) go there, and the tier annotations,
  `EmittedCodeHarness`, `TestDatabase` and `GenerateTestSchemas` leave `rewrite`, so that what is
  left in the walk's packages is the walk's. (2) The certain are deleted, with the walk's own tests
  whose subject is already gone. (3) `GraphitronSchemaBuilderTest`, some 258 cases, is read case by
  case against the documents, a case with no document becoming one; the sidekick's, with "Each group
  of gaps gets its stored defect", whose groups it follows, done for the refusals of `@routine` and
  `@lookupKey` its landing 3 deleted and not for the rest of its groups nor those of landing 2. `TenantBindingClassificationTest` and
  the node id tests go the same way. (4) The rest of the covered are deleted group by group with the
  refusals they test, never ahead of them. To carry over before their test goes: the warnings and
  fixes (`@table` on an input, an ignored `@record`, `@asConnection` over the same table, the lint
  fix that deletes), which the documents cover least; the one refusal left with no defect document,
  an accessor of the wrong return type, a declared connection whose `totalCount` is not `Int` and an
  array column as a node's key having theirs since landing 2; the three tests of the dev loop's recompile graph, under "The recompile graph is
  read from the store"; and the 51 documents of the old corpus, each needing a scenario, under "The
  corpus goes". A generator that stays and takes the walk's `GraphitronSchema`
  (`GraphitronFacadeGenerator`, `GraphitronDevExecutorGenerator`,
  `NestingCoordinatesClassGenerator`, `QueryViewRenderer`) keeps its tests and is fed anew. Above
  the store, R1160 owns the rest and this node adds nothing to it: some 280 of the 315 generated
  scenarios are never executed, a document cannot state what generated code does, and no test runs
  the generator over `defects/` to hold that it refuses with the stored defect, which is the closing
  proof of "Each group of gaps gets its stored defect". `FactExpectationTest`'s run time waits until
  the walk is gone (Alf, 2026-12-31).
* **What the documentation and the other roadmap items say of the walk is corrected** `open`, held
  by no session, part of this item and not left for after it (Alf, 2026-12-31: "this needs to be a
  node in R1228 that we handle as part of this work"). Counted on 2026-12-31 by a search for the
  walk's class names and the words for it, not read: 22 pages under `docs` outside the staged
  roadmap, most under `architecture/explanation` (7) and `manual/how-to` (6), and 155 of the 382
  roadmap items, 113 of them in Backlog, 21 at Spec, 7 Ready, 9 In Progress and 3 In Review. In
  three parts. (1) The pages: one that explains the classified model, the validator, the builders or
  the command layer as how Graphitron works is rewritten to the store, its rules and the emitters,
  or deleted where the store's own pages say it; a manual page that quotes a refusal quotes the
  stored defect's wording. `ArchitectureDocSymbolGuardTest` already fails a page naming a class that
  is gone, so each deletion of a walk class is where its pages are corrected, and this part is done
  when the guard's allowances for the walk are empty. (2) The roadmap items, each sorted one of
  three ways: its subject is gone with the walk and it is discarded with a line in the changelog; it
  stands and its text is restated in the store's terms; or it is already done by this item and is
  closed against it. Items at Ready and beyond first, since a session may take one as written; the
  Backlog in batches by theme. `RoadmapReferenceGuardTest` holds the references between items. (3)
  What a contributor is told to read: `CLAUDE.md`, `roadmap/workflow.adoc`,
  `development-principles.adoc`, `testing.adoc` and `code-generation-triggers.adoc` name no walk
  class as the place a change goes. Done by the session that deletes, in the landing that deletes,
  where the page is about the deleted class; the rest in landings of their own, none of them one per
  page.
* **The recompile graph is read from the store** `open`. The dev loop learns which file to rebuild
  from the store, and `PlanCompileGraph` and `FetcherEdgeRelation` go.
* **`emit` imports no `render` class** `open`. The shared one-spelling helpers move into `emit`, the
  old renderers import them from there, and the import rule's exception list is empty.
* **Routine writes read only the store** `blocked`, on R876's "The tenant column and the session hook signature are captured" and R876's "A routine write's refusals are codes a stage writes". The write's tenancy is read from the tenant table that node captures, not decided a second
  way, so `RoutineWriteEmitter` takes nothing from `GraphitronSchema`, and its inherited and
  argument-bound routings, which a rejected tenant-scoped write never reaches, go. The connection rule judges
  a routine write by the table its records land on alone, so a tenant's table crossed on the way, an
  anchor under a global terminus or the table an object result's re-reading child reads, comes out
  `UNSCOPED`; the walk's tenant binding still refuses those until it goes, and the rule reads every
  table the write's re-read touches first.
  `RoutineWriteQuery.Rows` still carries a `projectsWithSession` nothing reads, gone from the insert
  and update runtimes on 2026-12-28; it goes here.
* **A `Mutation` root's `@routine` is store-owned** `blocked`, on R876's "A routine write's refusals are codes a stage writes" and R876's "What the model admits the emitters follow". The walk maps a `Mutation` field led by `@routine` to
  `StoreOwnedField` by its directive alone, as it does a `@service`, neither resolving nor judging it.
  Fetcher ownership and the silencing of walk errors cover routine-write occurrences as they cover
  service ones. Dispatch renders `RoutineWriteQuery`'s row by coordinate, and the edge target and the
  operation members read the store. `MutationRoutineWriteField`, `MutationRoutineWriteRecordField` and
  `RoutineDirectiveResolver`'s write seat go, their tests becoming fact documents. R454's one-row
  routine waits on it, the walk refusing a routine that is not table-valued (Alf, 2026-11-24: the walk
  gets no fixes, and the cleanup comes first).
* **Operation members and delivery are read from their relations alone** `open`. The readers of
  `OperationMembers.membersOf` and `DeliveryFact.leafDerivedOf` move to the relations,
  `LauncherCommands`' two productions merge, and the crosswalk goes.
* **The store, the generator and the emitters agree on what a service call can be** `open`. The
  emitters handle four shapes that the store refuses or the generator refuses with no defect stored:
  a node id decoded into a service parameter (any but the node's own record a defect, that one the
  generator's refusal), three node ids filling one member, and a service under a table taking no
  source. Each becomes a located defect or a supported shape, its emitter path following. A checked
  exception no `@error` handler covers is the defect `CHECKED_EXCEPTION_UNHANDLED` already. The tests
  read documents already: `NodeIdFillEmitterTest` and `NodeIdBuildEmitterTest`
  `scenarios/node-id-decode-record`, `CallEmitterTest` `scenarios/service-call-shapes`. The services
  have no census yet.
* **No emitter reads a leaf** `blocked`, on "`TypeFetcherGenerator` reads the store, one family of field at a time". `CommandSeamRatchetTest` counts no leaf `instanceof`, case pattern or `plan`
  reference left in the generator.
* **An `@outbox` on a `@routine` mutation emits from the store** `open`, off the critical path.
  R1113's phase 3 for routine writes. A routine write is emitted from the store already
  (`RoutineWriteEmitter`), and like a DML write it captures, inside its transaction, what it reads
  back by: the routine's own result columns. So a `$result` key reads those, where DML reads the
  written row: a field whose landed column is a captured result column, or a node id whose key
  columns all are; a field past the first hop needs a read and misfits. `OUTBOX_NOT_A_WRITE` reads the
  routine producer beside the service one, as it reads the service producer today, and
  `graphitron_occurrence_producer_write` stays a DML write's; the defect's message changes with it, the key rule gains
  the routine arm, and `RoutineWriteEmitter` calls R1113's companion with the captured record, in
  one commit, so a routine `@outbox` is never accepted without being emitted.

### Each emitter reads the store `open`

The generator turns over one emitter at a time, each held to behaviour by tests that run the
generated classes against PostgreSQL from the fact scenarios. The fixed runtime classes and the
output package they are written to are settled. A render helper taking plain values, a local's type,
its name and the path its value sits at, is shared between emitters (`ArgumentReads`); code reading
the store is not, each emitter's query being its own.

* **The fixed classes' renderers move into `emit`** `open`. The six classes `FixedRuntimeEmitter`
  renders are written by generators that name `GeneratedUnits`, `ErrorDispatchFragments` and the
  model, so the emitter sits beside them in `rewrite.generators.schema` rather than in `emit`.
  When they name only the store, javapoet and the package, they move into `emit` and the emitter
  follows them, its record of what it wrote no longer spelled in the planner's `GlobalUnitKind`.
* **The `util` package's fixed classes are not planned** `open`. `GraphitronValues`, `LightFetcher`,
  `ColumnValues`, `SelectionOccurrences` and `OrderByResult` are written from the package alone;
  `ConnectionHelper` takes the tenancy flag (which goes where it only says how
  connections are keyed, tenancy no longer being a runtime mode), `NestingCoordinates` the nesting
  reach, and `OneOfDirectiveSdl` the federation link and `@oneOf`.
* **The configuration-read runtime classes read the store** `blocked`, on R876's "The generator reads its configuration from the store". The units
  `ConnectionRuntimeClassGenerator` writes, `GraphitronConnectionInstrumentation` and `ConnectionHelper` take the
  connection key's shape from the store rather than from `GraphitronSchema`; the session hooks they took
  go with R1119's connection contract.
* **The node id encoder is not planned** `open`. It renders from the store already and is written
  straight from it, as `FixedRuntimeEmitter`'s classes are, and `GlobalUnitKind.NODE_ID_ENCODER`
  goes, with `PlanCompileGraph`'s edge to it.
* **The facade, dev executor, registrations and schema class read the store** `open`.
  `GraphitronFacadeGenerator`, `GraphitronDevExecutorGenerator`, `FetcherRegistrationsEmitter` and
  `GraphitronSchemaClassGenerator` take roots, nodes, scalars, error types and entities from the
  emitted schema and the store, once the facts below exist. Whether the entity dispatch and the node
  fetcher are emitted is read from the store already; the schema class's choice of the Node resolver
  still reads the walk's node types, and the dispatch itself renders from `EntityKeyQuery`.
  * **An enum value's ordering is read from the store** `open` (audit 2026-12-30: S3 is done; `OrderByResolver` lives and goes with the walk), on the choice set's slices, which
    take it: the walk's `OrderByResolver` is its only reader of `@order` and `@index` off the schema, and
    S3 moves the readers off it. The generator reads an enum value's
    `@order` and `@index` off the schema; `graphitron_ast_order_entry`,
    `graphitron_ast_order_field_entry` and `graphitron_ast_index_entry` are the store's only typed copy.
  * **A voucher field's fetcher is a method of its type's Fetchers class** `open`. The store's
    voucher emitter registers `internalGraphitronVoucher` on `FilmVoucher` and `VgsResultat` to
    methods of the shared `Vouchers` class; each moves to its own type's `<TypeName>Fetchers` (Alf, 2026-12-01).
  * **No field is left to `PropertyDataFetcher`** `open`. `FilmLookupInvalid.attempted` is
    registered as `PropertyDataFetcher.fetching("attemptedId")`, against the rule that every field
    is wired (Alf, 2026-11-11); it gets a fetcher on `FilmLookupInvalidFetchers` naming its member.
* **The type and input generators read the emitted schema and the store** `open`. The enum, input
  and object type generators and `InputRecordGenerator` stop
  taking the walk's types, and the variants stop carrying forms nothing renders. The input records
  graphitron generates are internal, read by no consumer (Alf, 2026-12-03), so their package is
  the emitter's to choose and `InputRecordPlanner` goes.
  * **An absent emitted form is an invariant failure** `done`. Every schema-shape class and scalar
    registration renders from the emitted schema alone (`EmittedForms.of`), and a type or enum value
    it lacks fails the run. An enum's runtime names, which that schema does not publish, come from
    the store. One form is still read, a page info's, through `PageInfoType.declaredSpecFields` for
    which of its fields register, which goes with "Each field's wiring is stated".
  * **A federation enum's values are stated** `open`. `link__Purpose` is in `graphitron_type`, its
    class is generated since the emitted `@link` definition's `for` argument refers to it, and no
    relation holds its values: the capture reads the `EnumTypeDefinition` and drops them. They are
    captured beside `federation_version_directive_argument`, and the `federation-vocabulary` stage
    writes them to `graphitron_enum_value`, each bound by its own name; `MacroExpansion`'s prune of
    that relation, unscoped today, is scoped to the values it writes.
    `EnumRuntimeNameQuery.Names.federation`, the arm that fills the hole in the reader, goes, the
    query reading the one relation (principles-architect, 2026-12-22).
  * **A type's schema-shape class is planned from the store** `done`. Every published type but a scalar
    gets its `<Name>Type` class, read by `PublishedTypeQuery` off `graphitron_type_published` and
    rendered by `SchemaShapeEmitter`, in the form its `kind` states, so the served schema holds the
    types the printed one does; the rule is stated in `code-generation-triggers.adoc` § What the
    facts generate and its exception in `emitter-conventions.adoc` § Return types. Nothing is
    planned: `SchemaShapePlanner`, the plan's schema-shape rows and
    `TypeUnitCommand.SchemaShapeForm` are gone, and `PlanCompileGraph` is handed the classes written.
    Whether a type registers fetchers is whether `FetcherRegistrationsEmitter` rendered it a body,
    the walk's rule there going with "Each field's wiring is stated". The schema class takes its roots
    from the emitted schema's operation bindings, not from the names, asks the walk for every scalar
    that schema holds, and gives a published interface or union with no other resolver one
    answering no type. `scenarios/unreached-types` holds one unreached type of each kind, and
    `ServedSchemaTest` holds every generated scenario's served types to its printed ones.
    `GeneratedUnits.schemaShape` goes with "A seam is named once, from its subject, the same way at
    both ends". Left on the walk: the type resolvers of the interfaces and unions it classifies, and
    the scalars' resolutions.
* **`TypeFetcherGenerator` reads the store, one family of field at a time** `open`. Root queries
  (taken by "The root query fetchers are emitted from the store"), services, DML writes, routine writes, projected child fields, batched fetches, polymorphic
  fields, pivots and the errors field each render from a query at the grain they emit, the
  launcher's routine row reading the facts R704 captured, with
  `ProjectionUnitRenderer` folded into the families that use them. A node id's key columns come
  from `graphitron_occurrence_node_id_slot_projection`, which the store-fed emitters read already;
  the walk's route to them went with "A node id's key columns are read from the store alone".
  One node per family, in this
  order; each states its fields' wiring and retires its `case` arms in `TypeFetcherGenerator`:
  * **A service field's fetcher is emitted from the store** `done`, found so on 2026-12-30 by the
    sidekick and checked in the code: `ServiceEmission.owns` holds every field the store states a
    service fetcher for, `FieldBuilder` answers `StoreOwnedField` for a `@service`, and
    `TypeFetcherGenerator` has no service arm. Its fetcher calls the loader, which calls the service
    and lifts a table-bound result through L6. What of a service is still outside the store:
    `ServiceEmission.none()`, used by the walk's own tests alone; `ProjectionCommands.ServiceKeys`
    in `plan`, laying a service's key columns in the walk's projection unit, which goes when
    `ProjectionFlip` does; and the node below.
  * **A field read off what its parent holds is emitted from the store** `done`. `HeldReadQuery` and
    `HeldReadEmitter` render every such field: an object's member, a getter taking the field's
    arguments, the object itself where it passes through, a handed record's column, its own node id
    or that of the node its foreign key names, the node ids and the errors of everything a producer
    hands over, and a value a jOOQ record of no table holds under the field's name. The walk's
    leaves `RecordReadField` and `RecordCompositeField` are deleted, with `recordReadBinding`,
    `inlineSuccessReturn`, `accessorMismatch`, `MixedSourceReachIndex`, `ReachableSourceShape`,
    `ValueLocator`, `AccessorResolution` and the walk's half of a getter taking the environment,
    which the store refuses on every route, `DATA_FETCHING_ENVIRONMENT_PARAMETER`. Nothing was added
    to `plan`. Measured before the last part, over the example and every fact scenario: the walk
    wrote eleven fields, six on a type reached both off a row and off an object, four read by a
    getter with arguments, and one behind a key no router enters. `graphitron_occurrence_held_read`
    states once per occurrence what answers it (`MEMBER`, `GETTER`, `OBJECT`, `NAME`, `COLUMN`,
    `NODE_ID`, `RECORD`, `HANDED_NODE_ID`, `ERRORS`), and a field's one fetcher serves every row, by
    `OccurrenceDispatch` where they differ: a type a `@service` returns may be held by another
    object too. `HandedChildQuery` and `HandedChildEmitter`, which rendered the last two kinds and
    hid the other occurrences' reads, are folded in and gone. `graphitron_occurrence_held_value`
    states what a member or a getter delivers, its class, its elements' and whether one or many, and
    one rule judges both, with every supertype of the class in `graphitron_held_class_supertype`.
    Those end at the classes the classpath gives: of Java's own only the throwables are captured, so
    a `LocalDate` under a scalar of `Temporal` is refused, and lifting that takes capturing the
    headers of the platform's other classes. Handed is told from selected by
    `graphitron_occurrence_source_table.basis`, which the child loads and the held reads both ask
    about the table and not about the reader. `graphitron_field_getter` states which getter takes a
    field's arguments before the types backed through it are, so a field of the object such a getter
    returns is judged on that object. An errors field below what a producer hands over is a member
    as any other is, a table jOOQ generated no record class for no longer claims every
    `org.jooq.Record` a service answers, and what a handed record alone cannot answer, a value or an
    id down a path, is refused, `SCALAR_PATH` and `HANDED_ID_OVER_PATH_UNSUPPORTED`, where the
    generated read asked the record for a column it does not have. A `@field(name:)` beside a
    `@nodeId` on an output field is refused, `NODE_ID_WITH_FIELD_NAME` (Alf, 2027-01-01: "Agree", on
    refusing it where the name is ignored), wherever the id is encoded from a row or a
    `@construct`'s slots; on an object of another class, and on a record of no table, the name is
    what gives the value and stays. Such a record, one level down from what a `@service` returns,
    answers its id from the one value it holds under the field's bound name,
    `record.get(DSL.field(DSL.name("film_id")))`, cast to the class of the node's one key column and
    encoded, a null answering null; a key of several columns is refused, `MEMBER_TYPE_DISAGREES`.
    Nothing checks the value's class before the request: the store knows none for it, and a wrong
    one fails in the cast. Right under the `@service` the same id is answered too (Alf, 2027-01-01:
    "Agree"). Two disagreements stand, both ruled for the wider reading
    (Alf, at "Each group of gaps gets its stored defect"): the walk took a `List` alone under a list
    field and no `Optional` of an object, where the store takes a set, an array, any `Iterable` and
    that `Optional`; and the store refuses, `SERVICE_RETURN_MISMATCH`, a payload right under a
    `@service` encoding a member's key as a node id. The plan's `ErrorFetchersUnit` stays and says
    which `@error` types get a class, off the walk's reach, which is wider than
    `graphitron_type_schema_reach`. Two gaps it left went in landing 3b of the gaps: the
    errors of a type holding itself, and another subgraph's id on a handed record. Ruled by Alf,
    2027-01-01: a getter's parameter taking an input object as a `Map` is refused ("Agree"), as
    `INPUT_AS_MAP` refuses it for `@service` and `@condition`, `done`; a field of a `@table` type read by a getter with arguments stays
    refused ("Ok").
  * **The walk's record bindings are the store's type backings** `open`, held by the sidekick from
    2026-12-30. Charted that day, read in the code and not run. `TypeBuilder` alone calls
    `RecordBindingResolver`, some 1090 lines, and takes five answers of it: the class behind a type
    (`resolveResult`, `resolveInput`), which `graphitron_type_backing` states, the walk still
    loading the class; the producer's name for two messages in `FieldBuilder`, and a near miss on a
    getter for the message in `rejectDanglingTypeReferences`, neither stated by the store;
    `ServiceEmitted` and `RoutineEmitted`, a payload's table, arrival and key pairs; and
    `routineReturn`, the result table of a routine a type is returned by, the last two not in that
    relation and not looked for elsewhere. `plan` reads neither the resolver nor `ProducerBinding`.
    Where the class is answered the two differ in six ways: the walk binds nothing where field and
    method disagree on list or single and the store binds; passing through to a payload's data field
    the walk binds the element alone and the store both, `carrierBinding` wanting the payload
    unbound; the walk skips `java.*`, numbers, `String`, enums and arrays and the seed rule has no
    such filter; the walk does not go on into a type already bound, the store keeps the row and
    reports `TYPE_BACKING_CONTESTED` or `TABLE_DISAGREES`; the store goes on only from a field whose
    `graphitron_field_value_source` is `NONE`, through `@asConnection` and an interface too; and the
    store binds an `@externalField`'s arguments, the walk a `@service`'s only. The order: a
    measurement, not landed, of which of the six occur over a full run; then the class read from the
    store, the walk's propagation and fold deleted; then the two messages, deleted where the store
    already refuses the same schemas and a stored defect where it does not; then the payload and the
    routine return by themselves, `RoutineEmitted` waiting on routine writes and so on R876. A
    difference that changes what an author's schema is accepted as goes to Alf before it lands. The
    cost is the walk's own tests, which build a schema with no store
    (`TestSchemaHelper.buildSchema`), 43 test files naming `@service` or `@externalField`; the
    answers can be handed in as `rowTenants` and `constructs` are, from a document, or the tests
    moved to fact documents. Measured by the sidekick on 2026-12-30 over 325 generations, every fact
    scenario and the example, on trunk before `ad9278ccc`; it covers schemas the store accepts and
    the walk classifies, not refused schemas and not the tests building the walk with no store. 1154
    types agree and no type gets two classes; every difference is one side answering alone. Payloads
    (21, `FilmsPayload`, `FilmsWithActorsPayload` and their like): the store binds the payload, the
    walk leaves it unbound and finds the class again in `carrierBinding`, ending with a type of the
    same kind. A `@table` interface: the store has the table's class and the walk does not use it.
    Interfaces, unions and scalars (`Searchable`, `AddressOccupant`, `Node`, `ID`): the walk records
    a class, the store none, the type classified the same either way. Two `@error` types: the store
    has the class, the walk classifies them `ErrorType`. `Note`, bound to a table with no generated
    class: the walk says `org.jooq.Record`, the store nothing by intent
    (`type-backing-without-a-record-class`). `FilmNodePick`, an input: the walk binds the wrapper to
    `FilmRecord`, reading argMapping `in: pick.film` as `pick`, which is wrong, the `film` field
    giving the record; the store is right in saying nothing. None changes what a schema is accepted
    as, so nothing is put to Alf, on condition that the store's class is read in `classifyType`
    after `@error`, interface and `@table` are settled, as now. To be checked before the second
    step: no generator seems to read an input type's class, only its shape (`HasInputRecordShape`),
    and if so the input half is deleted and not read from the store. Reordered on 2026-12-30: the
    class is not handed to the walk from the store, a bridge the node below would delete again; the
    node below goes first and most of the walk's need for the class goes with it.
  * **A routine write's fetcher is emitted from the store** `blocked`, on "Routine writes read only the
    store". `RoutineWriteQuery` and `RoutineWriteEmitter` exist.
  * **A projected child field's fetcher is emitted from the store** `blocked`, on "The projection units
    are rendered from the store", whose readers it is. It reads `graphitron_scalar_enum_literal` to wrap
    a `String` or `ID` read of a database enum column in `ColumnValues.literal`, as the walk's
    `CallSiteCompaction.EnumLiteral` arm and the construct and voucher emitters do. The walk's other
    compaction, `EnumKnownOrNull` (a GraphQL enum over a text column), has no stored fact yet and needs
    one before this node can render it. A column of a record held by a plain Java object has no
    `graphitron_occurrence_column` row, measured 2026-12-22 with `films: [FilmRow!]!` on a class
    returning film records, so the store does not yet state which column such a field reads.
  * **A DML write's fetcher is emitted from the store** `done` (audit 2026-12-30: `INSERT`, `UPDATE` and `DELETE` are `StoreOwnedField` and rendered by `InsertEmitter`, `UpdateEmitter` and `DeleteEmitter`, the walk's DML leaves gone; the nodes nested below are follow-ups with statuses of their own and no part of the flip). The store states the write
    (`graphitron_occurrence_producer_write`) and has no DML emitter; it releases "A write payload's
    union carrier generates" and "A multi-row write returning a list emits a list". Its transaction
    body renders each companion the store states for the write: an `@outbox` begin message before
    the write, once per call, and the success message after it.
    * **What an INSERT does not take is refused in the store** `done`. Slice 1 of this node flips `INSERT` whole, so every refusal the walk gives an `INSERT` field is first a store defect (Alf, 2026-12-14: a verb flips only once the store refuses all the walk refused for it). New codes: `INSERT_MULTI_ROW`, `FAIL_ON_MISSING_OFF_DELETE`, `WRITE_INPUT_NOT_ONE_OBJECT`, `WRITE_WITHOUT_TABLE`, `WRITE_RETURN_UNSUPPORTED`, `WRITE_DATA_FIELD_DIRECTIVE`, `ERRORS_FIELD_VALIDATION_TWICE`, `ERRORS_FIELD_HANDLERS_REPEATED`; widened: `READ_SURFACE_ON_WRITE` (a `@condition` on the write's own field, which the walk ignored, and on an insert input field), `TABLE_UNRESOLVED`/`TABLE_AMBIGUOUS` (`@mutation(table:)`), `MANY_KEYS_INTO_ONE` (a list input with a single return), `KEY_TABLE_WITHOUT_PRIMARY_KEY` (an `INSERT` or `UPDATE`). The two errors-field rules hold for every errors field, a `@service` payload's included (Alf, 2026-12-14). Pinned in `defects/dml-write-shape`. Five shapes the walk refuses are ruled supported instead (Alf, 2026-12-14), so they get no defect and wait for the emitter: a composite `@nodeId` carrier of the new row's own key, an ID data field in a payload, a list data field under a single input, several data fields in one payload, and an errors-only payload (where the walk throws a `ClassCastException`).
    * **An INSERT's fetcher is emitted from the store** `done`. A store query and emitter for every `INSERT`: the input built into the table's record (Alf, 2026-12-14: through the record, as the store states it, not `insertInto(...).set(...)`), one jOOQ statement for a list, `insertInto(t, columns).valuesOfRows(rows).returning()`, the columns those any record touched and a cell a record leaves unset `DSL.defaultValue`, the walk's own padding, since jOOQ pads a multi-row `set(record)` with NULL; the direct-list and the payload paths are one path, the payload's per-row loop going (Alf, 2026-12-14: jOOQ handles it, no raw JDBC, and where jOOQ does not, find its reasons: its batch API returns no rows, `BatchCRUD` and `DAOImpl` cite jOOQ #3327). Input order is RETURNING's order on PostgreSQL, pinned by an execution test; `MERGE ... RETURNING` with the input ordinal is R1268's first consumer. The payload's fields are lifted from the handed rows, inside `OwnedTransactionBody`; the five shapes above generate. Landed: `INSERT` is a store-owned field; its fetcher, root steps (length check, failure registration) and the fetchers of insert-only payloads are emitted from the store, `DML_WRITE_LENGTH_UNROUTED` is an engine lint rule, and the walk's insert path and the dead `UPSERT` path are deleted. An insert whose argument the store cannot build into the record, or whose answer it cannot read, was a generator refusal (`refusedInserts`) until the store stated it. Decided (Alf, 2026-12-14): no new dialect guard for `INSERT`; the duplicate unrouted refusal during the transition was accepted, and is gone now that the walk's is; RETURNING order stands until R1268. Open, taken to Alf: `@condition` on an insert input field and `@tenantFanOut` on an insert now pass unrefused; whether an insert whose tenant slots are all optional is refused by the store is unchecked; `RETURNING *` against narrowing to the columns read; whether `refusedInserts` becomes a stored defect. Which inputs of an `UPDATE` are its filter and which its values is the store's to state, not the emitter's (Alf, 2026-12-14); a multi-row `UPDATE` stays refused, as a store defect in its slice.
    * **An INSERT writes keys only and refuses in the store** `done`. The write transaction returns the key columns and nothing more; the payload's and the return's further reads wait until Graphitron has committed, and that read is a lift by key (Alf, 2026-12-14: nothing beyond what is strictly needed is fetched from a write transaction). The key columns are the written table's primary key plus, where the payload or the return encodes an ID off the written row, the node key's other columns, stated once per write by the store and read by the RETURNING list, the outbox key and the ID encoding alike (Alf, 2026-12-14, the same rule DELETE needs, where the row is gone after commit). A re-read after commit that finds no row, as under row-level security, is accepted: the field errors and the write stays committed, documented in the manual, with no defect for a non-null return (Alf, 2026-12-14); whether the routine write's rule that rejects a non-null data field should follow is open. `@condition` on an input type used by a write is a defect, whether or not a read uses the type too (Alf, 2026-12-14), raised as an arm of `READ_SURFACE_ON_WRITE`; `@tenantFanOut` on an insert is refused beside `TENANT_FAN_OUT_ON_SERVICE`; an insert whose tenant slots are all optional draws `UNROUTED_INSERT`, pinned by a fact document with its near miss; and `refusedInserts` goes, each case it refuses raised as a stored defect at the stage that owns the absent relation (Alf, 2026-12-14: agreed with the principles architect's read of the defects-as-facts page); a generator refusal of a schema the model admits is a bug in the model (Alf, 2026-12-14). The manual's `@condition`, `@tenantFanOut` and insert pages change with it. Landed: the store's `graphitron_occurrence_producer_write_returning` states the RETURNING columns and the insert, the outbox key and the ID encoding read it; the three refusals are stored; `refusedInserts` is gone, every case it refused already a stored defect. Remaining: the read after commit. On the owned-connection path the field's transaction is still open during the read-back and the payload's child reads, and settles at the next top-level mutation field or the end of the operation, so committing first needs a runtime contract that commits the write early, weighed against a field marked failed, `@outbox(on: ERROR)`, ROLLBACK_ONLY dev mode and tenant timeouts; the manual's missing-row sentence lands with it. Decided (Alf, 2026-12-15): the write field commits as soon as its write is done, the outbox messages with it, and its reads run in a fresh transaction on the same routed connection; under ROLLBACK_ONLY the early commit is a released savepoint, so the operation still rolls back whole. The early commit holds for every mutation graphitron owns the transaction of, the walk's `UPDATE` and `DELETE`, routine writes and a `@service` in graphitron's transaction included; an error after the commit is not claimable by an `@error` handler; and a payload child that fails after the commit leaves the field's value standing, the error at the child's path (Alf, 2026-12-15). Open: the returning rule re-derives which node an ID encodes, a decision `graphitron_occurrence_node_id_type` makes a stage later, so its owner moves there (Alf, 2026-12-15). Landed: every mutation graphitron owns the transaction of commits through `OwnedConnections.commitWrite`, which `OwnedScope` renders for every write emitter, and the returning relation is owned by occurrence-bindings off the node id decision. Decided (Alf, 2026-12-15): a `@service` with `@outbox` and a lift writes its success message from the service's answer as it gave it, since the lift runs after the commit; a row a discriminated lift drops for an unknown discriminator is a re-read that finds no row, so a field error. Left open: a failed early commit is thrown into the fetcher, so a handler can still claim it after its failure messages were written (R1298); a payload field read by a classified fetcher of the keys-only kind gets no missing-row check; the missing row under row-level security has no execution test, which needs a SELECT policy apart from the INSERT policy.
    * **A DELETE's fetcher is emitted from the store** `done`. Slice 2, mirroring the INSERT's order: the walk's DELETE refusals first as stored defects, then the identifying facts, then `DeleteQuery` / `DeleteEmitter`, then the flip and the deletion of `DeleteRowsWalker`, `DeleteRows`, `DeleteRowsError` and the walk's delete path; `MatchedKeys` and `KeyMembership` stay until UPDATE. Ruled (Alf, 2026-12-15): the store states which key a write's input covers and each input column's role, `KEY`, `FILTER` or `DROPPED` (UPDATE later adds `SET`), in relations named for the identifying write, not for DELETE; `multiRow` as written is kept apart from the decided match, a write matching many rows being one whose input covers no key while `multiRow` is set, and what it hands follows from that; a write matching many rows into a single `ID` is refused, widening `MANY_KEYS_INTO_ONE`, and one returning a list emits a list, which folds in "A multi-row write returning a list emits a list"; a list is one statement, `deleteFrom(t).where(row(keys).in(rows)).returning(keys)`, matched back to input order by key, a key named twice answered in each slot; the deleted row's columns beyond the keys need no ruling, the store already refusing them and the returning relation carrying the node key; a superkey or foreign-key `@nodeId` input splits per column by role, while a reference bound to another table and a list-typed column input are deferred as stored defects; `@tenantFanOut` on a DELETE or an UPDATE is refused, and a DELETE whose tenant slots are all optional is unrouted; codes are named for the rule, not the verb, so `UNROUTED_INSERT` becomes `UNROUTED_WRITE` and a write whose input covers no key is one code UPDATE shares; a list data field under a single input is supported, as for an INSERT. A key that matches no row keeps today's reading (Alf, 2026-12-15): answered with the input key, which needs an input keyed by exactly the primary key, directly or through a node id, unless `failOnMissing` fails the call before anything is deleted, a typed error where a handler matches; the store states the reading on the identifying-write row, and the three shapes that admit no answer (a unique key, a filter beyond the primary key, an id needing columns the input lacks) are stored defects of the same stage. Landed (`eb7ff5f4b`): the identifying-write relations, the refusals as stored defects (`WRITE_INPUT_COVERS_NO_KEY`, `MISSING_ROW_UNANSWERABLE`, `FAIL_ON_MISSING_WITHOUT_KEY`, `WRITE_INPUT_LIST_UNSUPPORTED`, `WRITE_ID_OF_ANOTHER_TABLE`, `UNROUTED_WRITE`, the widened `MANY_KEYS_INTO_ONE` and tenant fan-out refusal), and `DeleteQuery` / `DeleteEmitter`, every sakila DELETE rendered and compiled; the walk still emits DELETE. Ruled (Alf, 2026-12-15) on what that left open: what a write hands follows from the decided match, not from `multiRow` as written, so a `multiRow` write covering a key hands one; a payload type shared between a DELETE and a field of another kind is a stored defect for now; a DELETE answering an `ID` off a table with no node is a stored defect of its own, there before the flip; `WRITE_ID_OF_ANOTHER_TABLE` holds for every verb where the id identifies the written row, a foreign-key reference staying allowed; a list write answering one `ID` is `MANY_KEYS_INTO_ONE` for an INSERT too; a key column bound twice reads as `FILTER`; `[ID]` is supported, a null element matching nothing and answered with null. Landed (`59330d705`): the flip; `DeleteRowsWalker`, `DeleteRows`, `DeleteRowsError` and `OperationMember.Write.Delete` are gone; `PAYLOAD_SHARED_ACROSS_KINDS` refuses a payload shared between write kinds, `NODE_ID_TARGET_UNRESOLVED` / `NODE_ID_TARGET_AMBIGUOUS` cover a write payload's ids, the column relation keeps its foreign key behind an index, and a failOnMissing miss is claimable by an `@error` handler. Open: a tenant-routed list INSERT answering `[ID!]`, and a DELETE answering a payload, are refused on an empty list where tenant-scoping.adoc promises an empty answer (`producer_empty` answers only a DELETE's id list); the `BuildContext` id-element messages still name DELETE though only UPDATE reaches them, for slice 3; `hands` is stated both on the producer write and on the identifying-write match, settled in slice 3; the sakila execution tests that committed rows and raced readers beside them are fixed (see "Execution tests are consumers of the shared database").
    * **An UPDATE's fetcher is emitted from the store** `done` (Alf, 2026-12-28: "Ja", to closing it
      with what stayed open moved to nodes of their own). Every step landed: the walk's UPDATE
      refusals as stored defects, the facts, `UpdateQuery` and `UpdateEmitter`, every re-read after
      a write as a child load, and the deletion of the walk's DML path (`dbd81045d3`, `03f76fd51a`,
      `058d53f439`), so every `INSERT`, `UPDATE` and `DELETE` on the mutation root is answered by
      the store alone. Its rulings are in the history of this file and in the code and manual they
      shaped. Standing from them: an `ID` with no directive in a payload is the written row's node
      id, also where the table has a column of that name, the manual showing `@field(name:)` for the
      column (Alf, 2026-12-28: "Ok").
    * **A payload id field draws one defect, not two** `done` (`def815dfc`). An `ID` field with no
      `@nodeId` and no `@field`, in the object a write returns, draws only
      `NODE_ID_TARGET_UNRESOLVED` or `NODE_ID_TARGET_AMBIGUOUS`, and an id of a node on another
      table only `WRITE_ID_OF_ANOTHER_TABLE`. It is judged per occurrence, so the same field under a
      `@service` keeps its own defect. An id of the written table's node with a path leading away is
      still `NODE_ID_LANDS_ON_TABLE`.
    * **A payload `ID` with a path of its own is not the written row's id** `done` (`94307f18a`,
      breaking). Run in generated code before the fix: `languageIds` over `film_language_id_fkey`,
      returned by an `UPDATE` on `film`, answered the film's node id, with no defect. An `ID` field
      with no `@nodeId` and no `@field`, with a `@reference` of its own, now takes its node from the
      table its path ends at: `HANDED_ID_OVER_PATH_UNSUPPORTED` with one node there, until "A
      payload id over a foreign key is delivered" delivers it, and `NODE_ID_TARGET_UNRESOLVED` or
      `NODE_ID_TARGET_AMBIGUOUS` with none or several. A path that ends nowhere draws only its own
      defect, and a path inherited from an interface `NO_ROUTE_TO_TARGET`.
    * **A payload id over a foreign key is delivered** `open`. Ruled 2026-12-15 (Alf) that a
      foreign-key reference stays allowed, but no emitter delivers it: `HeldReadQuery`
      takes an id only where the node lies over the handed rows' own table, so without a refusal the
      field answers `null` with no error. Deferred meanwhile as `HANDED_ID_OVER_PATH_UNSUPPORTED`
      for `INSERT`, `UPDATE` and `DELETE` (Alf, 2026-12-28: "Ja, vi legger inn unsupported enn så
      lenge"), the second implementing session landing it; a `@service` payload is refused already,
      by `SERVICE_RETURN_MISMATCH`. This node delivers the id and deletes the deferral.
      The deferral landed (`865007e36`), on an `INSERT`'s, `UPDATE`'s or `DELETE`'s payload field. A
      path back to the written table is deferred too: read as the written row's own id, a category's
      `parentId` would have answered the category itself, and nothing refused it.
      `WRITE_ID_OF_ANOTHER_TABLE` moved to occurrence-bindings, one rule choosing between the two
      codes, and stays where no path joins the tables. Delivery must cover the path back as well.
    * **A `@table` interface with no `@discriminate` and a participant on another table is refused**
      `open`, the first implementing session's after "A single child is looked up by its keys".
      Ruled (Alf, 2026-12-28: "Ja"): a stored defect, for every reader and not `@service` alone.
      Subtypes on one table are told apart by a column and subtypes on several by their tables; a
      `@table` interface is the first kind, so a participant on another table with no discriminator
      fits neither. Today the store accepts `interface Searchable @table(name: "film")` with `Actor`
      on `actor` under a root `@service`, and the generator crashes in `CallEmitter`. A joined-table
      interface, with `@discriminate` and participants on detail tables, is untouched.
      Taken up 2026-12-28. The defect is the type's, raised at the interface's declaration in `table-types`
      beside `PARTICIPANTS_SHARE_A_TABLE`, under a code of its own, whether or not a field returns the
      interface; the manual already states the rule (`polymorphic-types.adoc`). Ruled (Alf, 2026-12-28:
      "1. enig 2. ok"): (1) the sole member on the interface's own table, valid, which today puts both the
      target lift and a participant lift under a root `@service` and so reaches the `CallEmitter` throw, is
      pinned as a scenario and fixed here: the per-participant lift arm takes only a target that binds no
      table, the arms disjoint by construction, and `LOOKUP_KEY_ON_UNBOUND_TYPE`'s clause on an interface
      naming a table of its own goes the same way; (2) one finding per error: the off-table members are a
      stored `table-types` relation that the defect and the participant rule both read, and the participant
      rule writes no row for such a member, so the occurrence readers fall silent rather than each learning
      the predicate. `root-read-refusals`, `faceted-connection-unsupported` and `filter-term-no-route` are
      built on the refused shape and are rebuilt.
      Landed 2026-12-29: `graphitron_off_table_member` and `PARTICIPANT_OFF_THE_INTERFACE_TABLE` at the
      declaration, pinned by `defects/participant-off-the-interface-table`; the participant rule and the
      `argumentMember` / `fieldMember` need claims read the participants, so no occurrence reader refuses on
      the member's account; the sole member under a root `@service` generates and runs
      (`scenarios/table-interface-sole-member`, `TableInterfaceSoleMemberExecutionTest`), its re-read
      selecting rows as that member; generated output otherwise byte-identical. `root-read-refusals` and
      `faceted-connection-unsupported` are rebuilt; `filter-term-no-route` is folded into the defect
      document, its refusal having no valid shape left. Still open here:
      * **A lookup on a sole-member `@table` interface is not refused** `blocked`, on the root's lookups
        leaving the walk's classification. `LOOKUP_KEY_ON_UNBOUND_TYPE`
        keeps its clause on an interface naming a table of its own: lifted, the walk refuses instead
        (`LookupKeyDirectiveResolver.resolveAtRoot` reads the interface as polymorphic). Ruled (Alf,
        2026-12-29: "Ja, vi avviser i stedet for å endre walken."): the refusal stands until the root's
        lookups leave the walk's classification; the walk takes no fix.
      * **The filter term's start off the landing table is gone** `open`. Its `NO_ROUTE_TO_TARGET` arm in
        `graphitron_occurrence_need_entry_defect_rule.sql` and the `COALESCE(it.…)` start in
        `argumentMember` look unreachable now that only the refused layout produced the shape; confirmed
        unreachable, both go. Reachable still, found 2026-12-29: `graphitron_off_table_member` judges object
        members, so an interface on another table that is a member of a table-bound interface is a
        participant, and an argument lands on its table. The refusal is then drawn even at an argument
        binding a column both tables have, a valid schema. Participants that are object members alone
        would close it; `defects/filter-term-interface-member-off-table` holds the arm till then and
        goes with it.
      * **A TABLE participant is not read as several tables** `open`. `graphitron_occurrence_table_facets_rule.sql`
        (`FACETED_CONNECTION_UNSUPPORTED`), the sort-key path rule (`SORT_KEY_ACROSS_PARTICIPANTS`) and the
        service-shape rule (`SERVICE_CHILD_VALIDATION_UNSUPPORTED` at a root) still take a TABLE
        participant for a multi-table container, so a sole-member `@table` interface would be refused
        through them; no document hits it today. Each reads the target's binding instead.
    * **Every producer states what a record it hands over holds** `open`, held by no session. Ruled
      2026-12-18, carried from the closed UPDATE node, whose text at `5804a2103~1` holds the ruling
      in full: a write states its `RETURNING` columns and a service the whole record, and a field
      reading a column is judged against that, so `WRITE_RESULT_HOLDS_ONLY_KEYS`, which holds for
      writes alone today, becomes the general rule. It stands beside "The store, the generator and
      the emitters agree on what a service call can be".
    * **A producer's cardinality is stated for services and routines too** `open`, held by no
      session. Ruled 2026-12-18, carried from the closed UPDATE node, whose text at `5804a2103~1`
      holds the ruling in full: `graphitron_occurrence_producer_cardinality` widens to a service
      (its `result_delivery`, `SERVICE_PAYLOAD_IN_A_LIST`) and a routine (its arity). Its `CHECK`
      still admits `INSERT`, `UPDATE` and `DELETE` only, and `mutation.adoc` says a routine's count
      "is not stated yet". "Routine writes read only the store" and "A service field's fetcher is
      emitted from the store" read it. The service half is done (`52aa5a63a`, the sidekick's): the
      relation has a row for each service whose method's result names a class, counted per parent
      under an object, a `Map` by its value and a `List` in the keys' order by its element.
      `SERVICE_RETURN_MISMATCH`, `SERVICE_PAYLOAD_IN_A_LIST` and
      `graphitron_occurrence_producer_result` read the row where each derived it. That mended a
      fault: a field of one record whose child service answers a `List` of records in the keys'
      order stopped generation on a `ClassCastException`. Held by `service-count.graphqls` and
      `ServiceInOrderExecutionTest`. `LIST_OVER_ONE_VALUE` still reads the method itself, by intent,
      judging the declared field. `graphitron_occurrence_source_key_handed_rule.sql` and the DML
      write's entry defect rule read `INSERT`, `UPDATE` and `DELETE` rows only, as before. The
      routine half stays open and waits on routine writes. Nothing in `plan`.
    * **The payload concept is charted for removal** `open`, held by no session. Ruled 2026-12-25,
      carried from the closed UPDATE node, whose text at `5804a2103~1` holds the ruling in full:
      `graphitron_payload_type` and the `OBJECT` override for a write handing records over are a
      special case of one fact, a type bound to no table holding the records a producer handed over;
      this node charts what reads the special case before anything is removed.
    * **A lifted child that starts at a tenant's table and ends at a global one reads the tenant's
      database** `done` as a refusal (`d0e067e10`, `TENANT_ROW_TO_GLOBAL_UNSUPPORTED`; Alf, 2026-12-29: \"A på alle.\"), `open` for the right read, held by no session. In a build with a database per tenant, a payload field over a global table is read
      through the table that was written, keyed without the tenant: `FilmsRetitledPayload.languages`
      (`@reference` over `film_language_id_fkey`) runs `film join language ... where film_id =
      any(keys)` on `ConnectionKey.defaultSource()`, while the `UPDATE` wrote the film at the
      tenant. Where the default database has no `film` table the statement fails, where the row is
      missing the answer is null, and where another film has that id the language is wrong, against
      `tenant-scoping.adoc`: "never a silent read of the wrong database". Read from generated code
      on 2026-12-29, not run against such a database; the field was in an unlanded test, but
      `scenarios/write-payload-child-connection.graphqls` states the outcome on trunk (`languages`
      `UNSCOPED`, start `KEY_TABLE`, key `film`). Whether every lifted child from a tenant's table
      to a global one does the same is not checked.
    * **A global table read from a tenant's record an `@externalField` hands over is refused**
      `done` (`c487fea81`, the sidekick's; Alf, 2026-12-29, on the tenant forms: run them against a
      database per tenant and refuse what reads wrong). In a tenant build, a global table read by a
      path from a tenant's record an `@externalField` hands over is
      `TENANT_ROW_TO_GLOBAL_UNSUPPORTED`: run against recorded pools, it looked the record up on the
      key with no tenant. The tenant's own rows below such a record, or below the object holding it,
      were read at the tenant, correctly. `plan` was not touched. Ruled by Alf on 2026-12-30: "Rett
      regelen for @asConnection". An `@asConnection` from a tenant's row to a global table read the
      global table in the tenant's database, `graphitron_occurrence_connection_rule` not knowing a
      paged list's table, where the same field unpaged is read right; the rule is corrected and not
      a refusal, landed as `f87bf1c32` (the sidekick's, breaking): the rule reads the table the
      nodes' type is bound to, a connection's result naming none, so the page is `UNSCOPED` as the
      unpaged field is; a page off a handed record was refused already,
      `CONNECTION_OFF_HANDED_RECORD_UNSUPPORTED`. The rule does the same for a field to a union or an interface over
      global tables (seen in the store, not run); the ruling names `@asConnection` only and the
      correction does not cover them, a union or an interface over several tables having no one
      table to look at, so they were asked of Alf apart, the planner advising the global database where every
      member is global and a refusal where the members mix. Alf, 2026-12-30: "En union eller et
      interface under en tenant rad skal leses videre i den tenant-basen. Dersom raden kommer fra
      en global database så må vi bruke en dataloader for hver tenant og disse må bruke egne
      databaser. Dette kan vi avvise enn så lenge." So under a tenant's row the union or interface
      is read on that tenant's connection, and under a global row one whose members are a tenant's
      tables is refused for now, wanting a loader per tenant. Asked again of members that are all global tables under a
      tenant's row, he answered the same day: "Den globale tabellen kan leses fra den globale
      basen." So those are read at the default source, as one global table is. Members mixing
      global tables and a tenant's are named by neither answer; the planner reads them as a
      deferral, a stored defect, the page being one `UNION ALL` on one connection. All of it is
      the sidekick's after its reads off the parent, run with a connection per tenant before it
      lands, and cleared with the R1274 session, whose the page is. The
      correction also refuses two forms accepted before, as their unpaged forms are: a page of a
      global table through a tenant's table (`TENANT_READ_ACROSS_SCOPES`) and a page of a tenant's
      rows under a global row with no key naming the tenant (`UNROUTED_CHILD`), so it lands
      breaking. Its test runs one connection per tenant against the shared database and watches
      which connection each statement takes (`TenantRowToGlobalExecutionTest`).
    * **A `@splitQuery` child through a tenant's table to a global one is refused** `done`
      (`83e37beae`, breaking). Ruled by Alf on 2026-12-29, to the planner's advice to run it against
      a database with tenants first and then refuse it: "Jeg sa at jeg er enig med deg. Vi sjekker,
      og så avviser vi." Run against two tenant databases, `Film.people` over `film_actor` to
      `actor` answered [1, 2], the default database's links, where the tenant's film has [10], the
      connection being decided by the target table alone. `TENANT_READ_ACROSS_SCOPES` is raised at
      the field, and so where the path is one condition. No example schema field is hit. The rule
      stands with `TENANT_ROW_TO_GLOBAL_UNSUPPORTED` in
      `graphitron_occurrence_child_scope_entry_defect_rule.sql`, split from the route defects' rule,
      which had grown past the union depth ceiling. The right read is "A read across a tenant's
      tables and global ones is decided in the store".
    * **An `@asConnection` list under a tenant's row over a global table runs on the key with no
      tenant** `done` (audit 2026-12-30: `f87bf1c32`), held by the sidekick after P3, with a record an `@externalField` hands
      over, which starts as the refused payload fields do and is not judged. Ruled by Alf on
      2026-12-29 ("3. Ja"): both are run against a database per tenant, and refused where they
      read wrong. Such a list gets its
      connection `INHERIT`, not `UNSCOPED`, so it reads the global table in the tenant's database,
      against `tenant-scoping.adoc` ("Every read of a global table runs on the key with no tenant").
      Read from the model's facts (`Film.actorsPaged` over `film_actor` to `actor`) on 2026-12-29,
      not run. Likely cause: the connection rule finds no `producer_result` table for a connection.
    * **The closed UPDATE node's rulings each have a witness** `done` (`e5b6e43aa`), but for one
      test. Checked against trunk on 2026-12-28, 38 of the node's rulings stood in code, tests or
      the manual; the rest are pinned now: an `UPDATE` payload with two data fields reading the
      written row (`update-write`), a payload id field naming its node by `@nodeId(typeName:)` where
      several share the table (`node-id-target-write-payload`), and a bare `ID` with `@nodeId`
      beside `@mutation` as `CLAIMS_CONFLICT` (`claims-conflict`); `mutation.adoc`, `node.adoc` and
      the guidance of `NODE_ID_TARGET_AMBIGUOUS` say the same. The ruling of 2026-12-24 that the
      read rule does not decide lifted children no longer holds, `efa14cbac` (2026-12-27) giving
      `graphitron_occurrence_read` rows for payload fields. A lifted child's own connection is
      stated in the model by `write-payload-child-connection`; its execution test waits on "A lifted
      child that starts at a tenant's table and ends at a global one reads the tenant's database",
      so it pins no wrong read. One loader per occurrence batching across a list of payloads is
      pinned by `ListCarrierServiceProducerExecutionTest` and `AccessorDerivedSourceTest`, and R1300
      was discarded on 2026-12-28 (Alf), `defects/list-over-one-value` pinning a write that declares
      a list of payloads as refused.
    * **A DML write's transaction body is emitted from the store** `done`. `OwnedTransactionBody`
      renders the `OwnedScope.transactionResult` body of every DML write and of a graphitron-owned
      service write, the walk handing in its statement through `renderTransactionalKeyFetch` and
      `perRowLoop` as `ServiceEmission.written` does: the begin companions, the write, then
      `OutboxEmitter`'s success companion with what was written. It is the place R1256 puts its
      begin message on a DML field once it lifts the deferral it stores there.
  * **A polymorphic field's fetcher is emitted from the store** `open`. `DiscriminatedQuery` and
    `PolymorphicLiftQuery` exist; a polymorphic child is L5.
  * **The errors field's fetcher is emitted from the store** `open`. `ErrorChannelRelation` states
    the channels.
  * **A pivot's fetcher is emitted from the store** `in progress` (the R1274 session, 2026-12-31). The
    store renders a pivot two ways: inline in its parent's projection (`ProjectionEmitter.pivot`), and in
    its own unit (`PivotUnitEmitter`, off `PivotQuery`), which both call. The `@splitQuery` half is
    loaded: `graphitron_occurrence_lift_table` gains a third arm, a lift landing as the type a pivot
    aggregates reading off the pivot's table, written once the pivots are, and the child load selects
    `PageValues.Pivoted`, one record per parent from a lateral aggregate over the rows the pivot's path
    reaches, so a parent no row reaches answers a record of null slots, as the inline pivot does. The
    `PIVOT` exclusion is gone, its arm, its CHECK value and `ReadAdmission.Exclusion.PIVOT`, and
    `EmissionCensusTest` states no child read held back. `TENANT_FAN_OUT_NOT_LOADED`'s document moved
    to a `KEY` read. `PivotExecutionTest` (inline against split, the row-less parent, a selection of no
    slot) runs on the store's load. The walk's split pivot is deleted: `LauncherCommands.batchedPivotRow`,
    `LaunchSource.PivotAggregate`, `BatchedRowsFragments.pivotBody` and
    `TypeFetcherGenerator.buildPivotBatchedDataFetcher` are gone, and a pivot member no longer counts
    toward the launch verdict. The classifier's `ChildField.BatchedPivotField` stays, held by the
    walk's leaf census and its parent-key and delivery facts, and goes with the walk's classifier; its
    fetcher arm is a safety net, since the store loads every `@splitQuery @pivot`, whose path is one
    foreign-key hop the store refuses any other shape of. A slot over a database enum column read as
    `String` or `ID` answers the value the database stores; the emitted fetcher takes
    `ColumnValues.literal` by the slot's value column class, as P2 notes.
    The architect advised a new `Shape` with `Projected` instead of a selection variant; the selection
    was kept because a pivot's unit is addressed by coordinate, not by the type `Projected` names, and
    no type's projection selects its rows.
  * **A batched child's fetcher is emitted from the store, on its stated connection** `blocked`,
    on L3 and L4, which render it; this node retires most of `BatchedRowsFragments` once they land.
    It does not wait for the projection units: its `$project` stays the walk's until that tier flips, as
    the store-emitted roots' does (Alf, 2026-11-25). A child `@routine` arrives as the first step of the
    split's join path, never as a `ROUTINE` producer: a split child routine is a `SELECT` producer
    whose path starts at the routine. A faceted child connection's facets are per parent, one
    statement per batch grouped on the parent's index, the `BatchFacets` shape; L4's load keeps it.
    A faceted child connection whose path steps through a `@routine` stays
    `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` until this node renders it.
  * **A connection-typed field's fetcher is emitted from the store, on its stated connection**
    `blocked`, on "A projection unit is emitted from the store, censused" and "The root query fetchers are emitted from the store". A connection field and its count and facet siblings read
    their query and connection off the store. R1119's slice 8e.3 shipped ahead of it on the walk (Alf,
    2026-12-07): the walk's count and facets closures capture the producer's `dsl` wherever the
    `ConnectionKey` has parts, so this node takes a connection below a vouched entity over from the walk
    on the `INHERIT` connection the store already states for it.
* **A multi-row write returning a list emits a list** `done` (audit 2026-12-30: `DeleteEmitter` fetches a `Result` where the write is of many, held by `write-count.graphqls` and `delete-write.graphqls`; read in the code, not run), on "A DML write's fetcher is
  emitted from the store": the walk is not fixed (Alf, 2026-12-03). The generator accepts a multi-row
  `DELETE` or `UPDATE` whose field returns a list of node ids and emits Java that does not compile:
  the rows the statement returns are read with `fetchOne` into a `List<String>`, so javac stops with
  "inference variable E has incompatible bounds". A consumer with this schema cannot build:

  ```graphql
  interface Node { id: ID! }
  type Film implements Node @table(name: "film") @node { id: ID! title: String }
  input FilmTitleInput { title: String }
  type Mutation {
    deleteFilms(in: FilmTitleInput!): [ID!] @mutation(typeName: DELETE, multiRow: true, table: "film")
  }
  ```

  `fetch` with the encoder mapped over every returned row is the shape. When it lands,
  `scenarios/write-hands` gains this delete and pins `matches = MANY` handing `MANY`, which no
  generating scenario states today.
* **A write payload's union carrier generates, and its document is a scenario again** `open` (audit 2026-12-30: the DML family is in; `undecided/write-payload-member.graphqls` is still undecided), on
  "`TypeFetcherGenerator` reads the store, one family of field at a time", its DML write family.
  `undecided/write-payload-member.graphqls` states the sources the store gives a field of a root
  write's payload typed as a union of tables, each member reached from the written rows; the
  generator refuses that carrier today ("not a recognized DML payload data-field shape"), so the
  document went to `undecided` by ruling (Alf, 2026-11-13), the folder's ceiling raised once for
  it. When the DML write family of `TypeFetcherGenerator` reads the store, the carrier generates
  from those sources, the document moves back to `scenarios` and the ceiling comes down.
* **The entity dispatch's tenant routing is read from the store** `open` (audit 2026-12-30: the facts it waits for exist, `graphitron_tenant_column_rule.sql` and `TenantColumnAgreementTest`, R876's node being the stale one), on R876's "The tenant column and the session hook signature are captured".
  `EntityTenantRouting` is filled from the walk's tenant fold over `EntityResolutionBuilder`'s map,
  paired with the store's keys by field list, a disagreement failing the build; filled from the
  store, `EntityResolutionBuilder`, `TenantBinding.EntityRepBound` and the fold's entity arm go
  together, the builder's deletion having moved here from R1119.
* **A root `@routine`'s call is emitted from the store, as a service call's is** `open`.
  The routine's call is rendered from its stated parameter fills as `CallEmitter` renders a service call's, and the walk's root routine path goes with "The walk's root read arm retires, but for the fan-out".
  The call carries each parameter's coercion as `graphitron_occurrence_binding_extraction` states it,
  an enum's constant by name and a list copied into an array among them, which the walk's emitter
  reads directly and so defers; that deferral and the walk's root refusals, each stored at the
  call's fills, go with the walk's root routine path. A path through a list above an array
  parameter's last step stays the store's `ROUTINE_ARGUMENT_PATH_UNSUPPORTED`.
* **A node id's key columns are read from the store alone** `done` (audit 2026-12-30: all four children are done and `ResolvedKeyProjections` and `KeyProjectionRelation` are gone). Two routes state which key
  columns a node id carries: the intent chain, `intent_resolved_node_key_projection` read by
  `ResolvedKeyProjections` into `KeyProjectionCommands` and on to `KeyProjectionRelation`,
  `ProjectedKeyReads` and `ProjectedKeyHost`, and the store's
  `graphitron_occurrence_node_id_slot_projection`, which the store-fed emitters read. The intent route
  emitted for three Query-root `@routine` reads until `ROUTINE_ARGUMENT` went and the store's root
  read took them; the generator's half of it is gone, so it emits for nothing, and what is left of it
  is the intent relations and the defects they feed.
  Nothing it refuses today may be accepted silently once it goes, so the store's gaps close first:
  * **The store refuses what only the intent route refuses** `done`. An untyped `@nodeId`
    with nothing to take its node from is `NODE_ID_TARGET_UNRESOLVED` at any call's parameter; a node
    id at a child routine's step is `ROUTINE_STEP_NODE_ID_UNSUPPORTED`, which takes in the step half
    of `ROUTINE_NODE_ID_LIST_UNSUPPORTED` and yields to an author error at the same slot; and
    `argmapping-key-column` pins the routine roots' slot projection, `KEY_VALUE` and `NODE_ID_RECORD`.
    A node type with no key is the type's `NODE_WITHOUT_KEY` or `NODE_WITHOUT_TABLE` and owes nothing
    at the pair; a `@table` resolving to several tables is `TABLE_AMBIGUOUS`. A schema with no Tables
    class cannot reach the store: the catalog refuses it at construction and capture enumerates a
    schema's tables through that class, so `sql_schema.tables_class_fqn` is `NOT NULL` and the
    readers' null handling is gone. A polymorphic `@nodeId` at a routine's parameter, root or step, one
    id or a list, is `NODE_ID_CONTAINER_NOT_AT_A_SLOT` at the `@nodeId`, both deferrals yielding to it
    (`defects/routine-node-id-container`); a pair projecting a key column out of one draws the pair's
    `ARGMAPPING_KEY_COLUMN_UNRESOLVED` alone, as at a `@service`.
  * **Node-id decode coverage reads the store** `done`. `NodeIdDecodeCoverageFacts`
    counts a decode as installed wherever `graphitron_occurrence_node_id_slot_projection` states one
    at a `SERVICE`, `CONDITION` or `ROUTINE` call's parameter, at a bound
    `graphitron_occurrence_node_id_shape` gives a shape; a projection at a `WRITE` or `EXPRESSION`
    call's parameter installs nothing, no emitter reading one there. Its intent half and its read of
    `intent_resolved_node_key_projection` are gone, so its detection read reach is empty, and the
    ledger's second rail is `Rail.STORE_PROJECTION`. On every valid fact document carrying an
    `argMapping` the store's installs covered the intent half's when it went, and
    `NodeIdDecodeStoreInstallsTest` pins them per call kind and element kind. The walk emits no root routine
    since `ROUTINE_SHAPE` and `ROUTINE_HOP` went, so every `ROUTINE` projection row is the store's
    root read's.
  * **The generator's key-projection route goes** `done`. The walk's held routine roots, the last
    emitters this route rendered a projected node id for, are the store's since `ROUTINE_SHAPE` and
    `ROUTINE_HOP` went, and a Query-root routine is never held back: each reason `RootQuery` could
    hold one back for is refused in the store or cannot arise, so a held routine root is a
    generator-bug throw, and the walk's `LaunchSource.RoutineChain` path went with it. Gone with
    the route: `KeyProjectionRelation`, `KeyProjection`, `KeyProjectionCommands`, `ProjectedKeyReads`,
    `ProjectedKeyHost`, `EmitPlan`'s key projections and `requireEveryProjectionIsReachable`, their
    threading through `TypeFetcherGenerator`, the launchers and `GraphQLRewriteGenerator`,
    `ResolvedKeyProjections` with the throw in its `projectionOf`, and `CommandRelationFragment`'s
    scan of the `command` package. The one emitter that never read a projection, a child field's
    routine step, is refused in the store as `ROUTINE_STEP_NODE_ID_UNSUPPORTED`
    (`defects/routine-node-id-slot`), which replaces the plan's reachability gate. A Query-root
    routine read returning an interface or a union is deferred whatever its path as
    `POLYMORPHIC_RETURN_UNSUPPORTED` (`defects/routine-read-polymorphic-return`).
  * **The intent node-key relations go** `done`. `ArgmappingProjectionDefects`, `NodeIdMessages`,
    `Rejection.unknownNodeIdKeyColumn` and its attempt kind, and the five views, which were the
    whole of the `intent_` family, are gone with their gate entries; the family is retired from
    `meta_family`, and `facts/undecided/resolved-node-key-projection.graphqls` went with the views.
    Each verdict row of `argmapping-projection-defect.graphqls` is pinned to the store code refusing
    it, at the pair, the `@nodeId` or the node type, and so is the type mismatch of
    `node-id-decode-mapped-parameter.graphqls`; the primitive-parameter arm was
    `NODE_ID_KEY_COLUMN_TYPE_DISAGREEMENT` already, and the deferral arm could not fire, every site
    being an emitting one. One case had no store code: a whole composite id an `argMapping` hands
    to a parameter of the node's own record, refused as a bare binding and accepted by the store as
    the whole key landing on the record, as it is where the parameter is reached by name. Alf ruled
    it accepted (2026-12-12), and the document holds it as a near miss.

* **A filter term's and an input build's node id land through a stored fact** `open` (filed 2026-12-28). Where a key
  value lands, the reading table's own column or one `graphitron_occurrence_node_id_carried` carries back, is stored
  for lookup keys alone, in `graphitron_occurrence_lookup_key_landing`; `ConditionQuery` still decides it for filter
  terms, and `NodeIdDecodeQuery.resolve` / `carriedBack` trace join paths in Java to decide it for input builds and
  refuse at emit time. Both move onto a stored landing, the relation widened to filter terms and builds or a sibling
  beside it, so no emitter decides own or carried.

## The order model (2026-12-02)

Designed with Alf and the principles-architect on 2026-12-02.

1. Every list graphitron reads from a table has a deterministic order.
2. It may offer a choice set; if it does, the default is one of the choices.
3. The client picks a choice and a direction; `DESC` reverses the whole order.

```
graphitron_occurrence_ordering_choice (graph_name, coordinate, choice, kind)
  PRIMARY KEY (graph_name, coordinate, choice)
  FOREIGN KEY (graph_name, coordinate) REFERENCES graphitron_occurrence ON DELETE CASCADE
  CHECK (kind IN ('ENUM_VALUE', 'DEFAULT_ORDER', 'TABLE_KEY'))
graphitron_occurrence_ordering_choice_value (graph_name, coordinate, choice, enum value)
  FOREIGN KEY (graph_name, coordinate, choice) REFERENCES graphitron_occurrence_ordering_choice
  FOREIGN KEY (enum value) REFERENCES its enum value
graphitron_occurrence_ordering (graph_name, coordinate, argument_coordinate,
                                default_choice NOT NULL, default_direction NOT NULL)
  PRIMARY KEY (graph_name, coordinate)
  FOREIGN KEY (graph_name, coordinate, default_choice) REFERENCES graphitron_occurrence_ordering_choice
```

Settled with Alf on 2026-12-03:

* Every list has a default. The `TABLE_KEY` choice orders by the primary key; else by a unique key
  whose columns are all `NOT NULL`, the narrowest, then by constraint name; else by every column
  whose type sorts, with a warning.
* An `@orderBy` argument's default value is the list's default: its value's choice, in its
  written direction, else the direction field's default, else `ASC`. A client giving no value and
  one giving `null` read the same order.
* Only an enum value's choice carries data of its own, the value it names, so it alone has a
  subtype relation; the other kinds are told apart by `kind`.
* The per-table children reference the relation that already states the table an occurrence reads;
  a choice that resolves to nothing there is a defect raised earlier in the stage.
* A field with two `@orderBy` arguments is refused.
* A list's choices order the occurrence's target binding, the table it lands on, not the steps
  along its path.
* The order model covers reads. `@orderBy` is refused on every write, and how a write's returned
  list is ordered is decided later.

* `coordinate` is the list field's occurrence: a field takes at most one `@orderBy`, so its choice
  set is keyed by the field. A choice is spelled from what was written: an enum value's coordinate
  (`FilmSort.TITLE`), the field's own for its `@defaultOrder`, and for the primary key a spelling
  no GraphQL name can take.
* The primary key is a member of every set, and so is a `@defaultOrder` beside `@orderBy`; the
  client reaches them only by giving no value. Today's generated helpers already default to the
  primary key; the model now states it.
* What a choice resolves to, its keys, path, completion and index, hangs under the choice per table
  read. A key stores its written direction; a request's `DESC` flips every key and keeps `NULL`s
  last.
* Refused: a `@defaultOrder` beside an argument default value, a default on the order input's sort
  field, and a nullable sort field. A choice with a key written `DESC` now follows `direction:`.
* Order methods are shared by a choice's written source and read table; a fact document pins two
  fields reading one enum value on one table to page on equal columns.

## The seam map (2026-12-01)

Read-only, over the generated sakila sources and the emitters that write them, by three mapping
agents and the principles-architect. A row is a kind of seam; "store" is `no.sikt.graphitron.emit`,
"walk" is `rewrite` and `render`.

[cols="2,2,4"]
|===
|Seam |Subject in the store |Found

|Field to fetcher (`<TypeName>Type.registerFetchers`)
|`graphitron_fetcher`
|The fetcher's method is `field.name()` in three emitters; `GeneratedUnits.fetcherEntryMethod` is used in one. `<TypeName>Type` is concatenated at both ends.

|Fetcher to body (`rows<Field>`, `<field>Call`, `<field>Lift`, re-entry)
|The producer occurrence
|`rows` is three copies of one formula, re-minted again on the polymorphic path; `Call` and `Lift` are formulas in the store's path and the walk's. Parameter order differs by kind, and `null` is passed for an unneeded connection.

|Body to projection unit (`$project`)
|The table-bound type (`graphitron_tabletype_session`)
|`$project` is a literal everywhere; whether it takes the connection is a plan boolean on one side and a stored one on the other; two renderers write `$project` and only the walk's is called.

|Body to condition
|Occurrence and table (`graphitron_occurrence_condition_signature`)
|The one stored signature; two walk call sites decide `env` from `WhereFilter` and never pass `dsl`. The parameter order is spelled in seven places.

|Body to order
|The `@order` on its table
|One `@orderBy` helper name, two signatures; `OrderMethodEmitter` has no caller, and its `orders` package is not a registered output package.

|Result columns (`__rk_`, presence probes, key columns)
|The field occurrence
|Reserved aliases declared twice, held equal by tests; key columns chosen by `case "<field>"` labels.

|Generated code to fixed runtime
|None: the classes are the same for every schema
|Method names are literals in about fifteen emitters; class names minted up to three times.
|===

Against the conventions: 321 registered lambdas in `Connections`, 22 on `PageInfo` and the facet
types and 33 type-resolver lambdas in `GraphitronSchema`; `PropertyDataFetcher` on the `@error`
fields and in `FilmLookupInvalidFetchers`; `Connections`, `Facets` and `Vouchers` shared by several types;
`QueryFetchers` near 10,000 lines and `MutationFetchers` near 9,000; names such as
`...ConnectionConnection` and `Length`; the walk's and the store's root fetchers written in two
styles side by side; `Row2<...>[]` casts under `@SuppressWarnings` in every batched rows method.

## How this item is worked

Three sessions work this item (Alf, 2026-12-28): one plans and organises, two implement in parallel.
This section is rewritten, not appended to, whenever who has what changes.

* **The planning session** holds the graph: node statuses, the critical path, the flips in flight,
  the retired vocabulary and this section. It commits under `roadmap/` only and writes no code, and
  it asks the session that works a node before it changes that node's text.
* **An implementing session** works the nodes it holds below. It notes on its node what landed, with
  the commit, and every ruling with its date and Alf's words, and it reports a fork to the planning
  session before taking it to Alf. A file another session holds is not edited without that
  session's word.
* A node taken up, a design fork and a hand-over each consult the principles-architect, and a ruling
  heard enters the `docs/architecture/` page that owns it once Alf or Filip has signed it off
  (`workflow.adoc`, "Capturing a ruling is a decision").

**Who has what (2026-12-28).**

* The session that drove the DML slices: "A single child is looked up by its keys". It holds the
  rule files `source_key_*` and `lift_source*` of the occurrence-bindings family, `OccurrenceLifts`
  and the lift DDL in `graphitron-model.sql`; its files under `emit` are free again.
* The second implementing session: P4's first slice under "A pivot is stated at its occurrence and
  projected inline", and the payload part of `WRITE_ID_OF_ANOTHER_TABLE`, which refuses a
  foreign-key reference the ruling of 2026-12-15 allows. P2 changes the column rule of the
  occurrence-bindings family and starts when the first session says its rule files are free; P3
  reads `ProjectionQuery` and follows "A single child is looked up by its keys".
* R1274: the root's `@orderBy` helper and the order emitters (its ruling AD), and its landing 7k,
  which reads the lifts per need. The flip of "A child read inline is emitted from the store" is
  one commit with R1274's batched single child (its ruling AJ), agreed with R1274 before it starts.

**How an implementing session works, which has held up.** Alf rules in Norwegian: surface every fork
inline in Norwegian prose with a concrete SDL example and the SQL it runs, give a recommendation, and
never use AskUserQuestion. Sub-agents map, read and convert, one build-running agent per machine at
a time, each on a self-contained brief (the `delegate-to-subagents` skill); the session verifies
what comes back itself and publishes only on a green verification build. Other sessions edit this
item and the code around it all day: read every incoming `chore(R1228)` commit before acting.

Two things a session here meets that are not this item's. The full build can fail
`GraphQLQueryTest.allContentFaceted_countsOnlyRowsOfAKnownDiscriminatorValue` when test classes run
in parallel: `DmlReprojectionExecutionTest` inserts two `content` rows and deletes them only in
`@AfterEach`, so the faceted count sees them in between. It passes alone; file it as a Backlog item.
And a rebase that moves `graphitron-sakila-db`'s `init.sql` leaves the test database stale: re-seed
it as `.claude/web-environment.md` says before suspecting a diff.

## Retired vocabulary

Recorded as each node lands.

* With the walk's joined-table route, absorbed from R1274: `JoinedTableReprojection`,
  `GraphitronSchemaValidator.validateJoinedTableReprojection`,
  `GraphitronSchema.joinedTableReprojectionOf`, `ParticipantRef.JoinedTableBound`,
  `LaunchSource.DiscriminatedTable.Branch.JoinedDetail`, `BatchedRowsFragments.joinedDetailJoins`,
  `TypeBuilder.resolveJoinedTableParticipant` and its diagnostic wording "has no base-resident field
  carrying @reference to name the base->detail join", `DiscriminatedPageQuery.pageOnlyParticipants`,
  `DiscriminatedPageQuery.joinedRoutes` (widened into `discriminatorRoutes`), the page-only filter in
  `GraphQLRewriteGenerator.capturedFrom`, `ParticipantRef.TableBacked`, the discriminated leaves'
  `knownDiscriminatorValues`, `FieldBuilder.knownDiscriminatorValues` and
  `GraphitronSchemaValidator.validateParticipants`.
* With the walk's tenant-slot child reads: `TenantDslEmitter` (`resolve`, `resolveByName`,
  `dslExpression`, `parentRowBinding`, `parentRowRead`, `TenantDslEmitter.readsHandedDownKey`, not
  the generated runtime's method of that name, `singleTenantDeclaration`, `noTenantMessage`), `TypeFetcherEmissionContext.connectionKeyShape`
  and the `connectionKeyShape` parameter of `TypeFetcherGenerator.generate`.

* _lookup_ for a re-read of a handed record or a payload's keys: a lift.
* _load_ for restarting a child's query from its parents' keys: that is a lift; the load is the
  batching before it.
* _lift_ for only the re-read after a service or a write: a lift follows every cut.
* `KeyProjectionRelation`, `KeyProjection`, `KeyProjectionCommands`, `ProjectedKeyReads`,
  `ProjectedKeyReads.installRailOwns`, `ProjectedKeyHost`, `EmitPlan.keyProjections`,
  `EmitPlan.requireEveryProjectionIsReachable`, `ResolvedKeyProjections`,
  `StoreDetections.keyProjections`, `TypeFetcherEmissionContext.projectedKeyHost`,
  `FetchersHelperNames.of` and the projection-fed `decode<Node>Record` helpers: a node id's key
  columns are read from `graphitron_occurrence_node_id_slot_projection`.
* `FieldBuilder.classifyRootRoutineChain`, `RoutineSpentInputPipelineTest`: a Query-root `@routine`
  is a store-owned field, its refusals the store's defects.
* `FieldBuilder.warnOrderNotUnique`, `OrderByResolver.Resolved.Ok.keyless`: `list-order-not-unique`
  and `connection-order-not-unique` are engine lint statements over `sql_row_key`.
* `LaunchSource.RoutineChain`, `LauncherCommands.routineRow`, `PreviousNodeRef.None`,
  `RoutineResolution`, `RoutineResolution.Chain`, `QueryTableField.routine`: a Query-root routine
  read is the store's root read, never held back.
* `RootQuery.RoutineArgument`, `RootQuery.routineArguments`, `Reason.ROUTINE_ARGUMENT`,
  `RootReadEmitter.argumentReads`, `RoutineWriteQuery.Argument`, `RoutineWriteQuery.KeyValue`,
  `RoutineWriteEmitter.argumentRead`: a routine's arguments are read by `RoutineArgumentQuery` and
  rendered by `RoutineArgumentEmitter`, for a root read and a write alike.
* `NodeIdDecodeDisposition.Rail.PROJECTED_KEY`, `NodeIdDecodeLedger.recordProjectedKeyInstall`, the
  _projected-key rail_ and _rail two_: the coverage rule's second install is the store's slot
  projection, `Rail.STORE_PROJECTION` and `recordStoreProjectionInstall`.
* `RootQuery.Reason.ROUTINE_SHAPE`: a root routine read as a connection or in a chosen order is the
  store's root read, through the table path.
* The `DROPPED` role of `graphitron_occurrence_identifying_write_column` and
  `WRITE_SETS_PART_OF_OWN_ID`: a node id of the written row's own node is matched on every column it
  encodes, the ones beyond the covered key as `FILTER`; a component is dropped by `legacyKeyColumns`.
* `Exemption.Retired`, a holding arm for the walk's UPDATE leaves after the flip: deleted with them.
* The walk's DML path: `UpdateRowsWalker`, `KeyMembership`, `CarrierRole`, `UpdateRows`,
  `UpdateRowsError`, `CarrierNullRule`, `AgreementObligation`, `SetColumn`, the walk's `KeyColumn`,
  `ColumnOverlap`, `MatchedKey`, `WalkerResult`, `MutationField.DmlTableField`,
  `MutationDmlRecordField`, `MutationBulkDmlRecordField`, `DmlWriteField`,
  `OperationMember.Write.Dml`, `Write.Update`, `UpdateMatching`, `DeleteMatching`,
  `OperationMember.producesRecord`, `InputArgRef`, `DmlReturnExpression`, `Returning`, `LengthCheck`,
  `WrittenCell`, `ColumnWriteBound`, `DialectRequirement`, `SqlDialectFamily`, `FailOnMissingError`,
  `ProducerBinding.DmlEmitted`, `UngroundedDmlCarrier`, `InputField.SetField`,
  `TableInputArg.setFields`, the input fields' `bound` and `selfReference`, `CarrierFamily.DML`,
  `scanStructuralDmlPayload`, `validateReturnType`, `resolveDmlWriteTableRef`,
  `groundDmlMutationField`, `validateDmlReentryKeyArity`, `collectInputFieldRejections`,
  `ChannelCatchArmEmitter`, `ErrorDispatchFragments.outcomeArm`, `Launch.DML_REENTRY`,
  `LaunchSource.Reentry`, `ProjectedReentry`, `DiscriminatedReentry`, `Invocation.ReturningKeyed`,
  `ReentryRowsFragments`, `reentryRowsMethod`, `EmptyValue.EmptyResult`, `gatedOnEmptyInput`,
  _the walk's UPDATE walker_ and _walker carrier_: every write is the store's whole, its refusals
  stored defects.
* `RootQuery.Reason.ROUTINE_HOP`, `RootQuery.RoutineHop.filters` and a routine step's condition as a
  filter in the read's `WHERE`: a step is a join, its condition methods `RoutineHop.methods` in its
  `ON`.
* `graphitron_path_element_primary_key`: folded into `graphitron_path_element_key`, whose kinds
  name a written primary key beside the written, inferred and matched keys.
* The sort-key step rule's inline inference arms: a path element's inferred and matched keys are
  `graphitron_path_element_key` rows both paths read.
* `RootQuery.Reason.SORT_KEY_NOT_A_COLUMN`: a path key lands on a column or is refused, and a root
  over several tables reading one throws.
* `RootQuery.NotYet`, `RootQuery.Reason` and its `NO_ORDER`, `TENANTED`, `PIVOT` and `NOT_ONE_TABLE`,
  `RootQuery.notYet`, _held back_ for a root and the censuses' held bucket: every root the store
  accepts is stated whole, each shape it cannot read a stored refusal.
* The walk's root read arm and the launcher family: `LauncherCommand`, `Invocation`, `ResultShape`,
  `FacetPlan`, `FieldFacets`, `FacetsQuery`, `RootLauncherRenderer`, `DiscriminatedTableFragments`,
  `OrderingBlock`, `LauncherCommands.Launch`, `verdictOf`, `covers`, `rootCatalogRow`,
  `interfaceRow`, `methodCollisions`, `MethodCollision`, `MethodOrigin`, `sortKeyMethods`,
  `requireResolvedOrderingsAreLowered`, `LauncherRelation.rows`, `rowFor`, `byCoordinate`,
  `GeneratedUnits.launcherMethod`, `ProjectionCall.fromLauncher`, `pivotFromLauncher`, `scopeOf`,
  `GraphitronSchemaValidator.validateLauncherMethodNames` and its "mints the generated launcher
  method" refusal, `TypeFetcherGenerator.buildQueryTableFetcher`, `launcherSortKeyMethods`,
  `PlanCompileGraph.addLauncherEdges`, `LauncherCommandsPipelineTest`, `LauncherMembershipTest`,
  `LauncherAxisPins`, `RootLauncherRendererTest`, `LauncherRelationClosureTest`,
  `LauncherMethodNameValidationTest`, `ClassifiedHarness.launcherProductions`, _launcher row_ and
  _covered coordinate_: a root read is the store's, rendered by `RootReadEmitter` and its siblings.
  With them the order and facet commands only the launcher read: `Ordering`, `SortKeyMethod`,
  `CallWrap`, `PresenceProbe`, the command `Arity`, `OrderByFragments`, `SortKeyFragments`,
  `FacetFragment`, `ColumnTerm`, `ConditionCommand.facets`, `LaunchSource`,
  `LauncherCommands.selectionRestriction`, `JoinedTableReprojection` whole, its deferrals included,
  `GraphitronSchema.joinedTableReprojectionOf`, `GeneratedUnits.orderByHelperMethod`, `sortKeyMethod`,
  `facetBaseConditionMethod` and `facetConditionMethod`, `ReservedAliases.presenceProbe`,
  `TypeFetcherGenerator.buildConditionCall`, `buildOrderByHelperMethod` and the order helpers
  beside it, and `RootReadEmitter.Names.launcherMethod`, now `rowsMethod`.
* `RESULT_EXPRESSION`: a binding kind no relation wrote.
* `graphitron_occurrence_ordering_key_hop` as a plain foreign-key relation: it is the supertype of
  `graphitron_occurrence_ordering_key_hop_key` and `graphitron_occurrence_ordering_key_hop_matched`,
  its pairs in `graphitron_occurrence_ordering_key_hop_pair`.
* The `FUNCTION` skips in the path-key rules: the occurrence ordering relations are reads only, and
  `ROUTINE_WRITE_PLURAL_ORDER_NOT_A_COLUMN` fires on a routine write alone.
* `graphitron_occurrence_absence_reach` and its start and step rules: a nesting occurrence's absence
  is decided a depth at a time from the deepest, each depth reading the rows of the depth below.
* `ProjectionFlip.keepsOf`, `Nesting.keeps`, `readsSelection` and
  `ProjectionEmitter.nestingRegistration`: what a query selects plays no part in a nesting's absence.
* `OutboxHook`, `outboxHook`, the `Optional<OutboxHook>` overload of `renderTransactionalKeyFetch` and
  the `Optional<OutboxHook>` parameters of `emitKeysTransaction` and `perRowLoop`: a
  write's transaction body and its `@outbox` companions are rendered by `OwnedTransactionBody`, which
  the walk hands its statement.
* `ArgmappingProjectionDefects`, its `BARE_NODE_ID`, `MISSING_TYPE_NAME`, `UNKNOWN_KEY_COLUMN` and
  `KEY_COLUMN_TYPE_MISMATCH` verdicts, `NodeIdMessages`, `StoreDetections.argmappingProjections`,
  `Rejection.unknownNodeIdKeyColumn`, `Rejection.AttemptKind.NODEID_KEY_COLUMN` and the glossary's
  `nodeid-key-column`: an `argMapping` binding opening a node id is refused by the store's entry
  defects, `NODE_ID_COLUMN_UNNAMED`, `ARGMAPPING_KEY_COLUMN_UNRESOLVED`,
  `NODE_ID_KEY_COLUMN_TYPE_DISAGREEMENT`, `NODE_ID_TARGET_UNRESOLVED` and `NODE_WITHOUT_KEY`.
* `intent_resolved_node_key_shape`, `intent_argmapping_bound_parameter_type`,
  `intent_argmapping_key_column_candidate`, `intent_resolved_node_key_projection`,
  `intent_argmapping_projection_defect`, and the `intent_` family itself: no relation carries the
  prefix, and `meta_family` no longer rosters it.
* `graphitron_order`, `graphitron_occurrence_order`, `graphitron_order_index`,
  `graphitron_order_sort_key`, `graphitron_order_sort_key_hop`, `graphitron_order_sort_key_landing`,
  `graphitron_order_sort_key_column`, `graphitron_order_completion`, their grains `order`,
  `occurrence-order`, `order-sort-key` and `order-sort-key-hop`, and an order's `order_kind`
  `PRIMARY_KEY` and `WRITTEN`: a list's orders are its choices, stated per occurrence and bound
  table in `graphitron_occurrence_ordering_choice` and the relations under it, the table's own key
  the choice `#tableKey`.
* _the narrowest unique key_ and _fewest columns, then the first by name_ for the key identifying a
  table's rows: the row key is `sql_row_key`, ranked by `sql_constraint.key_position`.
* `OrderMethodQuery.Order.kind`, `RootQuery.DefaultOrder.kind`, `ProjectionQuery.Order.kind` and the
  order method `primaryKey`: an order carries the store's choice, and the table's key is the method
  `tableKey`.
* `graphitron_occurrence_absence_column.nesting_coordinate`, `ProjectionQuery.Absence.columns` and
  _column-mapped field_ for a nesting's absence: a member is provable where
  `graphitron_occurrence_provable_member` holds it, `COLUMNS` or `NESTING`, its nesting occurrence
  on the member and its columns keyed under it, read as `ProjectionQuery.Member`.
* `OrderKeys.LOOKUP_INDEX_ALIAS`, `RootReadEmitter.MAX_ROW_ARITY`: a keyed derived table's index is
  `KeyedValues.INDEX`, and its width `KeyedValues.MAX_KEY_COLUMNS`.
* `LiftEmitter.sourceTable`, `LiftEmitter.sourceTableName`, the per-table `<Table>Source` class with
  its `IDX`, `PARENT` and `FOUND` fields and its `of` and `perParent` factories,
  `InsertEmitter.Rendered.sourceTables`, `ServiceEmission.Emitted.nestedTypes`,
  `RoutinePayloadEmitter.ReRead.source` and `.sourceTable`,
  `TypeFetcherEmissionContext.claimNestedType`: a lift's keys are a local `KeyedValues` table, and
  what a key reaching no row answers is `LiftQuery.Row.slotted`'s.
* `ValuesJoinRowBuilder` and its `rowClass`, `recordClass`, `rowTypeArgs`, `emitRowArrayDecl`,
  `cellsCode`, `aliasArgs`, `onCondition`, `rowArrayType` and `inputTableType`;
  `LookupRows.rowArrayType`, `.inputTableType`, `.aliasArgs` and `.onCondition`;
  `MultiTablePolymorphicEmitter.rowClass` and `.recordClass`; a derived table's `idx` column and its
  positional read `parentInput.field(0, Integer.class)`: every derived table is a `KeyedValues`, its
  index `__idx__`, read by `KeyedValues.index`.
* `FacetsClassGenerator`, `GlobalCommand.Facets`, `GlobalCommand.FacetsRecord`,
  `GlobalCommand.FacetComponent`, `EmitPlan.facetsCommand`, `EmitPlan.facetValueTypeName`, `FetcherRegistrationsEmitter.facetRecordBody`
  and _the plan's facets command_: the facets class is written by `FacetsEmitter` from
  `FacetTypesQuery`, its registrations with it.

## Reviewer findings

Spec → Ready review, 2026-12-02: request revisions, question 2 and the graph's readiness for agents working without local context. Question 1 holds: every field gets a `public static` fetcher on its type's `<TypeName>Fetchers`, generated code reads well and compiles fast, and each seam between generated units is spelled the same way at both ends. The classes, relations, fact documents and doc sections the plan names exist as named, with the exceptions below.

1. **Two nodes read against the 2026-12-01 rulings.** "The fixed runtime is referenced, not spelled" runs against "an emitter queries for what it needs; no commands, no shell" and "the emitter knows best what it needs and in what form": graphitron's own runtime names are the emitter's vocabulary, spelled in `emit`, never stated in the store. Restate it as spelled once in `emit`, or drop it. "A seam is named once" still holds a relation for seam names open; the same ruling settles it: the store states the subject, `emit` derives the name. Record both rulings in the page that owns them (`pipeline-overview.adoc` still describes a functional core returning a command relation).
2. **Names that do not exist.** `ConnectionResult`, `ConnectionRuntime` and `ConnectionFetcherClassGenerator` exist nowhere outside `roadmap/`; `FIELD_WITHOUT_FETCHER` is not stated in `diagnostics-glossary.adoc`, which has no "Named structural errors" section. The branch "A connection's producer returns the connection" mostly narrates landed work: trim it to what is open.
3. **The boundary with R876.** Store facts sitting here belong to R876: "A connection's default page size is stated", "What a callee needs beside its subject is stated on its subject's relation", the five "… is stated" nodes, "The undecided fact documents are sorted", "`graphitron` does no orchestration". Emitter work still in R876 belongs here: the branch "Query.node and _entities resolve apart" (its open nodes "The entity query reads entity facts alone", "The walk's entities are the keyed types alone", "The node lookup's presence is read off the store", "Each direction is pinned"), "The entity dispatch's tenant routing is read from the store", and the emit half of "A routine call is stated per occurrence and emitted from the store, as a service call is". R876's branch "`generate` is a function of the store and the emitted schema" duplicates this item's "`generate` renders from the store and the emitted schema".
4. **Self-contained for agents without local history.** Strip the local session claims ("claimed by C", "E's", "F's", "G's"), which name sessions the cloud agents cannot reach; `spike/order-method` is not on origin; point R876's history at `9333d10f7f^`, not `0721c28fb`; add this item's file to `principles-architect`'s reading list.
5. **Graph hygiene.** The "Every other branch is a supporting track" paragraph appears twice. Quoted titles wrap across lines at several blocking references (the four-title one among them); each goes on one line. "blocked on the same two nodes" under the node before it, which blocks on one: name them. R876's "The participant askers read the occurrence's source tables" is quoted without its "R876's" prefix.

Ready once the two nodes follow the rulings, the boundary moves are made in both files, and the graph names only live symbols and nodes an agent without local context can reach.

### Author response to round 1 (2026-12-02)

All five findings taken, one with a qualification Alf gave.

1. The fixed runtime node is restated as spelled once in `emit`, never in the store, and the two rulings are recorded in `pipeline-overview.adoc` § Planning joins, which no longer describes a functional core returning a command relation (Alf, 2026-12-02, confirming "an emitter queries for what it needs; no commands, no shell" and adding "I consider an sql query a private thing and each emitter should have its own"). The seam-name question stays open: Alf read it as not settled by that ruling ("let's keep it open"), and the node now says so beside his 2026-12-01 words.
2. The connection branch is trimmed to what is open, its fields' fetchers on `<TypeName>Fetchers`, with the design points that still bind; `ConnectionResult`, `ConnectionRuntime`, `ConnectionFetcherClassGenerator` and the glossary claim went with the landed narrative. `FIELD_WITHOUT_FETCHER` is a live code, stated in the store's defect rules; only the glossary pointer was wrong.
3. The boundary moves are made in both files. To R876, under a new branch "What the emitters render from is stated": what a callee needs beside its subject, the connection's default page size, the five "… is stated" nodes and the undecided fact documents; "`graphitron` does no orchestration" joins R876's `generate` branch, renamed "What `generate` reads is stated in the store", whose intro moved here. Here: the branch "Query.node and _entities resolve apart", the entity dispatch's tenant routing, and the emit half of the routine call, as "A root `@routine`'s call is emitted from the store, as a service call's is", R876's node renamed "A routine call is stated per occurrence, as a service call is, claimed by C". The voucher and `PropertyDataFetcher` nodes stay here, now under "The facade, dev executor, registrations and schema class read the store".
4. The session claims are stripped from this item's titles and markers, with every reference to a renamed title updated; references to R876's titles keep R876's spelling. The spike branch is no longer cited, R876's history points at `9333d10f7f^`, and `principles-architect` reads this item when a design touches what is generated.
5. The duplicated paragraph is gone, every quoted title sits on one line, "the same two nodes" names "The projection units are rendered from the store" and "The root query fetchers are emitted from the store" (its two blockers when it was written, at `f34cef02dd`), and every quoted title in both files resolves to a node in the item its prefix names.

Round 2, 2026-12-02: request revisions, question 2 (the boundary). Most of round 1 holds as revised: the agent context, the graph hygiene and the two seam nodes. Round 1's finding 1 was the reviewer's misreading and is withdrawn: a fixed class's API declared once in `emit` and referenced by its callers is the simple form of the 2026-12-01 ruling, and seam names as a relation stay open by design.

1. **The "Query.node and _entities resolve apart" branch moved here, against the maintainer's ruling** (2026-12-02: the session working it completes it). Move it back to R876, with its nodes and the `QueryFetchers` node, until it is done.
2. **The dependency must run from this item to R876 only.** R876's "The tenant column and the session hook signature are captured" and "The shadow tests go with their walk side" block on this item's "The generator builds no schema", while this item's "Routine writes read only the store" and "The entity dispatch's tenant routing is read from the store" block on that same R876 node. Restate the R876 side so it waits on nothing here, or move the node across.
3. **Store work without an R876 node to block on.** "A path key joins through the generated path class" (which family captures the path classes), "The facade, dev executor, registrations and schema class read the store" (the one fact it states) and "A root read across a tenant's tables and global ones is decided in the store" each need the fact stated by an R876 node they block on.
4. **Rendering work that went to R876:** "A write payload's union carrier generates" emits the DML write family's carrier; it belongs here.
5. **Names that still do not exist:** `ConnectionResult`, `ConnectionRuntime` and `ConnectionFetcherClassGenerator` remain in the connection branch, though the response says they went.
6. **A reference in R876 to a renamed title dangles and wraps:** "A routine call is stated per occurrence and emitted from the store, as a service call is, claimed by C" is now "A routine call is stated per occurrence, as a service call is, claimed by C".

Ready once the branch is back in R876, no R876 node waits on this item, the three store facts have nodes in R876, and the three names are gone.

### Author response to round 2 (2026-12-02)

All six findings taken.

1. "Query.node and _entities resolve apart" is back in R876 with its nodes, where it stood, and with it "A node fetcher's root method reads its own query", read as the `QueryFetchers` node: it is the root method `QueryFetchers.node` and `nodes` answer through. "No root verdict is shared, each reader reading the store itself" now waits on it as R876's.
2. No R876 node waits on this item; a check over both files holds it. "The tenant column and the session hook signature are captured" is `open`, its fact stated by capture whatever the walk does, the walk's classifier going with the walk here. "The shadow tests go with their walk side" moved here, under "The generator builds no schema", and "The corpus goes", which waited on it and on nothing else in R876, moved with it; both delete tests that compare the walk against the store.
3. Three R876 nodes, under "What the emitters render from is stated", state the facts: "A table's generated path class is captured", "Whether the entity dispatch and the node fetcher are emitted is stated once" and "A read across a tenant's tables and global ones is decided in the store". "A path key joins through the generated path class" and "The facade, dev executor, registrations and schema class read the store" block on them, and the tenant node here is restated as its emission, "A root read across a tenant's tables and global ones is emitted from the store".
4. "A write payload's union carrier generates, and its document is a scenario again" is here, beside "A multi-row write returning a list emits a list".
5. The three names were in the fixed-runtime and type-generator nodes rather than the connection branch, which round 1's response missed. `ConnectionResult` and `ConnectionFetcherClassGenerator` are gone from them; `ConnectionRuntime`'s units are now the units `ConnectionRuntimeClassGenerator` writes.
6. R876's reference reads "A routine call is stated per occurrence, as a service call is, claimed by C", on one line.

Round 3, 2026-12-02: sign off. The six round-2 findings hold as revised: the "Query.node and _entities resolve apart" branch is back in R876, no R876 node waits on this item, the three store facts have R876 nodes this item blocks on, the write payload carrier is here, the three missing class names are gone from the plan, and the routine-call reference resolves. Every quoted title resolves on one line in the item its prefix names. When the session finishing the Query.node branch lands its `QueryFetchers` node, it edits R876's "A node fetcher's root method reads its own query" rather than adding a duplicate.
