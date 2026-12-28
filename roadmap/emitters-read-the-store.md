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

**Where it stands (2026-12-28).** Emitted from the store: root reads over one table, discriminated
and faceted roots, Query-root routine reads, the node fetcher, the order methods and their dispatch,
`INSERT`, `DELETE` and `UPDATE`, `@service` fields at the root and under an object, root routine
writes, the re-read after each of them as a child load, the fields of an object a producer hands
its records to, most batched child lists and pages, and the schema-shape classes. Still the walk's:
the projection units and the child reads inline, single children, children over participants on
tables of their own, narrowed lists, pivots, a root over several tables, what "Routine writes read
only the store" and "A `Mutation` root's `@routine` is store-owned" still wait on, the fixed
runtime's planning, and the schema the generator builds for itself.

Spun off from R876 on 2026-12-01 (Alf: "We'll take the entire emitter part of R876 and extract it to a
spin off that we work on focused with a handful of sub agents."). R876's emission destination, its
critical path and its emitter branches moved here verbatim. R876 keeps the store's refactoring and
performance work, and this item adds the store facts its emitters need (Alf, 2026-12-02); a node
here waiting on R876 names it as R876's "<title>".

## The plan, as a Mikado graph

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
    ├── A narrowed inline list is emitted from the store
    ├── A node id down a path is projected from the store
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
* **The first seam stated this way is the order method's** `blocked`, on "An order is one emitted method, called by the root's helper and by a child's query". Its subject is the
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
* **A read across a tenant's tables and global ones is decided in the store** `open`. A root read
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
* **An enum's runtime value is stated by coordinate** `open`. It is stated already:
  `graphitron_enum_value.runtime_name` is the value's `@field(name:)`, else its name, and
  `EnumTypeGenerator` reads it (`EnumRuntimeNameQuery`). What is left is
  `EnumMappingResolver.checkEnumConstants`, the one reader of the walk's `EnumValueSpec.runtimeValue`:
  it reads the relation, and `runtimeValue` and its derivation in `TypeBuilder` go. An `@enum` reference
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

* **The walk's read path is gone** `blocked`, on "The projection units are rendered from the store". The subtract of the table-bound read: `ProjectionCommands`, `ProjectionCommand`, `Contribution`, `CallWrap`, `ProjectionUnitRenderer`, `ParentRowDemand`, the `<Anchor><Nesting>` classes and the walk's root fetchers and condition glue go.
  * **S0b. A list over no key is ordered by every sortable column** `blocked`, on "The walk's read path is gone", which it follows: the last slice of "A list's orders are a choice set with its default among them". Where the
    table or a routine's result has no primary key, no unique `NOT NULL` key and no `@defaultOrder`,
    the default orders by every column whose type sorts, with a warning. S1 states that choice; the walk
    orders a keyless list by nothing, so `LIST_ORDER_UNDETERMINED` stays an error until the
    store emits every list's order, and then becomes the warning: a `feat`, with
    `sort-results.adoc`.
* **The projection units are rendered from the store** `blocked`, on the facts below and the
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
  * **A child read inline is emitted from the store** `blocked`, on "An inline list is emitted from the store in its stated or chosen order", "A single child is looked up by its keys" and "An inline child whose path step is joined by a condition method is emitted from the store". A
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
  * **A single child is looked up by its keys** `open`.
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
    closes is a stored defect, not handed to the walk.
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
  * **An order is one emitted method, called by the root's helper and by a child's query** `open`.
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
  * **A narrowed inline list is emitted from the store** `open`.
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
  * **A node id down a path is projected from the store** `open` (filed on Alf's ruling, 2026-12-27).
    A scalar `@nodeId` read down a join path, the census's `SCALAR_PATH` member `Customer.addressNodeId`,
    is the "node id down a path" the projection unit node leaves: the store emitter renders a column
    down a path as a correlated subselect over the steps' column pairs, but not a node id's key
    columns there. `Store.customers` waits on it, being an inline child whose callee, Customer's unit,
    refuses only on it and on the condition step, and so does every unit that waits on Store's.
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
    * **P2. A pivot and its slots are stated at the occurrence** `open`. One row per pivot
      occurrence states its discriminator and value columns, resolved by an equijoin onto
      `sql_column_spelling`, on the table its one hop reaches, held so that the table cannot
      disagree with the occurrence's join path. Each slot is a binding of its own kind, `PIVOT_SLOT`,
      carrying the token its aggregate filters on, the vocabulary's runtime value or else the slot's
      name, written by a stage that runs before the column stage; the column rule then excludes a
      slot on that binding, as it excludes a node id, and its `'pivot'` arm, which matches nothing,
      goes, as do the absence rule's reads of `graphitron_result_pivot`. A fact document claims each
      new relation. `graphitron_result_pivot` stays for the result-reach rules; L12's mark names the
      new relation as its replacement for emitter readers only. A slot leads to its value column's
      Java class too: a `String` or `ID` slot over a database enum column answers the value the
      database stores, through `ColumnValues.literal`, which the walk decides today by asking only
      whether the scalar has any row in `graphitron_scalar_enum_literal`, since a pivot's type can be
      shared with a nested use and the slot does not carry the class. Once the slot states its class,
      the fetcher takes the helper when any use of the field reads a class with a row for its scalar,
      and the rule that asks only about the scalar goes, taking with it the walk's
      `EnumLiterals.pivotResultTypes`, `EnumLiterals.readsAny` and the `enumLiterals.reads` call in
      `FieldBuilder.valueColumnMapsToScalar`.
    * **P3. A pivot is rendered from the store** `blocked`, on P2. `ProjectionQuery` reads the pivot
      and its slots instead of `graphitron_result_pivot`, and the unit renders the SelectField, a
      slot's alias being the name the slot's reader reads, `PIVOT` leaves the census, and
      `ProjectionFlip` no longer counts the pivot's type as a callee. A pivot occurrence with no
      pivot row on a graph the store accepts is an invariant failure. A test compiles the emitted
      unit and calls it.
    * **P4. A pivot's author errors are stored defects** `open`. The walk's pivot refusals still
      stop the build; each becomes a defect a stage writes, so the store's verdict alone accepts or
      refuses a pivot. It lands in two slices. The first needs nothing of P2: the refusals about
      the vocabulary, the projection type, the slots' types and nullability and the path. The
      second waits on P2, which looks up the very columns and tokens it judges: the `on:` and
      `value:` columns, the value's type against the slots', a slot outside the vocabulary and a
      token repeated. The walk's refusals stay until both have landed and go together.
      First slice landed (`119043c0e`): eight stored defects for what a `@pivot`'s field, projection
      type and path say that no pivot can be. `PIVOT_PROJECTION_NOT_OBJECT`, `PIVOT_WITHOUT_PATH`
      and `PIVOT_VOCABULARY_NOT_ENUM` at macro-expansion; `PIVOT_PROJECTION_BOUND`,
      `PIVOT_SLOT_NON_NULL`, `PIVOT_SLOT_NOT_SCALAR` and `PIVOT_SLOT_TYPES_DIFFER` at table-types;
      the deferral `PIVOT_PATH_UNSUPPORTED` at path-claims. They hold on an interface's field too,
      as ruled below. Left of the first slice, in `occurrence-depth-defects`: a list return, and
      `PIVOT_AT_ROOT` on a parent with no row.
      Ruled (Alf, 2026-12-28, answering eight numbered questions; his words in quotes): an argument
      on a `@pivot` field is refused ("Avvis"), as `ARGUMENT_UNBOUND`, where neither the walk nor
      the store refused it and the client's value was dropped silently; `@service` and `@pivot` on
      one field is an error of its own ("Egen feil, disse to direktivene kan ikke kombineres"),
      raised as `CLAIMS_CONFLICT` naming both directives rather than a code of its own (Alf, 2026-12-28: "A"), which needs `PIVOT` to be a claim kind in `graphitron_claim_inclusion`'s family; a
      `@pivot` on an interface's field is checked ("Kontroller"); a projection type a `@routine`
      also returns is allowed ("Ok"), so the walk's refusal of it becomes no defect. A non-text
      `on:` column and a `Boolean` `value:` are handled rather than refused where jOOQ makes it
      simple ("Dette bør være trivielt å håndtere vha jOOQ sin val(verdi, DataType)? Ellers
      defer."), and both are P3's: `DSL.val(token, column.getDataType())` renders the comparison
      rightly, a token that does not convert to the column's type needing a defect at build since it
      would otherwise compare to `null` silently; a `Boolean` value renders `bool_or` under the
      filter, `max` over a boolean being the fault. An enum value column is valid for `String` and `ID` (a database enum's class
      pairs with both in `graphitron_scalar_enum_literal`); the stored rule must keep admitting it.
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
    * **A faceted root connection is rendered from its own query** `done` for every store-read root (`0aa267af88`, by R1274): `RootFacetsQuery` reads `graphitron_occurrence_table_facets` with steps as records of their own, `LauncherCommands.storeRootRow` and its facet translation are gone, and `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` no longer fires on a root routine connection. Left for L4 and the held-back roots: `FacetsQuery`/`FieldFacets` for the batched child, interface and held-back roots, `rootCatalogRow`'s facet arm, which held-back faceted roots (a tenanted one, say) still reach, and the refusal on a child connection stepping through a routine; an `@orderBy` choice follows the helper node as the discriminated root does. As planned: Its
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
    * **A root's condition call and its compile edges read the store's rows** `open`. The callers'
      condition signatures and `PlanCompileGraph`'s edges to the conditions classes still come off the
      walk's `ConditionCommand` rows while the classes are rendered from the store; until they move, the
      generated compiles guard the signatures, and a wrong edge shows only as a missed recompile in a
      dev loop.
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
      emitter's query admits, and `RootQuery` with its `Result`, `NotYet` and `Reason` goes.
    * **The fetcher is called a fetcher** `open`. "Frame" is not graphitron vocabulary (Alf,
      2026-12-01, in `pipeline-overview.adoc`), so as the root emitters split, `FrameEmitter`,
      `FrameQuery`, `FrameConnections` and `RootFrame` are renamed for the fetcher they render, a name the
      walk's `rewrite.generators.FetcherEmitter` does not keep from them (Alf, 2026-12-01), and the word leaves their javadoc, the architecture docs and
      this item's nodes, recorded under `## Retired vocabulary` when it lands. The names are
      `FetcherEmitter`, `FetcherQuery` and `FetcherConnections`, in a `refactor` commit of their own now;
      `RootFrame` is not renamed but goes with `RootQuery`.

* **The walk's root read arm retires, but for the fan-out** `open`. Every root `Query` read is rendered by the emitter whose own query admits it, the walk keeping only a `@tenantFanOut` read, and each reason `RootQuery` holds a root back for that the store already refuses becomes a generator-bug throw naming the coordinate, as the lookup arms did at `c78fff42`. The example schemas hold back one tenanted read (the root censuses in `EmissionCensusTest`), and six reasons no example reaches (`POLYMORPHIC`, `JOINED_DETAIL`, `NO_ORDER`, `PIVOT`, `SORT_KEY_NOT_A_COLUMN`, `NOT_ONE_TABLE`) are each a store refusal or a shape still to state; the walk's refusals at a root are stored at `d797ae1860`. Refused by the store already, so a throw now: `PIVOT` (`PIVOT_AT_ROOT`). `SORT_KEY_NOT_A_COLUMN` is gone (`b6bd14bb59`): a root over several tables throws on a path key (`SORT_KEY_ACROSS_PARTICIPANTS`), and on one table every path key lands on a column or is refused. `JOINED_DETAIL`, `NO_ORDER` and `POLYMORPHIC` are decided each by a fact document of its case, and `NOT_ONE_TABLE`, which seven sites raise, is split before any of it throws.
    * **A root read of a query type not named Query gets its fetcher** `open`. With `schema { query: Api }` the store states `Api.allFilms` as an emitted root read, framed, and the walk classifies no field there (`FieldBuilder` reads the query root as the type named `Query`), so no fetcher is rendered for it and the field answers nothing. Rendering each root its emitter's query admits closes it; the closure check in `TypeFetcherGenerator` skips such a root until then.
    * **A type named like a root that the schema does not bind generates as an ordinary type** `open`. With `schema { query: Query }` beside `type Mutation @table(name: "film")`, the store states no mutation root (`graphql_root_operation` reads the written definition alone), and the walk still takes `Mutation` for the mutation root by its name (`TypeBuilder`'s root names, `FieldBuilder`, `RecordBindingResolver`, `GraphitronSchemaClassGenerator`), so a field returning it is refused as returning no Graphitron type and its fields as mutation fields without `@mutation`. Alf, 2026-12-01: "If we specify the root operation type name for Query then we must specify all root operation types." Dispatching by what the store states closes it; the scenario pinning such a schema waits for it.
    * **A root routine read as a connection or in a chosen order is the store's** `done`. `recentFilmsForActorConnection`, `tilgangerConnection` and `tilgangerSortert` are rendered by the store's root read through the same connection and order code a table's read takes, the routine's call its FROM and the table its rows are read off what the order, seek and count read; `ROUTINE_SHAPE` is gone. `scenarios/root-routine-page` pins a page over the routine's own rows, one over the films a step reaches and an `@orderBy` read, and `RootReadEmitterRoutineTest` runs each, the catalog terminus counted over the joined chain. A faceted routine connection, whose facets the faceted fetcher would group over the bare result table, is deferred in the store as `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` (Alf, 2026-12-09) and is a generator-bug throw in `RootQuery`.
    * **A root routine parameter filled from a node id's key column is the store's** `done`. `actorFilmsFiltered`, `filmsForOptionalActor` and `filmsForOptionalActorFilter` are rendered by the store's root read, through one routine-argument query and renderer (`RoutineArgumentQuery`, `RoutineArgumentEmitter`) that the routine write shares; `ROUTINE_ARGUMENT` is gone, and a parameter the reader does not take (a built input, no fill) is a generator-bug throw, the store refusing both (`PARAMETER_MISMATCH`, `PARAMETER_UNFILLED`). The optional ids are pinned in `scenarios/argmapping-key-column`, and `RootReadEmitterRoutineTest` runs the emitted read.
    * **A root routine parameter filled from a generated scalar's component is the store's** `done`. `graphitron_argmapping_landing_deferral` exempts a call whose producer is a root `ROUTINE`, read or write alike, so `GENERATED_SCALAR_SITE_UNSUPPORTED` holds only a `@condition` and a child routine step, and the store's root read decodes the component through the shared renderer. `Query.noteAlong` in `scenarios/generated-scalar-call`, over the echoing `note_along_path`, is run by `GeneratedScalarCallExecutionTest`, which drives the store-emitted read; `Query.filmsByRoutine` is a near miss in `defects/generated-scalar-binding`, and `generatedScalar.adoc` names the query root.
    * **A root routine read filtered on another table is the store's** `done`. A routine's path step is a join, never a filter, its conditions going in its ON (Alf, 2026-12-09): `RootReadEmitter` renders each step's condition methods there beside its column pairs, so a step written as a condition alone is a join on its condition, and `ROUTINE_HOP` is gone. A condition method stated off the rows' table is a generator-bug throw: the store states a root's signature on the table its field binds, which `scenarios/root-routine-page` pins for a routine read filtered on film, on a `@reference` to language and by a `@condition`.
    * **A root read across a tenant's tables and global ones is emitted from the store** `blocked`, on "A read across a tenant's tables and global ones is decided in the store". The multi-tenant example's `filmHoldings` is held back as `TENANTED` until then.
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
  * **The runtime connection vocabulary goes** `blocked`, on the walk's launchers retiring:
    `ResultShape.Connection` is read by `RootLauncherRenderer`, `BatchedRowsFragments` and
    `LauncherCommands`. `RESULT_EXPRESSION` is no connection vocabulary but an unwritten binding kind,
    alive only in a check constraint and `code-generation-triggers.adoc`, and can go now.
    `RESULT_EXPRESSION` and `ResultShape.Connection` go, with the retirement sweep, as does the
    store answer's carriage on `LauncherRelation` and `TypeFetcherEmissionContext` where the
    producer renderers read the store rather than `LauncherCommand` rows. The facets records and the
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
  * **L3. A batched list or single child is loaded from the store** `blocked`, on "A child read
    inline is emitted from the store", for the single child alone (Alf, 2026-12-17: the store takes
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
    verdict, and `ReadAdmission.Exclusion` names what the walk still loads: `ROUTINE_STEP`,
    `TABLE_PARTICIPANTS` and `SINGLE_RECORD`, each with a node below or elsewhere in this graph, and
    `LOOKUP`, `ROUTINE` and `KEY`. `TENANT_SLOT` is still a stored exclusion
    (`graphitron_occurrence_read_placement_exclusion_rule.sql`), with a node below. Each landing deletes an exclusion and the walk pieces it was the
    last reader of, and `EmissionCensusTest` counts the remainder by reason. The rulings that came
    with the work, all on R1274: no child shape is refused to empty the walk, the store takes every
    shape the walk still reads (S); the load is not discriminator-specific, a discriminated child
    being the plain load plus the participant restriction, selection and lookups (T); a walk piece
    goes when no stored exclusion can still route a shape to it, not when the example's census shows
    none on it (AK); a child page over a path keeps the path's join, so a target row reached twice
    is answered twice (AA); a tenant fan-out on a field a routine answers is deferred as
    `TENANT_FAN_OUT_ON_ROUTINE` (AO), two questions on it still open in R1274's text; every list `CONDITION` and `KEY` held back is taken, for every list (AM); `$parentKeys` means the parents' primary keys and nothing else (AN). `batchedRow` and `LaunchSource.CorrelatedChain` outlive these
    nodes while `@lookupKey` children and the `@splitQuery` pivot read them (R1228's nodes).
    * **A child whose path ends in a routine's rows is loaded.** `open`. R1274's landing 7j2, ruling
      AF. A path stepping on from the routine to a table is loaded already, the routine called per
      row it departs; `ROUTINE_STEP` holds a path ending in a table-valued routine's rows, read as a
      type bound to no table, whose projection the keyed page does not select. As planned: Children
      stepping through a table-valued routine (AF), connection and list: each parent's page calls
      the routine with the parent's values for the parameters its path binds, keyed per parent as
      7a's page is, and joins on from the routine's rows as the path states; the order, condition
      and facets of 7b to 7g read as they do over a table. `ROUTINE_STEP` goes, and with it the
      walk's batched routine child reads. R1299 (a connection node over a routine's rows has no
      `graphitron_occurrence_source`) may touch it.
    * **A child over participants on tables of their own is one narrow `UNION ALL` page per
      parent.** `open`. R1274's landing 7k, ruling Z; it is the slice of L5's page a keyed load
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
    * **The inline discriminated child is the load.** `blocked`, on "A child read inline is emitted
      from the store" for the single child. R1274's landing 7j: the inline discriminated child steps
      aside: the store already states it as a child producer, so it is the load of 7i, and
      `buildTableInterfaceFieldFetcher` with `buildJoinPathCondition` goes once its last reader has;
      a single inline discriminated child flips with every single child in one commit (AJ). A
      `feat`: one statement per parent becomes a load.
    * **A child routed by a column on its parent row is loaded.** `open`. The tail of R1274's
      landing 7i, ruling AP: then the children `TENANT_SLOT` holds back, a landing of its own (AP):
      the tenant slot names the parent column the tenant is read from, the load groups its parents
      by that column's value and runs once per tenant present, and `TENANT_SLOT` goes, with the
      walk's tenant-slot child reads.
    * **"No key" is no row.** `open`. The tail of R1274's landing 7i: the four source-key rules
      (selected, handed, member, service) write a row only for a key that exists, so
      `graphitron_occurrence_source_key.key_constraint` becomes `NOT NULL` and its readers lose
      their empty-constraint branches, and `KEY_TABLE_WITHOUT_PRIMARY_KEY` is raised where the
      relation lacks a row for a producer that takes keys off its parent, which needs that subject
      set stated first, as each rule now derives it inside its own query. A child `@lookupKey` under
      a table with no primary key, which today counts as a read only because the empty row exists,
      is refused there by the same code rather than falling out of the store's reads; and the other
      defects joining the relation stop firing beside the refusal for such a field.
    * **The exclusions `LOOKUP`, `ROUTINE` and `KEY` hold nothing.** `open`. `LOOKUP` is a child
      `@lookupKey`, whose nodes are this graph's; `ROUTINE` is rows a routine returns, deferred as a
      polymorphic return; `KEY` is a producer no source-key rule states, such as a path stepping
      through a routine under a parent with no primary key, a handed record whose path finds no
      start, or a source over several tables. Each is taken or refused by a stored defect, so none
      is left to the walk.
    * **The walk's joined-table route is deleted.** `blocked`, on every node above and on "A child
      read inline is emitted from the store", which flips split and inline single children together
      (R1274's ruling AJ). R1274's landings 8 and 9. The re-read after a DML write is a child load
      since this item's merged step 3, and `discriminatedReentrySource` goes when its last caller
      does. The route goes once a root, a batched child, an inline child and the re-read after a
      write over a joined-table interface are all the store's and nothing else reads it:
      `JoinedTableReprojection`, `GraphitronSchemaValidator.validateJoinedTableReprojection`,
      `GraphitronSchema.joinedTableReprojectionOf`, `ParticipantRef.JoinedTableBound`,
      `LaunchSource.DiscriminatedTable.Branch.JoinedDetail`, the joined branches of
      `DiscriminatedTableFragments` and `BatchedRowsFragments.joinedDetailJoins`, and
      `TypeBuilder.resolveJoinedTableParticipant` with the refusals ruling I made non-fatal. A
      participant on another table is then classified by the walk as an ordinary table type with a
      `$project`, which is what the store's lookups call. R752 (the reprojection's first-wins fold)
      is discarded with it; R1253 is unaffected. Until then R1274's rulings I and M hold: a
      participant's walk error is silenced only where the participant has a stored join and every
      field returning a joined-table interface it belongs to is admitted by the store's page read;
      `DiscriminatedPageQuery.pageOnlyParticipants`, `DiscriminatedPageQuery.joinedRoutes` and the
      page-only filter in `GraphQLRewriteGenerator.capturedFrom` go with the route.
  * **L5. A multi-table page is a narrow `UNION ALL`, then its participants' lookups** `blocked`, on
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
  * **L6. The lift after a service or a write reads through the keyed derived table** `blocked`, on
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
  * **L9. A plural identifying child field is loaded** `blocked`, on L3 and L8. Every parent in the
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
* **A generated helper's name cannot collide with a field's fetcher** `open`. A fault, not a
  refusal: the schema is valid. A fetcher class names its public helpers by the field's name and a
  suffix (`Call`, `Lift`, `Record`, `Answer`, `Written`), so a field `createFilmPayload` beside a
  field `createFilmPayloadCall` generates two members of one name and the class does not compile
  ("reference to dataFetcher is ambiguous"), measured with two `INSERT` fields on `Mutation`,
  2026-12-28. Fields differing only in the case of a first letter are refused already. The fix:
  every helper named by a field's name and a suffix carries a `$`, which no GraphQL name may hold.
  Taken by the second implementing session, in files the first has freed for it, after R876's
  `c-land-ae-dml` lands.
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
  * **The walk's refusals and advisories with no stored defect are listed** `open`. Every
    `Rejection` leaf and `BuildWarning` the walk raises is matched to the stage-written defect that
    states it, or named as a gap a node here drains, as the pivot's and the UPDATE's refusals are.

### An emitter reaches a fact one way `open`

An emitter owns its query and its emission: it reads the store with jOOQ at the grain of what it
emits and renders from the rows, with no command layer and no leaf of the classified model between
them. The gate is behaviour, so execution and compile tests hold each move, and no test reads
generated Java or SQL as text.

* **No test reads generated Java as text** `open`. Each assertion on a generated body is replaced by
  compile or execution coverage ahead of the conversion of the emitter it reads, and
  `testing.adoc`'s renderer-test guidance is rewritten to match. Per emitter, not one sweep: a ratchet
  test counts the readers and only falls, and a test of a walk renderer is deleted with the renderer.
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
  * **An enum value's ordering is read from the store** `blocked`, on the choice set's slices, which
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
  * **A service field's fetcher is emitted from the store** `open`. `ServiceEmission`, `CallQuery`,
    `CallEmitter`, `FillEmitter` and `LiftEmitter` exist; the walk's service arms go. Its fetcher calls
    the loader, which calls the service and lifts a table-bound result through L6.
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
  * **A DML write's fetcher is emitted from the store** `open`. The store states the write
    (`graphitron_occurrence_producer_write`) and has no DML emitter; it releases "A write payload's
    union carrier generates" and "A multi-row write returning a list emits a list". Its transaction
    body renders each companion the store states for the write: an `@outbox` begin message before
    the write, once per call, and the success message after it.
    * **What an INSERT does not take is refused in the store** `done`. Slice 1 of this node flips `INSERT` whole, so every refusal the walk gives an `INSERT` field is first a store defect (Alf, 2026-12-14: a verb flips only once the store refuses all the walk refused for it). New codes: `INSERT_MULTI_ROW`, `FAIL_ON_MISSING_OFF_DELETE`, `WRITE_INPUT_NOT_ONE_OBJECT`, `WRITE_WITHOUT_TABLE`, `WRITE_RETURN_UNSUPPORTED`, `WRITE_DATA_FIELD_DIRECTIVE`, `ERRORS_FIELD_VALIDATION_TWICE`, `ERRORS_FIELD_HANDLERS_REPEATED`; widened: `READ_SURFACE_ON_WRITE` (a `@condition` on the write's own field, which the walk ignored, and on an insert input field), `TABLE_UNRESOLVED`/`TABLE_AMBIGUOUS` (`@mutation(table:)`), `MANY_KEYS_INTO_ONE` (a list input with a single return), `KEY_TABLE_WITHOUT_PRIMARY_KEY` (an `INSERT` or `UPDATE`). The two errors-field rules hold for every errors field, a `@service` payload's included (Alf, 2026-12-14). Pinned in `defects/dml-write-shape`. Five shapes the walk refuses are ruled supported instead (Alf, 2026-12-14), so they get no defect and wait for the emitter: a composite `@nodeId` carrier of the new row's own key, an ID data field in a payload, a list data field under a single input, several data fields in one payload, and an errors-only payload (where the walk throws a `ClassCastException`).
    * **An INSERT's fetcher is emitted from the store** `done`. A store query and emitter for every `INSERT`: the input built into the table's record (Alf, 2026-12-14: through the record, as the store states it, not `insertInto(...).set(...)`), one jOOQ statement for a list, `insertInto(t, columns).valuesOfRows(rows).returning()`, the columns those any record touched and a cell a record leaves unset `DSL.defaultValue`, the walk's own padding, since jOOQ pads a multi-row `set(record)` with NULL; the direct-list and the payload paths are one path, the payload's per-row loop going (Alf, 2026-12-14: jOOQ handles it, no raw JDBC, and where jOOQ does not, find its reasons: its batch API returns no rows, `BatchCRUD` and `DAOImpl` cite jOOQ #3327). Input order is RETURNING's order on PostgreSQL, pinned by an execution test; `MERGE ... RETURNING` with the input ordinal is R1268's first consumer. The payload's fields are lifted from the handed rows, inside `OwnedTransactionBody`; the five shapes above generate. Landed: `INSERT` is a store-owned field; its fetcher, root steps (length check, failure registration) and the fetchers of insert-only payloads are emitted from the store, `DML_WRITE_LENGTH_UNROUTED` is an engine lint rule, and the walk's insert path and the dead `UPSERT` path are deleted. An insert whose argument the store cannot build into the record, or whose answer it cannot read, was a generator refusal (`refusedInserts`) until the store stated it. Decided (Alf, 2026-12-14): no new dialect guard for `INSERT`; the duplicate unrouted refusal during the transition was accepted, and is gone now that the walk's is; RETURNING order stands until R1268. Open, taken to Alf: `@condition` on an insert input field and `@tenantFanOut` on an insert now pass unrefused; whether an insert whose tenant slots are all optional is refused by the store is unchecked; `RETURNING *` against narrowing to the columns read; whether `refusedInserts` becomes a stored defect. Which inputs of an `UPDATE` are its filter and which its values is the store's to state, not the emitter's (Alf, 2026-12-14); a multi-row `UPDATE` stays refused, as a store defect in its slice.
    * **An INSERT writes keys only and refuses in the store** `done`. The write transaction returns the key columns and nothing more; the payload's and the return's further reads wait until Graphitron has committed, and that read is a lift by key (Alf, 2026-12-14: nothing beyond what is strictly needed is fetched from a write transaction). The key columns are the written table's primary key plus, where the payload or the return encodes an ID off the written row, the node key's other columns, stated once per write by the store and read by the RETURNING list, the outbox key and the ID encoding alike (Alf, 2026-12-14, the same rule DELETE needs, where the row is gone after commit). A re-read after commit that finds no row, as under row-level security, is accepted: the field errors and the write stays committed, documented in the manual, with no defect for a non-null return (Alf, 2026-12-14); whether the routine write's rule that rejects a non-null data field should follow is open. `@condition` on an input type used by a write is a defect, whether or not a read uses the type too (Alf, 2026-12-14), raised as an arm of `READ_SURFACE_ON_WRITE`; `@tenantFanOut` on an insert is refused beside `TENANT_FAN_OUT_ON_SERVICE`; an insert whose tenant slots are all optional draws `UNROUTED_INSERT`, pinned by a fact document with its near miss; and `refusedInserts` goes, each case it refuses raised as a stored defect at the stage that owns the absent relation (Alf, 2026-12-14: agreed with the principles architect's read of the defects-as-facts page); a generator refusal of a schema the model admits is a bug in the model (Alf, 2026-12-14). The manual's `@condition`, `@tenantFanOut` and insert pages change with it. Landed: the store's `graphitron_occurrence_producer_write_returning` states the RETURNING columns and the insert, the outbox key and the ID encoding read it; the three refusals are stored; `refusedInserts` is gone, every case it refused already a stored defect. Remaining: the read after commit. On the owned-connection path the field's transaction is still open during the read-back and the payload's child reads, and settles at the next top-level mutation field or the end of the operation, so committing first needs a runtime contract that commits the write early, weighed against a field marked failed, `@outbox(on: ERROR)`, ROLLBACK_ONLY dev mode and tenant timeouts; the manual's missing-row sentence lands with it. Decided (Alf, 2026-12-15): the write field commits as soon as its write is done, the outbox messages with it, and its reads run in a fresh transaction on the same routed connection; under ROLLBACK_ONLY the early commit is a released savepoint, so the operation still rolls back whole. The early commit holds for every mutation graphitron owns the transaction of, the walk's `UPDATE` and `DELETE`, routine writes and a `@service` in graphitron's transaction included; an error after the commit is not claimable by an `@error` handler; and a payload child that fails after the commit leaves the field's value standing, the error at the child's path (Alf, 2026-12-15). Open: the returning rule re-derives which node an ID encodes, a decision `graphitron_occurrence_node_id_type` makes a stage later, so its owner moves there (Alf, 2026-12-15). Landed: every mutation graphitron owns the transaction of commits through `OwnedConnections.commitWrite`, which `OwnedScope` renders for every write emitter, and the returning relation is owned by occurrence-bindings off the node id decision. Decided (Alf, 2026-12-15): a `@service` with `@outbox` and a lift writes its success message from the service's answer as it gave it, since the lift runs after the commit; a row a discriminated lift drops for an unknown discriminator is a re-read that finds no row, so a field error. Left open: a failed early commit is thrown into the fetcher, so a handler can still claim it after its failure messages were written (R1298); a payload field read by a classified fetcher of the keys-only kind gets no missing-row check; the missing row under row-level security has no execution test, which needs a SELECT policy apart from the INSERT policy.
    * **A DELETE's fetcher is emitted from the store** `done`. Slice 2, mirroring the INSERT's order: the walk's DELETE refusals first as stored defects, then the identifying facts, then `DeleteQuery` / `DeleteEmitter`, then the flip and the deletion of `DeleteRowsWalker`, `DeleteRows`, `DeleteRowsError` and the walk's delete path; `MatchedKeys` and `KeyMembership` stay until UPDATE. Ruled (Alf, 2026-12-15): the store states which key a write's input covers and each input column's role, `KEY`, `FILTER` or `DROPPED` (UPDATE later adds `SET`), in relations named for the identifying write, not for DELETE; `multiRow` as written is kept apart from the decided match, a write matching many rows being one whose input covers no key while `multiRow` is set, and what it hands follows from that; a write matching many rows into a single `ID` is refused, widening `MANY_KEYS_INTO_ONE`, and one returning a list emits a list, which folds in "A multi-row write returning a list emits a list"; a list is one statement, `deleteFrom(t).where(row(keys).in(rows)).returning(keys)`, matched back to input order by key, a key named twice answered in each slot; the deleted row's columns beyond the keys need no ruling, the store already refusing them and the returning relation carrying the node key; a superkey or foreign-key `@nodeId` input splits per column by role, while a reference bound to another table and a list-typed column input are deferred as stored defects; `@tenantFanOut` on a DELETE or an UPDATE is refused, and a DELETE whose tenant slots are all optional is unrouted; codes are named for the rule, not the verb, so `UNROUTED_INSERT` becomes `UNROUTED_WRITE` and a write whose input covers no key is one code UPDATE shares; a list data field under a single input is supported, as for an INSERT. A key that matches no row keeps today's reading (Alf, 2026-12-15): answered with the input key, which needs an input keyed by exactly the primary key, directly or through a node id, unless `failOnMissing` fails the call before anything is deleted, a typed error where a handler matches; the store states the reading on the identifying-write row, and the three shapes that admit no answer (a unique key, a filter beyond the primary key, an id needing columns the input lacks) are stored defects of the same stage. Landed (`eb7ff5f4b`): the identifying-write relations, the refusals as stored defects (`WRITE_INPUT_COVERS_NO_KEY`, `MISSING_ROW_UNANSWERABLE`, `FAIL_ON_MISSING_WITHOUT_KEY`, `WRITE_INPUT_LIST_UNSUPPORTED`, `WRITE_ID_OF_ANOTHER_TABLE`, `UNROUTED_WRITE`, the widened `MANY_KEYS_INTO_ONE` and tenant fan-out refusal), and `DeleteQuery` / `DeleteEmitter`, every sakila DELETE rendered and compiled; the walk still emits DELETE. Ruled (Alf, 2026-12-15) on what that left open: what a write hands follows from the decided match, not from `multiRow` as written, so a `multiRow` write covering a key hands one; a payload type shared between a DELETE and a field of another kind is a stored defect for now; a DELETE answering an `ID` off a table with no node is a stored defect of its own, there before the flip; `WRITE_ID_OF_ANOTHER_TABLE` holds for every verb where the id identifies the written row, a foreign-key reference staying allowed; a list write answering one `ID` is `MANY_KEYS_INTO_ONE` for an INSERT too; a key column bound twice reads as `FILTER`; `[ID]` is supported, a null element matching nothing and answered with null. Landed (`59330d705`): the flip; `DeleteRowsWalker`, `DeleteRows`, `DeleteRowsError` and `OperationMember.Write.Delete` are gone; `PAYLOAD_SHARED_ACROSS_KINDS` refuses a payload shared between write kinds, `NODE_ID_TARGET_UNRESOLVED` / `NODE_ID_TARGET_AMBIGUOUS` cover a write payload's ids, the column relation keeps its foreign key behind an index, and a failOnMissing miss is claimable by an `@error` handler. Open: a tenant-routed list INSERT answering `[ID!]`, and a DELETE answering a payload, are refused on an empty list where tenant-scoping.adoc promises an empty answer (`producer_empty` answers only a DELETE's id list); the `BuildContext` id-element messages still name DELETE though only UPDATE reaches them, for slice 3; `hands` is stated both on the producer write and on the identifying-write match, settled in slice 3; the sakila execution tests that committed rows and raced readers beside them are fixed (see "Execution tests are consumers of the shared database").
    * **An UPDATE's fetcher is emitted from the store** `open`. Handed over 2026-12-18: the next session starts at "Where to pick up the UPDATE slice" under "How this item is worked". Slice 3, in DELETE's order: the walk's UPDATE refusals as stored defects first (every `UpdateRowsError` arm, `multiRow` on an UPDATE, and the return and payload checks the store does not cover yet), pinned by fact documents while the walk still emits; then the facts; then `UpdateQuery` / `UpdateEmitter` through `OwnedTransactionBody` and `OwnedConnections.commitWrite`, keys-only RETURNING, the reads lifted after the commit; then the flip and the deletion of `UpdateRowsWalker`, `KeyMembership`, `CarrierRole`, `UpdateRows`, `UpdateRowsError`, `CarrierNullRule`, `AgreementObligation`, `OperationMember.Write.Update`, the walk's UPDATE classification and emission, and `BuildContext`'s DML id-element arm, deleted rather than reworded since no verb reaches it after the flip. `MatchedKeys` outlives the slice (`OrderByResolver.fansOut` reads it). Taken up after the principles architect (2026-12-16): `SET` is a fourth role on `graphitron_occurrence_identifying_write_column`, the row carrying its write's kind so only an UPDATE can hold one, and every reader filters roles positively; the key a write's input covers is stored on its own ahead of the column rule, apart from the miss reading; `hands` moves onto the match for UPDATE as for DELETE, `producer_write.hands` narrowed to INSERT; the length lint and tenant routing read the roles, `SET` for what is written, the identifying roles for routing. Ruled (Alf, 2026-12-16): (a) a `multiRow` UPDATE whose input covers a key matches one row, as for DELETE, and one covering no key is refused under a verb-neutral code; (b) a key column bound twice reads as `FILTER`, a disagreement matching no row, while a column bound twice as `SET` is a stored defect whether the bindings are plain columns or `@nodeId` (proposed to Alf on his question why `@nodeId` should differ: it does not, the role does); (c) a self-reference writing a key column stays supported, a nullable input setting a column another input holds as `KEY` becoming a stored defect, and a nullable straddling reference stays admitted only where its in-key columns are otherwise pinned, as a stored fact; (d) the SET is built through the input's record, jOOQ's changed flags telling absent from null, and a list input keeps the uniform-shape requirement for now; (e) UPDATE keeps its three miss readings (a single row answers null, a list with a payload fails the call with a counted `ZeroRowsMatchedException`, a list returning the table type or ids leaves the missed rows out), stored as `on_miss` values of its own, the RETURNING keys against the input keys telling the miss in the write's transaction, and an empty patch checks its keys exist in that transaction; (f) an UPDATE setting no column is a stored defect of its own (`WRITE_SETS_NO_COLUMN` or near); (g) a payload may be shared between an UPDATE and an INSERT, sharing with a DELETE staying refused; (h) routing reads the identifying roles only, and writing the tenant column through `SET` is a stored defect. Step 1 landed (`810f93419`): the walk's UPDATE refusals are stored defects (`WRITE_BY_FILTER_UNSUPPORTED`, `WRITE_SETS_NO_COLUMN`, `WRITE_SETS_PART_OF_OWN_ID`, `OPTIONAL_INPUT_PINS_KEY`, `WRITE_SETS_TENANT_COLUMN`; `WRITE_INPUT_COVERS_NO_KEY`, `WRITE_INPUT_LIST_UNSUPPORTED` and `UNROUTED_WRITE` widened), the column relation carries its write's kind and the `SET` role. It showed (b), (c) and (h) as first worded would refuse sakila's overlapping composite references (`updateEndorsementOverlap(s)`, `updateBookmarkOverlap(s)`, multitenant `updateFilmSceneParent(s)`), so they were ruled again (Alf, 2026-12-16), replacing them: several inputs binding one column must agree, a disagreement failing the call before anything is written, whether the bindings are plain or `@nodeId` and whatever their roles (two plain fields on one column stay `MEMBER_FILLED_TWICE`); a reference given an explicit null clears only the columns no other input sets or holds as a key, and none that belongs to another reference not being cleared, so `parent: null` on `film_scene` sets `parent_scene_no` null and leaves `film_id`, held by the row's own id (today refused at run time); writing the tenant column through `SET` is a defect only where nothing holds it as a key. Confirmed (Alf, 2026-12-16): an `ID` data field in an UPDATE payload, an `[ID]` return and a list data field under a single input are supported, as for INSERT and DELETE. Ruled (Alf, 2026-12-17): a column a node id of the written table's own node encodes but does not key by counts in an UPDATE's agreement, so `{id: "InventoryUnit:(7, 1)", storeId: 2}` fails before the write and an update does not move the row its id names ("Nei, vi støtter ikke dette"). Step 2 landed (`26ce30ec8`): graphitron_occurrence_identifying_write_key, _overlap (AGREE for an UPDATE, FILTER for a DELETE) and _null_clear (KEPT, SHARED, CLEARED), UPDATE's miss readings ANSWER_NULL, FAIL_COUNTING_MISSES and LEAVE_OUT, UPDATE's `hands` on the match, the lint and routing on the roles. Ruled (Alf, 2026-12-17) for step 3, after the principles architect: several bindings of one column must agree for a DELETE too, a disagreement failing the call before anything is written, so the overlap reads AGREE for every verb and the store, not the record build, decides it; RETURNING carries the key and the columns the write matches on, stated by the store for DELETE and UPDATE alike, the emitter adding nothing; a list UPDATE whose rows have one shape is one statement, and one whose rows differ in shape is detected at run time and updated row by row (not refused, so the manual's "other rows update normally" stands); a list naming one key twice fails at run time before anything is written; no dialect guard for UPDATE, jOOQ answers for dialects. Taken without a ruling, as following from earlier ones: the SET is built from the `SET` role only, never the whole record; the store states one clause per column and write (WHERE, SET or both) rather than a first-row-wins reading; the miss readings render from `on_miss` alone; the input order and the empty-list answer extend to UPDATE; the payload readers become kind-neutral for a payload an UPDATE and an INSERT share. Step 3a landed (`659dfcaba`): the overlap reads AGREE for every verb, a DELETE's dropped column included, and the build renders the agreement check from those rows alone; graphitron_occurrence_identifying_write_clause states each bound column's one clause, WHERE winning over SET (a column only dropped has none, so BOTH never arises), with `may_be_absent` telling the emitter when a list's rows can differ in shape; graphitron_occurrence_producer_write_returning moves to occurrence-lookup-keys and carries the matched columns, DeleteEmitter adding nothing; input order and the empty answer extend to UPDATE. A DELETE binding a key column twice without `failOnMissing` is no longer `MISSING_ROW_UNANSWERABLE`. Open from it: a disagreement reaches the client redacted, as an unexpected error, as it did before the step. Ruled (Alf, 2026-12-17): the disagreement is a client error carrying its message. Step 3b landed (`9f16248b6`): the flip, every UPDATE a store-owned field rendered by `UpdateQuery` / `UpdateEmitter`: the record built with the stored agreement and null clear, the SET from the SET clause's touched columns, one statement for a list of one shape and one per row for mixed shapes, a key named twice failing before anything is written, the miss read from `on_miss`, an empty patch checking its keys in the write's transaction, keys-only RETURNING from the store, the answer lifted after the early commit; an agreement failure on an UPDATE or a DELETE reaches the client as `GraphitronClientException`; the walk's UPDATE classes stay until step 4, held by a temporary `Exemption.Retired` arm. Ruled (Alf, 2026-12-17), replacing the superkey rule an earlier sis request introduced ("as Graphitron 9 did"): every column a node id of the written row's own node encodes is used to look the row up, for every verb and whatever else the input type binds ("Dersom nodeid inneholder to kolonner så mener jeg vi i utgangspunktet skal bruke alle for oppslag"); ignoring or phasing out an id component is done with `@node(legacyKeyColumns:)`, Filip's narrowing of the key. Landed (`00cf55b6f`, breaking): the `DROPPED` role is gone, the id's columns beyond the covered key are `FILTER`, `WRITE_SETS_PART_OF_OWN_ID` is retired, a DELETE keyed by such an id still answers a miss with the id sent. Open, after the principles architect: `may_be_absent` is stated but `UpdateEmitter` always detects shape at run time; RETURNING is de-duplicated and the key checked in the emitter rather than by the relation's key; `_null_clear`'s input path is parsed out of the coordinate; which emitter renders a payload an INSERT and an UPDATE share is first-row-wins; `WRITE_SETS_NO_COLUMN` reads roles, not clauses, so an input whose every column lands in the WHERE (`restockInventoryUnit`) runs as an empty patch; a DELETE with a plain field beside its own id stays `MISSING_ROW_UNANSWERABLE` without `failOnMissing`; Ruled (Alf, 2026-12-18) on those two and landed (`ccc76bbeb`): `WRITE_SETS_NO_COLUMN` reads the SET clause, so an UPDATE input of an own id and a field binding a column the id encodes (`{id, storeId}`) is refused (sakila's `InventoryUnitUpdateInput` gains `filmId`); a DELETE without `failOnMissing` answers a miss with the id it was sent where every filter column beyond the covered key is one its own id encodes, a sibling field binding it having to agree (`{id, storeId}`), while a plain filter the id does not encode (`{id, filmId}`) stays `MISSING_ROW_UNANSWERABLE`, since a miss there could leave the row standing. a component of an id can be dropped by `legacyKeyColumns` but not replaced by another column. Step 2, as planned: the covered key stored on its own, the agreement of columns bound more than once and the columns a null clears stated per write, UPDATE's miss readings, `hands` on the match, and the lint and tenant readers on the roles. Ruled (Alf, 2026-12-17), relayed from R876: an UPDATE payload with two data fields re-reading the written table (`type FilmEcho { film: Film, again: Film }`, `defects/write-tables-disagree.graphqls`'s `updateFilmTwice`) is valid, each field a lift by key after the commit, so the walk's "declares 2 data-channel-shaped fields" refusal is not carried into the store ("Vi støtter form 6"); an `ID` data field in an UPDATE payload resolves its node as INSERT's and DELETE's do, `WRITE_WITHOUT_TABLE` with no table, `NODE_ID_TARGET_UNRESOLVED` with a table no node type is over, the one node type's `typeId` and key columns where exactly one is, and `NODE_ID_TARGET_AMBIGUOUS` where several are, resolved by `@nodeId(typeName:)` on the payload id ("Dersom den samme tabellen er bundet til mer enn en type så vet vi ikke hvilken @node-konfigurasjon som skal brukes her"); all four pinned for UPDATE beside their DELETE twins in `defects/node-id-target-write-payload.graphqls`, and the walk's id-echo refusal (`FieldBuilder`'s `IdElement` arm on UPDATE) goes with the flip. Ruled (Alf, 2026-12-17), replacing the 2026-12-16 confirmation's "a list data field under a single input": for every verb, a write payload's data field is single-valued where the write answers at most one row and a list where it can answer several. An INSERT of a single input answers one row whether or not the input covers a key, so `createFilmListPayload`'s `films: [Film!]` is refused as a key-covering `film_actor` insert's list would be; an UPDATE or DELETE whose input identifies one row answers at most one. An INSERT of a list input, and any write with `multiRow` or a list of keys, can answer several, so `deleteFilmsOfReleaseYear`'s `deletedIds: [ID!]` stays valid and `retitleFilm` answering `films: [Film]` is refused. Both directions widen an existing code and add none: a list over a write answering at most one row is `LIST_OVER_ONE_VALUE`, a single value over one that can answer several is `MANY_KEYS_INTO_ONE`, widened to `multiRow` for every verb (it holds a filtered DELETE already). A `@routine` write's count comes from the routine's declared return where the store states it, and routine writes stay out of the rule until it does; at recording no relation states it (`sql_routine` and `graphitron_routine_result` carry no row count), and the slice says which held when it lands. Refusing `createFilmListPayload` is breaking; its `insertShape_*` case moves to the refusal. Ruled (Alf, 2026-12-18), on the fork the handover left for the payload an INSERT and an UPDATE share: every mutation field returning one payload type hands it the same source, so `FilmPayload.film` reads the same source whichever write produced it and lifts from that known source object, agnostic to where the result came from ("Begge feltene på mutation må returnere den samme typen slik at FilmPayload.film får eksakt samme source"); the payload's fields are rendered once, kind-neutral, and nothing refuses two writes sharing a payload as such, a write that cannot fill the payload's source being refused at its own field (`WRITE_TABLES_DISAGREE` refuses `updateFilmAsActor` so today). Ruled (Alf, 2026-12-18): how many rows a write answers is stated once for every verb, in one relation split by kind, the two copies today (`graphitron_occurrence_producer_write.hands` for an INSERT, `graphitron_occurrence_identifying_write_match.hands` for an UPDATE or DELETE) and the defect rules' inline re-derivations going, and the cardinality rule reads the decided count, not `multiRow` as written. Ruled (Alf, 2026-12-18): `OperationMember.Write.UpdateMatching` and `DeleteMatching`, walk arms for a write by filter the store refuses (`WRITE_BY_FILTER_UNSUPPORTED`), go in step 4. Done (`3faa2b70b9`): `may_be_absent` is dropped, RETURNING and the key in it are read as the store states them, and the null clear is matched by the input occurrence's coordinate. Ruled (Alf, 2026-12-18): a write can answer several rows where its input argument is a list or it carries `multiRow: true`, and otherwise answers at most one, read off what the author wrote rather than the decided match ("Ja, nesten. MultiRow bryter mønsteret"); this states what the count is, and the same day's ruling that it is stored once stands. `multiRow: true` means a list for every verb, an input covering a key included, replacing the 2026-12-15 reading that a `multiRow` write covering a key hands one (decided in another session, relayed: "multirow == list"); it still matches one row per key, the list then holding at most one per input. A mutation answers one payload, a wrapper whose fields carry the list ("Videre så er Payload normalt sett en wrapper. En mutasjon har én payload, denne kan wrapp mange resultat"): a list of payloads on the mutation root is `LIST_OVER_ONE_VALUE`, which its mutation-root arm already refuses, and each payload field is judged against the write's count as any field is against its source, `MANY_KEYS_INTO_ONE` for a single value over several and `LIST_OVER_ONE_VALUE` for a list over one. The manual's "matches one row per input whatever `multiRow` says" (`docs/manual/reference/directives/mutation.adoc`, DELETE and UPDATE) changes to say what the write answers. Landed (`1bde037c29`, breaking): both `hands` columns are gone and the fields are judged against the count for every verb, but the count was read as "no relation states it" and is re-derived in eight places (two defect-rule arms, two lift arms, the UPDATE miss reading, the three emitter queries). Ruled (Alf, 2026-12-18), correcting that reading: "Jeg har ikke sagt at ingen skal lagre dette. Jeg har sagt at vi lagrer fakta som flere trenger slik at ikke samme utledning skjer flere steder. Vi går ikke for enkleste løsning. Vi går for riktig løsning. Her må vi rydde opp." The count is stored once and every reader reads it; `graphitron_occurrence_identifying_write_match`, which nothing but a test reads after `1bde037c29`, is deleted ("Enig"). Landed (`713b7a653c`, `a09ba044f5`): the count is stored once in `graphitron_occurrence_producer_cardinality` (keyed by producer occurrence, split by kind, ROUTINE to join it later), every reader reads it, `graphitron_occurrence_identifying_write_match` is gone, and a keyed `multiRow` UPDATE and DELETE run in sakila answering a list of one. Recorded on 2026-12-18 and withdrawn the same evening: rulings A to D on a payload source stated on the payload type, rendered by a payload-specific emitter. Alf: "From what I can see, there is no difference between a payload and any other result", and "the payload type, as we declare it, it declares needs that the producers must be able to fill. And so we have all of the ideas captured already here. And we should look into our model again to make sure that we don't make another side branch." A survey after the principles architect found the general chain whole (the declaration's needs, `graphitron_occurrence_producer_result`, the source claims and `graphitron_occurrence_source`, `graphitron_path_need`, the path and lift, the need defects) and writes entering it at one point, wrongly: `graphitron_occurrence_producer_result_rule.sql` states a write returning a payload as an `OBJECT` of no class, though it hands records of its written table, and every write-only branch follows from that (the `writePayload` and `writePayloadMember` source claims, the write's table taken from its payload's fields with `WRITE_TABLES_DISAGREE`, the write arm of `RESULT_SHAPES_CONFLICT`, `PAYLOAD_SHARED_ACROSS_KINDS`, the written-table node-id rule, the payload arms of the cardinality defects, and the four payload renderers, `payloadFieldMethod`, `sharedPayloads` and `LiftQuery.writePayloads` in the emitter). Alf on the write's transaction: "a mutation ends the transaction before we do further reads. So the payload is the result of the smallest transaction we can do", new queries starting from the payload; the store states that split already, `graphitron_occurrence_producer_write_returning` and the miss readings in the transaction, every lift under a handed source after it. Alf also: a write can return metadata about the operation (rows updated and more), its shape chosen when the query is produced, filling a record of graphitron's own so the payload's fetchers stay simple. Ruled (Alf, 2026-12-18, "I agree" to all four): (1) a write's table is what its author declares, `@mutation(table:)` or a `@table` return, never taken from its payload's fields, and a write declaring neither is `WRITE_WITHOUT_TABLE` (breaking); (2) each producer states what a record it hands holds, a write its RETURNING columns and a service the whole record, a field reading a column judged against it, generalising `WRITE_RESULT_HOLDS_ONLY_KEYS`; (3) a payload field needing metadata of the operation (`updatedCount: Int`) is an item of its own (R1281), the connection's `totalCount` the precedent; (4) `graphitron_occurrence_producer_cardinality` widens to services and routines, the service `result_delivery` arm, `SERVICE_PAYLOAD_IN_A_LIST`'s count and the routine arity derived from the query root reading it. Order: a write hands records of its written table and the `record` claim reads the parent occurrence's producer result, the write-only claims, the write arm of `RESULT_SHAPES_CONFLICT` and `PAYLOAD_SHARED_ACROSS_KINDS` going with it; then (1); then (2); then (4); then one emitter for a payload's fields reading the lifts and node ids under a handed source. Landed (`57e3f40462`, `1f1a3238ba`, `252cf724c7`): a write hands its payload records of its written table, the general `record` claim reads the parent occurrence's producer result, `writePayload`, `writePayloadMember` and `PAYLOAD_SHARED_ACROSS_KINDS` are gone, the payload readers read `graphitron_payload_type`, and an INSERT and a DELETE sharing a payload run in sakila; the write arm of `RESULT_SHAPES_CONFLICT` stays, the general arm judging at the type grain. Taking up (1) showed the emitter ignoring a payload re-read's path: with the payload-field arm gone, `refileInventoryUnitWithFilm @mutation(typeName: UPDATE, table: "inventory")` answering `{ inventoryUnit: InventoryUnit, film: Film }` is stated right (inventory, handed, to film over `inventory_film_id_fkey`), but `LiftQuery.writePayloads` projects `Film` over the key table and the output does not compile. Ruled (Alf, 2026-12-18, "Ja"): the payload emitter step goes before (1), (1) waiting unpublished until a write payload's fields follow their path. Ruled (Alf, 2026-12-23), replacing that order: a field of a write's payload reads only the records the write handed it, of the written table, and a field bound to another table is refused at the field as a stored defect naming both tables (`WRITE_PAYLOAD_FIELD_OF_ANOTHER_TABLE` or near, the errors field exempt), the author reaching the other table through the written type's own field (`InventoryUnit.film`) ("Jeg er enig i avvisningen, jeg ser ikke verdien av konstruksjonen for refileInventoryUnitWithFilm", and "Ja, det stemmer" to that reading). The emitter step dissolves: no write payload needs a path under a handed source, so `LiftQuery.writePayloads` keeps rendering the empty path; two writes reaching one payload field by different lifts can only write different tables, one of them then refused by the new defect, so no code of its own is needed; the reproduction is dropped and `defects/write-payload-reread-other-table` pins the refusal in (1). Services are outside the rule (`FilmReviewWithFilmPayload` reads its service's record) and are judged in (4). Order: (1) with the refusal, then (2), then (4), then step 4. Ruled (Alf, 2026-12-23, "Jeg er enig", after the principles architect): the refusal is decided in the need, not beside it: a path-need claim rule for a field of a write's payload, ranked above `fieldTableBound`, starts and lands the need on the written table, so its path is empty by construction and no route is stated, the refusal being the stored mismatch between the need's landing and the target type's table, and the route defects (`NO_ROUTE_TO_TARGET`, `ROUTE_AMBIGUOUS`) having nothing to judge there; `WRITE_ID_OF_ANOTHER_TABLE` folds into the one code, renamed `WRITE_PAYLOAD_FIELD_OF_ANOTHER_TABLE` (breaking), its `ID` arm judged by the node and its data arm by the `@table`, both naming the written table and the field's; a written path on such a field (`@reference`) is refused under the same code. `WRITE_TABLES_DISAGREE` stays apart, the written table there being undecided. Withdrawn (Alf, 2026-12-23), both rulings above and the order they set, once built (on `work/write-declared-table`, unpublished) the refusal took a claim rule of its own, exclusions where a written path is followed, a four-arm defect and the rule's name in Java, and a scalar field writing a path would have taken more: "Generelt sett er jeg av oppfattelsen at alle typer med unntak av rottypene er bundet til et resultat og at vi strengt tatt burde kunne støtte stier gitt at 1. felttypen er tabellbundet og 2. resultatet kan løftes til en tabell. Nå lager vi mye unntak og ekstra kompleksitet. Er det lurt?", then "Ja, og vi jobber for å fase ut walk" to withdrawing. A write's payload field is judged by the general chain as `d61a2f7cb5` states it: a need from the written table, handed, to the field's table, inferred or written, `NO_ROUTE_TO_TARGET` and `ROUTE_AMBIGUOUS` as for any field. The 2026-12-18 order stands again: the payload emitter step first, a write payload's fields rendered along their path under the handed source by the store's child loads (`ChildLoadQuery` loads lists since R1274's landing 7i), then (1). The walk is being phased out, so the step is not shaped around the walk's answers. `WRITE_ID_OF_ANOTHER_TABLE` stays as it was. Ruled (Alf, 2026-12-23), on how the step is built: a write is a load, and its payload's fields are lifts after it like any lift after a load ("Jeg ser ikke at denne liften er annerledes enn en hvilken som helst annen lift etter en load"), so the step is the first piece of L17, one lift population read off `graphitron_occurrence_producer_lift` for every lifted child, the source's count and the path's reach read as data, not a payload renderer of its own; `writePayloads`, `routinePayloads` and the payload-only populations go into it. Ruled (Alf, 2026-12-23, "Ja"), after he challenged R1274's `SHARED_FIELD` exclusion ("Jeg tror vi kan forenkle ytterligere. Jeg utfordrer R1274 sitt unntak"): a field's lift is a fact per field and source table, its occurrences with one source table sharing it by construction and a fetcher wired once per field choosing among several by the table of the record it is handed, so `SHARED_FIELD` goes and nothing is refused at the type. One source per type was weighed and rejected on a count the same day: sakila has 9 types with no table reached from several sources (`OccupantLocation` under `customer` and `store`, `TranslatedTexts` under `film_translation` and `film_actor_note` and from a service), the fact documents 42, nesting objects reused under several tables; `SHARED_FIELD` holds on 0 sakila reads and on 2 fields of the fact documents. Ruled (Alf, 2026-12-24, R1274's ruling AJ, superseding AI): single children flip to the stated rule in one commit, split and inline together, in "A child read inline is emitted from the store"; a single child is a lift whose path reaches at most one row per parent, slotted, and `SINGLE_RECORD` goes in that commit (23 sakila reads, 13 held by nothing else), the manual's null passage restated to the store's answer. Ruled (Alf, 2026-12-24, on the payload step's first build): the read rule does not decide lifted children, the lift row is their verdict ("ok"); a write payload's lift is two stages, the handed rows re-read by their keys first and the field's path followed from them after, so a handed key whose row is gone throws and a miss along the path is an ordinary answer ("Stien kommer inn i bildet etter liften, så reread skjer med radene write hands back by their keys"), and `WRITE_DATA_FIELD_DIRECTIVE`'s message stands; a `@routine` step on that path is rendered as a step like any other, with no deferral ("Liften skjer først, deretter håndteres path hvor routine er et step / en enkel join. Det er ingen forskjell på dette kontra et tilsvarende tilfelle uten lift"), so the first build's `LIFT_THROUGH_ROUTINE_UNSUPPORTED` does not land; and a lift always batches every handed record, never per parent ("Vi skal alltid batche ... Løft skjer etter load"). Agreed the same day: whether a lift re-reads the handed rows is a capture decision, not a Java predicate. Ruled the same day, sharpening an approval ("Høres bra ut") of a proposal that dropped the handed rule's fused start everywhere: where a write, a service or a routine read hands the records, the start is given, and only where the store chooses freely does it choose the start ("Ved en mutasjon eller et service field eller lignende så er starten gitt. Vi kan ikke gjøre smarte valg. Andre steder står vi friere og vi utleder og gjør de smarte valgene i storen. For emitteren er det med andre ord ingen forskjell"), so such a lift starts at the handed table, re-reads the rows by their keys and takes its path's steps after, the fused start staying for child loads and the emitter reading the stored start alike for both; also approved: a routine step's arguments are read by the stored extraction, never as sent; a root field returning a list of payloads, lifting once per payload, is filed as R1300. Ruled 2026-12-25 (Alf: "Ja"): the start is given for every producer whose output is given, a write, a service, an `@externalField` or a routine, at the root or under a parent, the store deciding it from the producer's kind; and a routine step's argument parameter is a binding of its own, a subtype under the binding supertype, so its extraction is the one extraction fact. Ruled the same day (Alf: "Enig med B"), withdrawing the gone-row throw the series had built from a reading of the 2026-12-24 ruling that ruled only the start: a handed row that is gone or hidden answers as an ordinary miss for every producer whose output is given, null in a single slot and left out of a list, a write's own answer included, so the found flag, `missingRows` and every read-back throw go; the start stays given. Child-position services and `@externalField` pages, whose stored start the walk ignores, are L21. Ruled 2026-12-25, correcting how B's "left out of a list" reads ("Dersom skjemaforfatteren oppgir not null på film-elementet så er dette dårlig design. Jeg er ikke overbevist om at det å filtrere bort bom er riktig." and "Generelt sett så bør mutation-resultat matche rekkefølge på mutation-input."): a mutation answers in its input's order, every handed record in its own place. A record with one answer that misses is null in its place and never filtered out, a non-null element type being the author's choice; a record with many answers contributes nothing. So the null filters on a write's top-level list and on a service's root lift (`CallEmitter.liftTail`) go, and an update input whose key matches no row, stored as `on_miss = 'LEAVE_OUT'`, answers null in its place too. Landed 2026-12-25 with the payload step and (1): a write names its table with `@mutation(table:)`; a root producer's payload fields are one lift population (`LiftQuery.children`), always batched, starting at the handed key table and stepping through a `@routine` as `RoutineStepEmitter` renders it, its arguments bound through `graphitron_occurrence_binding_step_parameter`; the found flag, `missingRows` and every read-back throw are gone; `on_miss = 'LEAVE_OUT'` is gone, and every list a mutation, service root or polymorphic root answers keeps a miss null in its place. Next: step 3, the shared-field work. Ruled 2026-12-25 for step 3, after the principles architect ("Ja" to all five): a payload field is an ordinary lifted child, so (a) it loads through a loader per field and source table, as child loads do, reading the key off each record handed, which batches across a list of payloads and dissolves R1300; (b) the lift is stored keyed by field and source table, the occurrences referring to it, so two occurrences cannot disagree and nothing groups in Java (the 2026-12-23 ruling read directly); (c) every lifted child runs on its own occurrence's stated connection, never the producer's; (d) the step splits: 3a moves payload fields onto that fetcher, deleting `payloadRenderedBy`, the `FetcherOwnership` merges, the payload-type generators, `payloadFieldMethod`, `RoutinePayloadEmitter.reRead` and `Answer.Payload.keysOnly`; 3b gives child loads the same dispatch by source table and `SHARED_FIELD` goes; (e) the payload concept is mapped for removal, `graphitron_payload_type` and the `OBJECT` override for a write handing records, the general fact being a type with no table holding the records a producer handed, taken into 3a if the move frees it, else its own node. Revised 2026-12-26, (b) withdrawn after the cost was laid out ("Hva vinner vi på å gå bort fra occurrence grain her? Jeg ser det ikke. Videre bekymrer jeg meg for at det låser oss til en modell som er mindre kraftig."): the lift and its path stay at the occurrence grain, which can state what a field-and-table key cannot (arguments, conditions, tenant and connection, a chosen start, reach per occurrence). (a) becomes a loader per occurrence, still batching over every record the occurrence hands, so R1300 still dissolves; the fetcher wired once per field chooses its occurrence by the execution path, which is what an occurrence coordinate is, one lift method per occurrence and nothing merged; 3b gives child loads the same choice by path, and `SHARED_FIELD` goes for every type with no table. The 2026-12-23 ruling, read as Alf meant it ("det jeg prøvde å fange den 23. var at lift mekanismen er generell og den samme for alle steder hvor vi starter en ny spørring utenfor rotfelt"): one lift mechanism wherever a query starts outside a root field, not a dispatch by source table. Ruled 2026-12-26 after 3a was built and verified (branch `work/payload-fetcher`, not on trunk): 3a and 3b merge ("Vi slår sammen."). The split was drawn when (b) would have made 3a a mechanism of its own; with the occurrence grain kept, 3b is the same dispatch by path over more parents, and what the split alone left behind would have reached trunk: a Java cut of the handed population (root insert, update, delete and routine only) narrower than the stored lift rule, which has no kind filter and no root filter; a third `RESULT_SHAPES_CONFLICT` disjunct refusing a tableless type a root write or routine and another producer both return, which exists only because the other producer's occurrence has no arm; and a drift guard between `HandedChildQuery` and `LiftQuery.children` deciding the same lift predicate twice. So 3a waits on its branch, 3b is built on it, the population is read straight from the stored lift relations, the disjunct and its defect document go before they land, `SHARED_FIELD` goes for every type with no table, and the whole lands after one verification build. Service children move to the store in this step too (Alf: "Tjenestebarn burde være trivielt å flytte til store. Kan vi inkludere dette?"): the walk renderers the wider population takes over (service children, `BatchedTableField` among them) are surveyed first, and a fork that survey turns up comes back for a ruling. Ruled 2026-12-26 on the forks the survey of the wider population turned up (it stopped before any code): (F1) no subtype per rule: the handed, selected and service rules are arms of one owner, and a tag naming the rule would let the emitter tell handed from selected, which is ruled away; query against call is `producer.kind`, and where the query starts is stated positively by every arm, a start not found writing no row or a defect, so the NULL `start_position` that meant both "start at the key table" and "start hop not found" goes in this step ("Ja, vi løser R1301 som del av dette."; R1301 discarded into this node). (F2) a list a service fills keeps a miss, and a null element the service hands, null in its place; the payload-list carve-out in the service page and its pinning test change with it ("Enig. Vi skal ikke filtrere bort null. Dersom brukeren ønsker dette så bør hen skrive om servicen."). (F3) one load per lift occurrence: `LiftEmitter` folds into `ChildLoadEmitter`, order, page, condition and polymorphic participants and the per-record slot each an optional part of the occurrence, and admission is one judgement over the lift population once `SHARED_FIELD` goes ("Det å slå sammen disse to virker å være i tråd med ønsket mitt om å standardisere?"). (F4) COLUMNS or ACCESSOR is only how the key's values are read, all else alike ("Column eller accessor handler vel bare om hvordan man får tak i verdiene som inngår i nøkkelen? Alt annet blir dermed likt?"): the bound columns are stated for every lift and the accessor subtype carries only the member, so class-backed payloads join the population and the shared-payload refusal goes. The lift population's grain is a child taking keys off its parent's value; a call and a query are two uses of the keys, told apart by `producer.kind`. Order of work inside the step: the positive start and the columns for every lift in the store first, then the merged emitter, service children, null in place, and the removal of `SHARED_FIELD`, `KINDS` and the refusal; all of it lands with 3a after one verification build. Landed on the branch the same day: every lift states its start (`KEY_TABLE` or `FIRST_HOP`) and its key columns, accessor lifts included; one dispatch by path (`OccurrenceDispatch`) serves child loads, child services and handed children; `SHARED_FIELD` and `SERVICE_SEVERAL_OCCURRENCES_UNSUPPORTED` are gone. Stopped before handed children under a root service (36 occurrences in sakila, 13 accessor), because 3a takes over a handed type's whole fetchers class. Ruled 2026-12-26 on what that turned up ("Ja, dette blir en ny defekt."): a child read the store loads at some occurrences of a field and excludes at others is the new defect `CHILD_READ_PARTLY_LOADED`, since one fetcher per field cannot be the store's and the walk's at once, replacing the walk's deferred refusal; handed children are generated per field as child loads are, not by taking over the type; participants each on a table of their own stay excluded alike for every child position, R1274's landing 7k. Landed 2026-12-27, the merged step 3: every data field of an object handed records, by a root write, routine or service or a child producer, read off its columns or through a member, is a child load through `ChildLoadQuery` and `ChildLoadEmitter`, one keyed load per lift occurrence; `HandedChildEmitter` renders only the id and errors fields; `HandedChildQuery.KINDS`, the root filter, its drift guard, `LiftQuery#children`, `generateHandedType` and the third `RESULT_SHAPES_CONFLICT` disjunct are gone; admission is one judgement over the lift population (a child lookup with a lift is decided, `SINGLE_RECORD` only off a selected row, `KEY` any lift column, `ROUTINE_STEP` only a routine's rows read as a type bound to no table, `MANY_KEYS_CONNECTION` retired). A connection along a path off several records handed to one parent, which generated no fetcher and no defect, is refused as `CONNECTION_UNDER_HANDED_RESULT`; ruled 2026-12-27 (Alf: "Vi støtter ikke syntetiske connections fra et mutation-resultat. Det er selvsagt mulig å lage men jeg ser ikke verdien."), so the refusal is the shape, not a gap. Next, in this node, from principles-architect's pre-handover read: the second `RESULT_SHAPES_CONFLICT` disjunct, a write's payload a @service also returns, goes (F4); an id field's node is read from the id occurrence's own `graphitron_occurrence_node_id_type` rows rather than through the records' table, whose `NOT EXISTS` drops a field over a table two nodes share with neither a fetcher nor a defect; whether a lift answers one row per key is stored on the lift rather than derived in `ChildLoadQuery` and `LiftQuery`; root lifts become `graphitron_occurrence_producer_lift` rows and `graphitron_occurrence_lift`, `LiftQuery` and `LiftEmitter` fold into `ChildLoadEmitter` (F3, unfinished, not deferred); `KEY` becomes a defect or goes, and `ChildLoadQuery`'s Java re-check of the connection refusal goes. Lookup-keyed handed children and the walk's `BatchedTableField` Record arm are L9's. Landed 2026-12-27, the follow-up: the second `RESULT_SHAPES_CONFLICT` disjunct is gone, a write's payload a @service also returns loading at each occurrence; a handed id's node is read from the id occurrence's own `graphitron_occurrence_node_id_type_over_table` rows, the discriminated container id already refused as `NODE_ID_CONTAINER_NOT_AT_A_SLOT` (pinned by `defects/handed-id-node.graphqls`); `ChildLoadQuery`'s re-check of the connection refusal is gone; the per-key slot is stored as `graphitron_occurrence_producer_lift_slot`, `LiftQuery.Row.slotted()` going with root lifts. `KEY` stays: `Stint.crew.members` in `defects/child-read-partly-loaded.graphqls`, a `@splitQuery` under a table with no primary key joined by a condition alone, states no lift; recommended a defect once it is checked whether the walk generates it today. The root-lift fold stopped at a fork, brought to Alf with principles-architect's read: (A) a lift names the producer whose records it reads its keys off (`handed_by`), since a child @service has both its call's keys off the parent and a re-read of what its call returns; (B) a root lift is `ChildLoadEmitter`'s batch over a parent set of one under the `arity` children already owe, no synchronous root mode; (C) a routine write's result columns are `sql_column` rows of a function table, so its lift fits `_lift_column` from step 0's pairs, no subtype; (D) open: a root polymorphic lift over participants on tables of their own, a participant in the lift's key or excluded at the root as `TABLE_PARTICIPANTS` excludes it for children. Ruled 2026-12-27. What a child call takes off its parent is no lift (Alf: "Dette er ikke en lift. Dette er en slags projeksjon. Navnevalget er historisk og viser seg å ha vært problematisk." and "Lift innebærer at vi starter en ny spørring ved hjelp av en source eller target derived table (values)."): the keys a producer takes off its source's value are the source key, `graphitron_occurrence_source_key` (Alf: "Ærlig talt tror jeg source key er ganske riktig. Walken er på vei bort så da forsvinner den kollisjonen. Liftens source er akkurat det samme konseptet, så dette er ikke en kollisjon."), which a call hands its `Sources` parameter and a lift of origin SOURCE starts its VALUES table from; a lift is a new query started from a source or target derived table, and the re-read of what a call or a write returns is the lift of that occurrence, so a child @service has a source key and a lift on one coordinate and `handed_by` (A) is withdrawn. (B) and (C) stand. (D): a @service never returns a union (Alf: "En service kan ikke returnere en union. Det er ikke støttet og vil ikke bli støttet."); one returning an interface over several tables follows the interface's contract as a generated field with @splitQuery does (Alf: "for multi table subtyping så er det i utgangspunktet tabellen som identifiserer subtypen. For single table subtyping så er det en kolonne i supertype-tabellen."), so a root lift over participants on tables of their own is one lift per participant table, the participant in the lift's key, the fact R1274's landing 7k needs for children; a discriminated one is one lift told apart by the supertype table's column. Step 4, deleting the walk's DML path (`TypeFetcherGenerator`'s INSERT, UPDATE and DELETE arms, `UpdateRowsWalker`, `ReentryRowsFragments`, `ColumnOverlap`, `KeyMembership`, `UpdateMatching`, `DeleteMatching` and their tests, every root DML field already classifying as `StoreOwnedField`) with the retirement sweep, goes to R876's session C, which first checks that every rule those walk classes enforced is a stored defect and starts deleting once the root-lift fold is on trunk, the two touching `TypeFetcherGenerator`, `InsertEmitter` and `UpdateEmitter` (ruled 2026-12-27, Alf: "Ja til C. Jeg og R1232 er enig om at vi sikter på å reduserere tiden vi lever med walken og dermed legger så lite energi som mulig inn i å kunne leve med en delvis flip."). The fold's first two steps landed 2026-12-27: what a child takes off its parent is `graphitron_occurrence_source_key` (with `_column`, `_accessor`, `_candidate`), every key it takes, `key_of` saying whose key it is, so a foreign key the parent holds to the target is a source key too; the query started from a derived table is `graphitron_occurrence_lift` (with `_column`, `_slot`), its origin saying only where the derived table's values come from; and the re-read of what a call or write returns is that occurrence's lift of origin TARGET, a service's and a write's starting at the key table, a root routine write's at the first hop. `graphitron_occurrence_producer_lift` and the root re-read relation are gone; `LiftQuery` and `LiftEmitter` still render the root lifts, reading the new rows. Next in the fold: the participant in the lift's key, the lift keyed (graph, coordinate, landing type), never NULL, a plain lift's landing type its field's type and a discriminated one's the interface, `lift_column` and `lift_slot` keyed alike, so one row is always one query from one derived table (ruled 2026-12-27, Alf: "Ja, alternativ 1.", against a participant subtype under a lift keyed (graph, coordinate)); a key wider than jOOQ's typed rows works rather than being refused, R876's session C making `KeyedValues` and the readers that outlive the fold build and read `RowN`, the fold adding the execution test of a wide write; landed 2026-12-27: the lift and its column and slot are keyed by landing type, a root @service over an interface whose participants have tables of their own lifting once per participant table; an occurrence with several needs keeps its source key and starts no lift, so a lift walks a path exactly when `walks_path` says so and `path_target_type` is derived from it; and every lift column states its read column for both origins, a SOURCE one held to the source key's column by a foreign key, so `ChildLoadQuery` no longer branches on origin. Open from that step: a root @service over a `@table` interface with no `@discriminate` whose participants are on tables of their own (`interface Searchable @table(name: "film")`, `Actor` on `actor`) is accepted by the store, which states a re-read landing as the interface and one per participant, and the generator then fails in `CallEmitter` as a generator bug; witnessed by a fact document held back until the ruling, whether the shape is a defect or one lift waiting on Alf; ruled 2026-12-28 (Alf: "Ja, vi legger inn unsupported enn så lenge"): a payload id reaching its node over a foreign key, by an inferred or a written path, is an `UNSUPPORTED` deferral in the store for writes and `@service` payloads alike, in place of `WRITE_ID_OF_ANOTHER_TABLE` refusing it under writes and a `@service` answering null without a word; the payload's fields carry no fetcher for it today (`HandedChildQuery.fields` takes a node over the handed rows' own table only), and delivering it is a node of its own; the member rule's several-needs guard is gone (2026-12-28). Landed 2026-12-28: an insert's, an update's, a @service's (at a root and under an object) and a root routine write's re-read are rendered by `ChildLoadEmitter` as a batch over the keys off the records, answered in input order with null in place; a load answering one row per key refuses a key reaching several with jOOQ's `TooManyRowsException` rather than answering one of them, for child loads as for root ones (ruled 2026-12-28, Alf: "Ja, dette er en forbedring."); whether a single field over a path that can reach several rows, with no condition narrowing it, should also be refused at generation is open, a condition being able to narrow it legitimately. The fold landed 2026-12-28: the discriminated re-reads go through `ChildLoadEmitter`'s participants, the polymorphic one through the selection variant `PageValues.Typed` carrying each participant's constant `__typename`, read off the per-participant lifts (ruled 2026-12-28, Alf: "Ja, utvalgsvarianten", against a thin adapter), and an insert into `nodeidfixture.too_wide` is re-read by its 23-column key in input order (`WideKeyExecutionTest`); `LiftQuery`, `LiftEmitter` and `PolymorphicLiftQuery` are deleted, their survivors in `KeyedTables`, `ParticipantLookupEmitter` and the test helper `EmissionStubs`. Every root re-read is a child load. Open from the fold: no pipeline-tier test compiles a re-read, the execution tier covering it. Landed 2026-12-28: told-apart re-reads follow their selection, `PageValues.Participants`, and `DiscriminatedQuery` is deleted; `projectsWithSession` is gone from the insert and update runtimes, `RoutineWriteQuery.Rows` still carrying a dead one. Step 4, R876 C's deletion of the walk's DML path, is unblocked. Ruled 2026-12-28 (Alf: "Ja"): a child read over participants on tables of their own is R1274's landing 7k, one narrow `UNION ALL` page per parent with a branch per participant table and the participants looked up after, for lists as for connections and single children, so R1306, filed for the same work, is discarded; this node gives 7k its store side, one lift of origin SOURCE per need, landing as the need's type, in place of the rule that an occurrence with several needs starts no lift, which goes. A lift row is still one branch from one derived table; the lifts of one coordinate over several tables are one page, and a reader renders them as one statement. Until 7k lifts `TABLE_PARTICIPANTS`, no reader renders those lifts. Landed 2026-12-28: the source key is stated per coordinate and its lifts per need, in two statements, the per-need lifts written by `graphitron_occurrence_lift_source_rule` from the stored source key, `graphitron_path_need` and `graphitron_occurrence_first_hop`, now one row per need; a producer with several needs keys on its source's primary key, the one key every need's path leaves from, so each of its lifts starts at the hop only where that hop departs on that key (`FilmActor.credits` starts both at `film_actor`), and under a source with no primary key it states no key and is refused as `KEY_TABLE_WITHOUT_PRIMARY_KEY`. The principles review found the first cut staging (source key × lift) rows and de-duplicating them in Java, a complex rule standing for a fact at its own grain (Alf: "Ja, dette er en forbedring"), so the two statements replace it and a source key stated by two rules collides again. Start is one decision, the need's first hop on the source key's side matching the stored key, with the standing rule that a key read off records handed over starts at its own table. `ChildLoadQuery` refuses a second source lift at an admitted coordinate; it goes when 7k lifts the exclusion rather than widening. For 7k, not stored: the order across participants, a tie-break on `__typename` living only in `MultiTablePolymorphicEmitter`, which each lift's `landing_type` already carries and a stated rule would let both readers share; and `PARTICIPANT_KEYS_DIFFER_IN_ARITY` does not reach `@service`, `Node` lookups or a field with a `DISCRIMINATOR` participant, though every branch binds the one source key, so whether the page dissolves that refusal is 7k's to settle. Open, from the first step: a payload id field under a write draws both `COLUMN_UNRESOLVED` and `NODE_ID_TARGET_UNRESOLVED` where its table has no node, and `NODE_ID_LANDS_ON_TABLE` beside `WRITE_ID_OF_ANOTHER_TABLE`, the written-table node-id rule able to read the payload child's source instead; a mutation `addFilm` whose payload has an `id` field gets a helper `addFilmId` colliding with a mutation of that name, which payload methods on the payload's own class remove. Step 4 landed (R876 C, 2026-12-28, "the walk's DML path is gone"): the walk's DML path is deleted, every mutation root INSERT, UPDATE and DELETE answered by the store alone.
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
  * **A pivot's fetcher is emitted from the store** `open`. No store piece exists under `emit` yet;
    the pivot is a SelectField, inline in its parent's query, or behind an L3 load under `@splitQuery`.
    A slot over a database enum column read as `String` or `ID` answers the value the database stores;
    the emitted fetcher takes `ColumnValues.literal` by the slot's value column class, as P2 notes.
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
* **A multi-row write returning a list emits a list** `blocked`, on "A DML write's fetcher is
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
* **A write payload's union carrier generates, and its document is a scenario again** `blocked`, on
  "`TypeFetcherGenerator` reads the store, one family of field at a time", its DML write family.
  `undecided/write-payload-member.graphqls` states the sources the store gives a field of a root
  write's payload typed as a union of tables, each member reached from the written rows; the
  generator refuses that carrier today ("not a recognized DML payload data-field shape"), so the
  document went to `undecided` by ruling (Alf, 2026-11-13), the folder's ceiling raised once for
  it. When the DML write family of `TypeFetcherGenerator` reads the store, the carrier generates
  from those sources, the document moves back to `scenarios` and the ceiling comes down.
* **The entity dispatch's tenant routing is read from the store** `blocked`, on R876's "The tenant column and the session hook signature are captured".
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
* **A node id's key columns are read from the store alone** `open`. Two routes state which key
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
* R876: the deletion of the walk's DML path, listed under "Where to pick up the UPDATE slice".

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

### Where to pick up the UPDATE slice (2026-12-18)

Handed over by the session that drove slices 2 and 3 to a fresh session. The node "An UPDATE's
fetcher is emitted from the store" holds every ruling in the order given; read it whole before
changing anything, the later rulings replacing earlier ones where they say so.

**State.** UPDATE is flipped: every UPDATE is a store-owned field rendered by
`graphitron/src/main/java/no/sikt/graphitron/emit/UpdateQuery.java` and `UpdateEmitter.java`
(`9f16248b6`), proved by `UpdateEmitterExecutionTest` and the sakila execution tests. The store
facts it reads are the occurrence-lookup-keys family: `graphitron_occurrence_identifying_write_column`
(roles `KEY`, `FILTER`, `SET`; `DROPPED` is gone), `_key`, `_clause` (`WHERE` or `SET` per column,
`may_be_absent`), `_overlap` (`AGREE` for every verb), `_null_clear`, `_match`, the on_miss on
`graphitron_occurrence_identifying_write`, and `graphitron_occurrence_producer_write_returning`, now
owned by occurrence-lookup-keys (`659dfcaba`). A node id of the written row's own node is matched on
every column it encodes, and dropping a component is `legacyKeyColumns`' job (`00cf55b6f`, breaking).
`WRITE_SETS_NO_COLUMN` reads the SET clause and a DELETE's own-id filter answers a miss
(`ccc76bbeb`). The walk's DML path, the UPDATE classes with it, is deleted ("the walk's DML path is gone", R876 C).

**Order of work.** Each closes with a full verification build and a publish.

1. The principles architect's four findings on step 3b, so step 4 deletes the walk against an
   emitter that reads only the store:
   * `may_be_absent` is stated, yet `UpdateEmitter.render` always renders the run-time shape check;
     render the one-statement path alone where no SET column may be absent, or drop the column.
   * `UpdateEmitter` de-duplicates RETURNING and checks the key is in it; key
     `graphitron_occurrence_producer_write_returning` by (write, column) and state key within
     RETURNING in the store (a foreign key or the rule), the emitter adding and checking nothing.
     `DeleteEmitter` carries the same check.
   * `UpdateQuery.pathOf` parses the input path out of a coordinate string for the null clear; read
     it from the store (`_null_clear` or `graphitron_occurrence`'s parent chain).
   * Which emitter renders a payload an INSERT and an UPDATE share is first-row-wins in
     `UpdateQuery.Rows.payloadFields` / `payloadRenderedBy`; it wants a stored fact naming the
     rendering occurrence. No page states this yet: take it to Alf as a fork before building it.
2. The payload cardinality rulings recorded on the node (Alf, 2026-12-17 and 2026-12-18): a
   write answers several rows where its argument is a list or it carries `multiRow`, one payload
   wraps them, and each payload field is single-valued or a list to match, for every verb, widening
   `LIST_OVER_ONE_VALUE` and `MANY_KEYS_INTO_ONE` with no new code and deleting both `hands`
   columns. Taken by this session on 2026-12-18. Refusing `createFilmListPayload` is breaking (`feat!` with a `BREAKING-CHANGE:`
   footer). Routine writes stay out until R1278 states a routine's row count. Not started.
3. Step 4, the deletion: `UpdateRowsWalker`, `KeyMembership`, `CarrierRole`, `UpdateRows`,
   `UpdateRowsError`, `CarrierNullRule`, `AgreementObligation`, `SetColumn`, the walk's `KeyColumn`
   and `ColumnOverlap`, `OperationMember.Write.Update`, the FieldBuilder UPDATE fork, the
   `TypeFetcherGenerator` UPDATE arms, with `ChannelCatchArmEmitter` and
   `ErrorDispatchFragments.outcomeArm`, which nothing else calls (of `ChannelCatchArmEmitterTest` only
   the `emit_mappedChannel` case goes, the other pins `ChannelEarlyReturnEmitter`), `TenantBindingIndex`'s `Write.Update` arm, `MatchedKey`,
   `BuildContext`'s DML id-element arm, `Exemption.Retired` and the exemptions it holds, and the
   tests that pin them. `MatchedKeys` stays (`OrderByResolver.fansOut`). Check that no leaf
   `Exemption.Retired` holds is still minted for INSERT or DELETE. Move
   `graphitron-model/src/test/resources/facts/undecided/update-write-hands.graphqls` to `scenarios/`
   once the walk's refusals are gone, run the retirement sweep over the Retired vocabulary below, and
   mark the node `done`. Done ("the walk's DML path is gone", R876 C): everything listed went, with the walk's DML reentry
   launch and what only the walk's writes read; no `Exemption.Retired` leaf was minted for any verb,
   the arm going with them; `update-write-hands` had already gone with `1bde037c29`, both its shapes
   refused among the defects. The node stays `open` for the follow-ups it records.

**Open, not scheduled.** A tenant agreement refusal opens the routed tenant's connection before it
fails (nothing is written; refusing earlier means checking agreement ahead of routing in the
frame). `legacyKeyColumns` can drop a component of an id but not replace it with another column;
if sis needs a swap, that is an item of its own. TenantFanOut and TenantDivinedRouting still create
databases of their own (see "Execution tests are consumers of the shared database").

**How this session worked, which held up.** Alf rules in Norwegian; surface every fork inline in
Norwegian prose with a concrete SDL example and the SQL it runs, give a recommendation, and never
use AskUserQuestion. A design the rulings do not settle goes to the principles architect first and
to Alf second; record every ruling on the node with its date and Alf's words. Delegate each step to
one background general-purpose subagent with a self-contained brief (rulings, store relations,
files, the "do not import from the walk" list, no commit, no roadmap edits), then verify yourself:
read the diff, grep the added lines for em dashes, `R<n>`, `roadmap/` and dates, rebase on trunk,
run the full `mvnd install -Plocal-db` with a session-local Maven repository, and publish only on
`BUILD SUCCESS`. Other sessions edit this item and the code around it all day (R876, R1274, R1273);
read every incoming `chore(R1228)` commit before acting, since rulings arrive relayed from them.

## Retired vocabulary

Recorded as each node lands.

* With the walk's joined-table route, absorbed from R1274: `JoinedTableReprojection`,
  `GraphitronSchemaValidator.validateJoinedTableReprojection`,
  `GraphitronSchema.joinedTableReprojectionOf`, `ParticipantRef.JoinedTableBound`,
  `LaunchSource.DiscriminatedTable.Branch.JoinedDetail`, `BatchedRowsFragments.joinedDetailJoins`,
  `TypeBuilder.resolveJoinedTableParticipant` and its diagnostic wording "has no base-resident field
  carrying @reference to name the base->detail join", `DiscriminatedPageQuery.pageOnlyParticipants`,
  `DiscriminatedPageQuery.joinedRoutes` and the page-only filter in
  `GraphQLRewriteGenerator.capturedFrom`.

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
