---
id: R1274
title: "A joined-table discriminated interface is read from the store: correct, accepted as consumers declare it, and fast at a hundred and fifty participants"
status: In Progress
bucket: feature
priority: 1
theme: classification-model
depends-on: []
created: 2026-12-16
last-updated: 2026-12-16
---

# A joined-table discriminated interface is read from the store: correct, accepted as consumers declare it, and fast at a hundred and fifty participants

## Goal

A discriminated interface whose participants each live on a detail table of their own (joined-table inheritance) is read from the fact store, under a root field and under a child connection, and gives the right rows with every field a participant declares, at the size a real consumer has: FS hendelseslogg's `SakshendelseNy`, 153 participants on 26 detail tables, under `Sak.hendelser`. Today the walk generates it, builds green and answers wrong (filters dropped, references failing at runtime, ambiguous columns), refuses the consumer's real keys and paths, and plans slowly. When this lands the store owns the shape, every defect below is fixed or refused at build, and the read stays fast however many participants the interface declares, since it never joins a detail table: it reads a page from the base table and then, for each participant on the page whose selected fields live on its own table, one batched lookup on that table. Its cost follows the participants on the page, never the 153 the interface declares. It is wanted in RC67, together with `@construct` under such participants.

## Rulings

* 2026-12-16, Alf: solved in the store, as a step toward where the generator is going, coordinated with R1228 (emitters read the store); the walk is not patched beyond refusing a silent wrong answer.
* 2026-12-16, Alf: the subgraph's needs are met in RC67, and performance matters.
* 2026-12-16, Alf: worked by a new cloud session, for capacity.
* 2026-12-16, Alf (relayed by the hendelseslogg session): the design direction is a two-stage read, below.
* 2026-12-16, Alf: one strategy, no bound: "vi forenkler og sier at vi alltid skal kjøre en sidespørring mot base-tabellen og deretter batch-oppslag for ytterligere henting." The read is always a page query on the base table followed by batched lookups; there is no join strategy and no participant bound to switch on.
* 2026-12-16, Alf, answering Spec review round 1:
  * (A) "Both single table interface (interface with @table) and multi table interface (interface without @table) should do a page query then one or more follow up batch queries fetching the respective sub types." This replaces R1228's ruling of 2026-12-03 that a polymorphic child is one load with each participant's projection joined to its narrow `UNION ALL`: the narrow page stays, the joined projections become follow-up batch queries. R1228's L5 becomes the multi-table half of the same read; this item is the half with a table.
  * (B) This item ships the inferred base-to-detail join only. R393 is rewritten store-side later to add the declared source, `@discriminator(reference:)`. (Replaced by E.)
  * (C) This item delivers the slice of R1228's L3 and L4 it needs for `Sak.hendelser` (a base-table page under a parent, and the follow-up lookups), so RC67 does not wait on them. Alf tells the R1228 session.
  * (D) Until this lands, a `@condition` on a joined-table connection is refused as a store defect, lifted by deleting its rule.
* 2026-12-16, Alf, at take-up:
  * (E) This item absorbs R393: the declared base-to-detail join, `@discriminator(reference:)`, lands here store-side beside the inferred one. R393 is closed into this item; it was shaped by the walk's design.
  * (F) A single-table and a multi-table interface differ only in how the page rows are read. The detail-row handling, the follow-up lookups and a participant's fields resolving off its own row, is the same code for both. Several discriminator values sharing one detail table is a possible optimization (one lookup per table), not a necessary one now.
  * (G) This item deletes nothing from the walk. The store emits its paths additively and the fields it covers are wired to what it emits; a shape the walk still emits for keeps that, and the walk's joined-table route is retired later, by whichever item takes its last reader.
  * (H) The root case is in scope: a discriminated root over a joined-table interface reads page-then-lookups from the store.
* 2026-12-16, Alf, on the plan revised at `f31be5b`:
  * (I) Where the walk refuses a joined-table participant the store accepts, the walk's refusal stops being fatal and the store's verdict decides; the walk drops the participant as it does today, and the store refuses any walk-emitted shape that would reach a participant the walk dropped.
  * (J) Do not route around the walk: "if we're blocked by the walk emitting something then why don't we just emit it ourselves?" Test coverage is good and what must be emitted is known, so where a joined-table shape is held back because the walk emits it, the store emits it. This sharpens G: nothing is deleted from the walk to land a store path, but every shape reaching a joined-table interface is taken, and the walk's joined-table route goes once its last reader has.
  * (K) A participant's join is any foreign key from its table to the base that is provably unique on the participant's side: "As long as the FK is provably unique and points to the base PK then i don't see why we should refuse?" Its columns cover a `PRIMARY KEY` or `UNIQUE` constraint of the participant's table, not necessarily the primary key, and the participant lookups read by the key the foreign key covers.
  * (L) Facets on a joined-table root are refused in landing 6 and lifted soon after: "I don't think this is very expensive to build. We can refuse in landing 6 as long as we lift the refusal soon after." The refusal is a store defect at the faceted field, and landing 6b takes facets, counting base rows off the page's source.
  * (M) Ruling I's interim is conditional: a participant's walk error is silenced only where the participant has a stored join and every field returning a joined-table interface it belongs to is admitted by the store's page read, so no shape the walk still emits silently drops its rows. Where the error stands it keeps the walk's wording until the walk route goes. "We can do the interim solution."
  * (N) The page read takes every discriminated root, single-table ones too, closing R1228's "A discriminated root is rendered from its own query" node rather than a joined slice of it. Asked whether to take pure single-table discriminated roots as well: "Yes".

## What the consumer found

A spike on RC66 (fs-plattform branch `spike/jti-sakshendelse` at `84bb75c2ad`, worktree `/home/ai/temp/fs-wt-jti`, read-only; schema `hendelseslogg/hendelseslogg-app/src/main/resources/schema/features/experimental/sakshendelse-ny.graphqls`, defects pinned in `SakshendelseNyApiTest`). Not yet reproduced on trunk by graphitron; the spike reports `TypeBuilder` and `JoinedTableReprojection` unchanged since RC66.

Shape: `interface SakshendelseNy @table(name: "SAKSHENDELSE.SAKSHENDELSE") @discriminate(on: "HENDELSESTYPE")`; each participant `@table` on a detail table with primary key `sakshendelse_id` and a foreign key `(sakshendelse_id, hendelsestype, table_name)` to the base's `(id, hendelsestype, table_name)`; many participants per detail table (22 on `feilhendelse`, 15 on `soknadshendelse`); reached through `Sak.hendelser`, `Sak` `@table` on the view `hendelseslogg.sakslogg` under `@accept`/`@requiresVoucher`, with `@defaultOrder(COMMIT_SEKVENS, LSN, HENDELSESTYPE)` and `@condition` filters.

Correctness (build green, wrong at runtime):

1. `@condition` on a joined-table connection is dropped silently, as an argument and as an input-type field: a filter answered 5 rows where 3 match.
2. A participant's `@reference` field (one key step plus a condition, or a condition straight off the detail table) fails every query selecting it: `Field "__rk_hendelsestype" is not contained in row type`; the interface query never selects the subquery. Most of the API is such fields.
3. Two participants on one detail table selecting the same column: `column reference "konklusjon_foer" is ambiguous`. Each type gets its own aliased join; the detail columns are selected without the type's alias. The walk's sibling is R752.

Refusals that force synthetic keys:

4. The real detail-to-base foreign key is refused because its columns are not exactly the detail table's primary key. A foreign key whose columns contain the detail primary key is single-valued too. R393 is the item that declares this join instead of inferring it.
5. A child field's written path that ends on the interface's base table (`Sak.hendelserNy @reference(path: [{key: "sakshendelse_ny_sakslogg_fk"}])`) is refused `NO_ROUTE_TO_TARGET`, because the route is checked per participant and expected to land on each detail table.

Performance:

6. One `LEFT JOIN` per participant type, inside the ranking subquery before the page limit. All 153 types selected: planning 315 to 500 ms (PG18, about 24 rows); one join per detail table: 18 to 60 ms.

Also wanted: `@construct` reading the participant's detail row (`foer: SaksbehandlingsstatusVerdier @construct(argMapping: "status: status_foer, ...")` on the participant), `@externalField` and `@nodeId` on participants, all under the child connection too.

## Plan

### Direction: read in two stages

Alf's diagnosis: the defects share one root, a single greedy statement that joins every selected participant's detail table whether or not that participant is on the page. Which participants are relevant is only known once the page is read, so a one-stage query can only be greedy. The direction:

1. **Stage 1, the page, from the base table only.** The single-table interface query on the interface's `@table`: discriminator, `@condition`, `@defaultOrder`/`@orderBy`, cursor, `totalCount`, the path from the parent (`Sak.hendelser`), all against the base table, no detail joins. A selection of base fields only is the whole job.
2. **Stage 2, details for the participants on the page.** The page's rows are grouped by participant; one batched key lookup per participant present whose selected fields are not all on the page row (`SELECT ... FROM saksbehandlingshendelse WHERE sakshendelse_id = ANY(?)`), selecting what that participant's selected fields read. Batched per participant and across the whole request (several `Sak` parents share a lookup). Grouping the participants that share a detail table into one lookup is left for later (ruling F); since every participant on a table reads by that table's primary key, it is a collapse in the reader, not a change to what is stored. Per ruling A, multi-table interfaces read the same way, a narrow page then follow-up batches; that half is R1228's L5.
3. **A participant is an ordinary `@table` type on its detail row.** `@reference`, `@construct`, `@externalField` and `@nodeId` resolve as on any `@table` type with the detail row as parent; fields inherited from the base read the stage-1 row.

What it removes by construction: the ambiguous shared columns (each detail table read once per row); the failing participant references (ordinary resolution off the detail row); the dropped `@condition` and the refused child path (the connection is a base-table query); the detail-key-equals-foreign-key refusal (stage 2 needs only the detail key from the base row, so a foreign key containing it suffices); `@construct` on a participant (its parent is the detail row); and the planning cost (no statement joins a detail table that is not on the page). What it retires, the store's one-stage joined read and the walk's joined-table route, is listed below.

Cost: 1 + k round trips, k the distinct participants on the page with a selected field off the page row; so k is at most the page size and at most the participants declared, and independent of the latter. For FS's page of about 24 rows, at most 24, typically the handful of event types a case has; grouping by table would bound it by 26. This is the only strategy: no join strategy, no bound on participants. Merging stage 2 into one statement is outside this item.

### The participant's join to the base

Which foreign key makes a participant's rows specialisations of base rows is a fact about the participant, declared once or inferred once, never a side effect of one of its fields (R393's finding, absorbed per ruling E).

**The surface.** `@discriminator` gains `reference: [ReferenceElement!]`, the shared path grammar unchanged, written from the detail table to the base:

```graphql
type MaskinportenApplikasjon implements Applikasjon
        @table(name: "maskinporten_applikasjon")
        @discriminator(value: "MASKINPORTEN", reference: [{key: "fk_maskinporten_applikasjon_subjekt"}]) {
```

It sits on `@discriminator`, not on the field returning the interface (`@referenceFor`) or on `@table`, because the join is the same for every field that returns the interface and exists only for a discriminated participant (R393's grain argument). It takes exactly one element naming a foreign key; a chain or a `{condition:}` element has no meaning as an identity join. The application decodes into the existing path family (`graphitron_ast_reference_entry` and its elements, whose parent is any application), so no grammar is added.

**The relation.** `graphitron_participant_detail_join`, one row per joined-table participant and base table it specialises, keyed on both (a type may implement two discriminated interfaces over different bases): "the participant type `T` on detail table `D` joins the base table `B` by the foreign key `K`". A supertype with a subtype per source, each written by its owner (`modeling-discipline.adoc`): the declared join, from `@discriminator(reference:)`, and the inferred join, a foreign key from `D` to `B` whose columns cover a primary or unique key of `D`, written only where none is declared. Covering a key of `D`, not equalling its primary key, is the single-valued test either way: it proves each base row has at most one detail row, so FS's `(sakshendelse_id, hendelsestype, table_name)` against primary key `sakshendelse_id` is accepted, and so is a detail table with a surrogate primary key and a `UNIQUE` foreign-key column (ruling K). Its column pairs are the foreign key's own, read off `sql_referential_constraint_column` by whoever needs them rather than restated per participant, since which detail column meets which base column is a fact about the key. It is at type grain, derived from `graphitron_type_member`, `graphitron_tabletype` and the `@discriminate`/`@discriminator` entries, not by collapsing occurrence rows, and written by `path-elements`, which resolves a written `{key:}` to a catalog key at element grain (`graphitron_path_element_written_key`), so the declared source reads that resolution rather than matching names again; it is ahead of `occurrence-depths` and `occurrence-bindings`, which read it. Both sources are written there: the inferred one could be written as early as `table-types`, but no reader sits before `path-elements`, and one stage keeps one owner. Neither source has a subtype yet: a `source` column says which wrote the row, and the declared source gets a subtype holding the written element in the landing that brings its first reader (`modeling-discipline.adoc`, a subtype is added on the day a reader needs what only its source states). Who is a participant of which base, and whether a participant's written reference reaches a base, are each stored once and read by the join and its defects alike, and the identity test (a foreign key whose columns cover a primary or unique key of the declaring table) is the catalog's own `sql_referential_constraint_reach.to_one` ridden backward, not spelled out in every rule. Marked and swept with the type facts it reads.

Defects, at the participant's `@discriminator` (or `@table` where none is written):

* `PARTICIPANT_JOIN_UNRESOLVED`: nothing declared and no foreign key from `D` to `B` covers a primary or unique key of `D`. The detail names the candidate foreign keys and `@discriminator(reference:)` as the remedy. Replaces `PARTICIPANT_DETAIL_UNJOINED`, whose test was the field-order guess.
* `PARTICIPANT_JOIN_AMBIGUOUS`: nothing declared and two or more such foreign keys, the audit-column case R393 was filed for. The detail names them and the argument.
* `PARTICIPANT_REFERENCE_NOT_AN_IDENTITY_JOIN`: the declared `reference:` is not one foreign-key element from `D` to `B` whose columns cover a primary or unique key of `D`. The detail says which of the three it fails.
* `PARTICIPANT_REFERENCE_ON_SHARED_TABLE`: `reference:` written on a participant whose table is the base. A single-table participant has no identity join.

Ruling F makes the planned `PARTICIPANT_DETAIL_JOINS_DIFFER` unnecessary: a lookup is per participant, so two participants on one detail table with different joins are two lookups, not a conflict.

The surface and the containment rule go on the `@discriminator` reference page, with a joined-table example beside the single-table one, and correct its stale "the implementer's `@table` must match the interface's" constraint; `discriminate.adoc` gains the joined-table participants section; `how-to/polymorphic-types.adoc` says when to name the join (several foreign keys back to the base).

### The read: a page, then lookups

The read is the same at a root and under a parent (ruling A), and its two halves are separate per ruling F: the page is what differs between interface kinds, the participant lookups are one piece of code for all of them.

1. **The page** is the base table alone: discriminator, `@condition` (argument and input field), `@defaultOrder`/`@orderBy`, cursor, `totalCount` and the path from the parent. It answers, per row, its position, its discriminator value, the participant's key on its own table and the page-resident columns the selection reads. A multi-table interface's page is R1228's L5 (a narrow `UNION ALL`); it answers the same per-row shape, so the lookups below serve it unchanged.
2. **The participant lookups.** For each participant with rows on the page and a selected field that is not page-resident, one batched lookup on its own table by the key its join's foreign key covers (its primary key or a unique key, ruling K), read off the page row, through `KeyedValues` (`VALUES (__idx__, key...)`), selecting what the participant's selected fields read. No relation states the lookup at occurrence grain (Alf, 2026-12-17: the lift relation is dropped): whether a participant needs one is the same for every field returning the interface, so it is read from the join and residence. The join carries the key the lookup reads by, `graphitron_participant_detail_join.key_constraint`, the primary key its foreign key covers or else the covered unique key with the lowest name, its positions filled from the base through the foreign key's column pairs; a joined-table page fills them off the base row, L5's multi-table page from its `UNION ALL`'s key positions, so the lookup reads `(idx, key positions...)` off a page row whatever page produced it, which is ruling F's one code. It is a lift in the ruling's vocabulary (target origin, a key of the participant's table, rendered through `KeyedValues`), and its producer is the interface occurrence. `code-generation-triggers.adoc` § Producer states it, in wording Alf signed off on 2026-12-17. A same-table participant's row is a row of the base, so for a single-table interface its fields are all page-resident and it runs no lookup: the same code, an empty set of lookups. Several participants on one table (22 on FS's `feilhendelse`) each run their own lookup; grouping them into one per table and key is the optimization ruling F leaves for later, and the relation's grain does not stand in its way.
3. **A participant field reads one of two rows, and which is stored.** `graphitron_occurrence_column.table_name` is not enough: a base column reached from a detail participant is a path from `D` to `B`, and it reads the page row only when that path is one step over the participant's identity join with no condition; any other path is a real join off the participant's row. So residence is a stored fact per participant field occurrence and base table (a participant implementing two discriminated interfaces over different bases can be page-resident under one and not the other), stating only the page-resident case, derived from the join relation and the path steps; a field with no row is read off the participant's own row. The emitter reads it rather than deciding. A participant's `@reference`, `@construct`, `@externalField` and `@nodeId` resolve with its own row as parent, as on any `@table` type, through its `$project` restricted to its fields that are not page-resident (the `restrictTo` path `LiftEmitter.lift` uses).
4. **What graphql-java receives** for a participant is one record per page row: the page row's columns, and the participant row's under its alias, merged by `__idx__` in the fetcher before the type resolver sees it. Which participant a row is comes from the discriminator value on the page row, as the single-table read resolves it today.

### Needs land on the base table

Two need claims land a field returning an interface on each member's table: `fieldMember` (`graphitron_path_need_claim_field_member_rule.sql`), which carries the field's own path, and `argumentMember` (priority 70 in `graphitron_path_need_precedence`), which carries its arguments. For a joined-table interface each member's table is a detail table, so defect 5 (`NO_ROUTE_TO_TARGET` on `Sak.hendelserNy`, a written path ending on the base) comes from `fieldMember`, and defect 1 (the dropped `@condition`, whose filter terms have no landing on the detail tables) from `argumentMember`. For an interface with a table of its own and at least one participant on another table, both claims land once, on the interface's base table, with the interface as target: the page is a base-table query, so its path, arguments and filter terms end there, and one need about the base replaces 153 identical ones. The single-table and multi-table cases are unchanged (ruling G); a single-table interface's per-member needs already land on the base, and folding them into the one claim is left to a reader that wants it. Which interfaces are joined-table is stored once, `graphitron_joined_interface` at interface grain (an interface carrying `@discriminate`, bound to a table, with a member in `graphitron_joined_participant` over that table), written by `table-types` after `graphitron_joined_participant`; the need rules and the later admission predicate read it rather than each working it out. The one claim is not a new arm of the member rules: `fieldTableBound` and `argumentTableBound` already start where they should and land on the target's table, and stop excluding an interface that is joined-table, while `fieldMember` and `argumentMember` skip it, so the rule shapes stay disjoint. Under a parent field with needs of its own, arguments copy those needs (`argumentCopy`), so a child argument lands on the base through the field's own claim. Two consequences land with it: the interim refusal's arm for an argument compared to a column only a detail table has cannot fire once arguments land on the base (such a column is `COLUMN_UNRESOLVED` there), so it goes, its `@condition` arm staying until landing 9; and a `@referenceFor` on an argument or input field naming a participant would match no need and be silently ignored, so `REFERENCE_FOR_MISPLACED` widens to refuse it. Pinned by fact documents: a written path from a parent to a joined-table interface's base resolving, an argument at the root and under a parent and a `@condition` input field on a joined-table connection landing on the base, a `@nodeId` argument resolving against the base's node, the refused participant-naming `@referenceFor`, and the single-table case answering as before.

### Every shape reaching a joined-table interface is the store's

Per ruling J, the store emits every field whose target is an interface with a table of its own and a participant on another table, so FS's whole API, not only `Sak.hendelser`, is read one way. The walk's joined-table readers in `LauncherCommands` and `TypeFetcherGenerator` name the shapes:

1. **A root list or connection** (`rootCatalogRow`): "A discriminated root is rendered from its own query" in R1228, taken in its default order, as the root page was in `331f20ea6c`. Under `@orderBy` the root calls the walk's `@orderBy` helper (`OrderByHelperEmitter`) until R1228's "The root's @orderBy helper calls its choices' order methods" lands; that node carries `OrderKeys`' retirement and stays R1228's. Facets on a discriminated root are taken or refused as a stated deferral, never left silently on the walk. Landing this unblocks R1228's "A Query-root routine read reaching a discriminated table".
2. **A child connection, list or single child** (`batchedChildRow`, `batchedInterfaceChildRow`): the batched child load, below.
3. **An inline child** (`TableInterfaceField`, `buildTableInterfaceFieldFetcher`): the same load; page-then-lookups has no inline form.
4. **The re-read after a DML write** (`discriminatedReentrySource`): the lift after a write reads the page by the written keys through `KeyedValues`, then the participant lookups.

The service arm is already refused for joined participants (`SERVICE_DISCRIMINATED_OWN_TABLE_UNSUPPORTED`) and stays so.

**How a shape is admitted.** There is no per-field flag: a store emitter admits shapes through its own query and one predicate, and the walk consults it. The discriminated read's emitter has one admission predicate, read by all three sites that decide a root today (`LauncherCommands` skipping the launcher row, `TypeFetcherGenerator.emitRootRead`, and `ProjectionFlip.reachedByStore`, which decides whether a participant's `$project` flips), and by their child counterparts; none repeats the test. No new verdict input lives only in Java: R1228's "Which units the store emits is a stored verdict" is to derive it. `EmissionCensusTest` counts the shapes taken and the remainder by reason, one exclusion at a time.

### What it retires

The store's one-stage joined read: `RootQuery`'s `Joined`, `BaseTerm` (`Inherited`, `SharedKey`), `Reason.JOINED_DETAIL` and `RootQuery.joined`, with its field-order guess. In `graphitron_occurrence_participant_detail_entry_defect_rule.sql`, `PARTICIPANT_DETAIL_NODE_ID_UNSUPPORTED` and `DISCRIMINATED_OWN_TABLE_SHARED_ELSEWHERE_UNSUPPORTED` go by construction, and `PARTICIPANT_DETAIL_UNJOINED` becomes `PARTICIPANT_JOIN_UNRESOLVED`.

The walk's joined-table route goes in the last landing, once the four shapes above are the store's and nothing else reads it: `JoinedTableReprojection`, `GraphitronSchemaValidator.validateJoinedTableReprojection`, `GraphitronSchema.joinedTableReprojectionOf`, `ParticipantRef.JoinedTableBound`, `LaunchSource.DiscriminatedTable.Branch.JoinedDetail`, the joined branches of `DiscriminatedTableFragments` and `BatchedRowsFragments.joinedDetailJoins`, and `TypeBuilder.resolveJoinedTableParticipant` with the refusals ruling I made non-fatal. A participant on another table is then classified by the walk as an ordinary table type with a `$project`, which is what the store's lookups call. R752 (the reprojection's first-wins fold) is discarded with it; R1253 is unaffected. Until that landing, ruling I's interim holds.

### Scope against R1228 and RC67

From R1228's driver (2026-12-16): nobody has L3 or L4 in flight, so this item's load is what they become. It is built as the general batched child load, admitting only this item's shapes, not as a joined-table special case:

* **What it is built on.** `KeyedValues` for every batch (`__idx__`, the cells, the `ON`); `LiftEmitter`'s local keyed table, with `LiftQuery.Row.slotted` deciding between a `null` in an index's place and the rows found; the `<Table>Orders` methods of `OrderMethodEmitter` and `OrderedEmitter`'s `Ordered.Page`, which pages, seeks and writes typed cursors; `OrderMethodQuery` over the occurrence ordering relations, never the deleted `graphitron_occurrence_order`.
* **L4's rulings, kept.** A per-parent page is cut by `LATERAL`, ordered outside by a `row_number()` ordinal the order method's own sort fields compute inside; `totalCount` is its own query; a loader is named by the response path, and the tenant where routed, its arguments held by the loader; the per-parent order is asserted on its own. `Sak.hendelser` sits under `@accept`/`@requiresVoucher`, so the load reads the connection the store states for a routed producer.
* **Prerequisites taken.** L19 (a path's reach stored once), "ahead of L3", since `Sak` to the base is a source lift. L2c is not a prerequisite: it moves the walk's split query onto `KeyedValues`, and a new store emitter needs none of that.
* **Not stepped on.** L2c's files (`BatchedRowsFragments`' parent input, `SplitRowsMethodEmitter`, `ValuesJoinRowBuilder`); R1232's column-by-slot work and `ProjectionFlip.of`'s `@construct` guard; the `@orderBy` helper node and `OrderKeys`; `PolymorphicLiftQuery`, which L5 deletes.
* **L5** keeps the multi-table page. It reuses this item's participant lookups unchanged (ruling F), since the lookup reads the participant's key positions off a page row, whatever kind of page produced it.
* `Sak` reads the view `hendelseslogg.sakslogg`. The selected-lift rule writes no lift where the source has neither a first-hop key nor a primary key, so the view needs a key the catalog states before the child page has a lift to read; checked against FS's catalog at the child landing.

### Order of landings

Each lands green on its own; the architect is consulted at each.

1. `JOINED_TABLE_CONDITION_UNSUPPORTED`, the interim refusal, with near misses for the shapes that work today. Landed: no condition on such a field works today (a root's condition is looked up bound to the base and stated bound to the detail tables; a child's pins nothing), so it is refused on the field, an argument and an input field, and an argument compared to a column a detail table has, which binds there and is compared nowhere. An argument compared to a column only the base has is `COLUMN_UNRESOLVED` already. Pinned by `facts/defects/joined-table-condition-unsupported.graphqls`, whose near miss is a single-table interface.
2. `@discriminator(reference:)` decoded, `graphitron_participant_detail_join` with the participant and identity-key facts it reads, its four defects, and the manual pages. `PARTICIPANT_DETAIL_UNJOINED` stays until landing 6, narrowed to where the join is known but no field names it (the present root read's need), so a participant with no join draws `PARTICIPANT_JOIN_UNRESOLVED` alone. Ruling I lands with 6, the first read of the stored join: until then nothing reads it, so making the walk's refusals non-fatal would only let a schema through to a read that cannot serve it.
3. Needs land on the base (`fieldMember` and `argumentMember`), a `fix`: `NO_ROUTE_TO_TARGET` on a valid schema.
4. Residence stored per participant field occurrence and base, the lookup key stored on the join (`key_constraint`), and the § Producer wording (signed off by Alf, 2026-12-17). The occurrence-grain lift relation the plan first named is dropped.
5. The participant lookup emitter, with its compile-and-call test.
6. The root list and connection through page-then-lookups, for every discriminated root (ruling N), taking over from `RootQuery.Joined` and from `discriminatedSourceOf` with the discriminated arm of `storeRootRow`; `RootQuery.Joined` goes with its three defects. The page is a store emitter beside `RootReadEmitter` (its source, condition, order and connection page, with a discriminated selection: `__discriminator__`, each same-table participant's projection gated by its value, each joined participant's key positions and page-resident base columns, each base column selected once under its own name and mapped to fields in the fetcher, never aliased by field name). Its query answers admission, read by `LauncherCommands`, `TypeFetcherGenerator.emitRootRead` and `ProjectionFlip.reachedByStore`; a root lookup or single record over a discriminated interface is taken or refused with a stated deferral, never left on the walk. `@orderBy` calls the store-side `OrderByHelperEmitter`. Faceted roots are refused by a store defect (ruling L). Ruling I's interim lands here, conditional per ruling M.
6b. Facets on a discriminated root, lifting landing 6's refusal (ruling L).
7. L19, then the batched child load: connection, list, single and inline, each its own landing behind the one admission predicate. It does not wait on R1228's "The root query fetchers are emitted from the store": the loader reads its parent's key off whatever row the parent was fetched by, as `FrameEmitter` already does off a walk-produced row (`into(<key>)`), and L3's blocker is re-pointed in R1228 when the load lands. The inline child's landing is a `feat`, not a `refactor`: it turns one statement into a load a consumer sees.
8. The re-read after a DML write.
9. The walk's joined-table route deleted; ruling I's interim goes with it, as does `JOINED_TABLE_CONDITION_UNSUPPORTED`.

FS's `Sak.hendelser` needs 1 to 7; RC67 is judged at 7.

### Until it lands

`JOINED_TABLE_CONDITION_UNSUPPORTED`, a store defect at a `@condition` on a field returning a joined-table interface (on the field, an argument or an input field) and at an argument compared to a column on a detail table, so the walk's silent drop becomes a build error now. Its guidance is the defects reference's fragment for the code (a store defect's documentation lives there, not in `diagnostics-glossary.adoc`, which covers the walk's rejections), and this item deletes its rule.

### Tests

* Fact documents, in `graphitron-model/src/test/resources/facts/scenarios/` and `facts/defects/`: the participant join, inferred with a key equal to the detail primary key and one extending it, declared over an ambiguous pair (the audit-column shape), and each defect (none, several candidates, a declared reference that is a chain, a condition, to a third table or not containing the key, and one on a same-table participant); residence of a participant field, page-resident over the identity join, participant-resident over another path or a condition; the participant lift per occurrence and participant; needs landing on the base; the interim refusal and its near miss on a single-table interface.
* Compile-and-call tests at unit tier for the emitted page method and the emitted participant lift, calling the generated methods with keyed values (`testing.adoc` § "Unit tier").
* A sakila fixture shaped like FS's: several participants per detail table sharing column names, a composite detail-to-base key containing the detail key, a second foreign key from a detail table back to the base (so only a declared `reference:` resolves it), a child connection with `@defaultOrder` and `@condition`, participants with `@reference`, `@construct`, `@externalField` and `@nodeId`. Execution tests for each of the consumer's defects, at the root and under the child connection; a joined-table child list, single child, inline child and DML re-read answering as the walk did before the route is deleted; a page spanning several participants and one on a single participant, counting the lookups: the fixture has two participants on one detail table and one on another, so a page holding all three with a detail field of each selected runs exactly 1 + 3 statements, and one holding only the first runs 1 + 1; a selection of page-resident fields only, running none. The existing `Party` and `Subject` execution tests keep passing unchanged, root ones now through the store.

## Retired vocabulary

`RootQuery.Joined`, `RootQuery.BaseTerm` (`Inherited`, `SharedKey`), `RootQuery.Reason.JOINED_DETAIL`, `RootQuery.joined`; `PARTICIPANT_DETAIL_UNJOINED`, `PARTICIPANT_DETAIL_NODE_ID_UNSUPPORTED`, `DISCRIMINATED_OWN_TABLE_SHARED_ELSEWHERE_UNSUPPORTED`; `JoinedTableReprojection`, `GraphitronSchemaValidator.validateJoinedTableReprojection`, `GraphitronSchema.joinedTableReprojectionOf`, `ParticipantRef.JoinedTableBound`, `LaunchSource.DiscriminatedTable.Branch.JoinedDetail`, `BatchedRowsFragments.joinedDetailJoins`, `TypeBuilder.resolveJoinedTableParticipant` and its diagnostic wording "has no base-resident field carrying @reference to name the base->detail join"; and, when this item lands, `JOINED_TABLE_CONDITION_UNSUPPORTED`.

## Reviewer findings

### Round 1 (session_01WkW2JJhXuJLCsY7eeiSuF8, 2026-12-16): revisions requested

Question 1 holds: the goal is well stated and worth having. FS's `SakshendelseNy` under `Sak.hendelser` returns the right rows with every participant field, the five correctness and refusal defects are fixed or refused at build, and planning no longer grows with the number of participants. A base-table page followed by batched per-detail-table lookups can reach that goal. Question 2 does not hold yet. The plan says its proposal "was made from the manual and the spike, not from `JoinedTableReprojection` or `TypeBuilder`", and checking it against the tree changes it: the store already has a one-stage joined-table read, and the forks under "Still to settle at Spec" are the ones that decide which relations get built. The principles architect was consulted, and these findings use its notes after I verified the evidence. In passing I corrected the manual link, which pointed at `reference/polymorphic-types.adoc` but the page lives in `how-to/`.

1. **The store already reads a joined-table participant in one stage, and the plan does not retire that read (question 2).** `RootQuery.discriminated()` builds the base-plus-detail join with a base slice (`RootQuery.Joined`, `RootQuery.BaseTerm` with `Inherited`/`SharedKey`, `Reason.JOINED_DETAIL`). `graphitron_occurrence_participant_detail_entry_defect_rule.sql` refuses what that join cannot alias: `PARTICIPANT_DETAIL_UNJOINED`, `PARTICIPANT_DETAIL_NODE_ID_UNSUPPORTED` and `DISCRIMINATED_OWN_TABLE_SHARED_ELSEWHERE_UNSUPPORTED`. So the claim that "`JoinedTableReprojection` should have no counterpart" is false: the counterpart is in `emit/`. Satisfied when the plan names that path and those defects as deleted or rewritten: the last two go by construction, and the first becomes the join-resolution defect of finding 3. Add a `## Retired vocabulary` section covering them and the walk's side (`JoinedTableReprojection`, `GraphitronSchemaValidator.validateJoinedTableReprojection`, `GraphitronSchema.joinedTableReprojectionOf`, `ParticipantRef.JoinedTableBound`, `LaunchSource.JoinedDetail`, `TypeBuilder.resolveJoinedTableParticipant`), and state whether those walk symbols go in this item or with R1228.

2. **Stage 2 points at a shape that is not on the store side, and it conflicts with a recorded ruling (question 2).** The multi-table two-stage read is still rendered by the walk (`TypeFetcherGenerator.storeMultiTableMethods`). R1228's node "A root over several tables is rendered from its own query" is blocked, and its L5 ("A polymorphic child is one load: a narrow `UNION ALL` over the participants, each participant's projection joined to it", Alf, 2026-12-03) is also blocked and says something different for a polymorphic child. Satisfied when:
   - stage 2 is stated as a store-side lift, one per (interface occurrence, detail table), keyed on the base-to-detail column pairs and rendered through the lift machinery (`KeyedValues`/`LiftEmitter`), rather than as "reuse the multi-table shape";
   - one of the two items says how the 2026-12-16 ruling relates to L5: whether it limits L5 to multi-table interfaces or replaces it for joined-table ones. That is Alf's call to record.

3. **The detail-to-base join is the core fork and needs a stored relation; the plan leaves it open (question 2).** No relation states the join today. Two places guess it the same way, "the first field in declaration order that is one step from detail to base": `RootQuery` around lines 1330-1343, and the defect rule above. That is the field-order guess R393 calls unsound, and R1228's discriminated-root node already says "the detail-to-shared key `RootQuery` reads becomes a relation when the child discriminated flip reads it too". R1274 is that second reader. Satisfied when the plan names:
   - the relation, at the grain of (participant type, base table), with its owner, its sources (inferred: an FK from detail to base whose columns contain the detail primary key; authored: `@discriminator(reference:)`), and a defect covering both an unresolved join and two candidate FKs;
   - how this sits with R393. Every implementation bullet in R393 is shaped for the walk, and R393 keeps the "PK=FK single-valued check" with its message, which contradicts this item's containment rule. Either R1274 ships the inferred source only and R393 is rewritten store-side to add the authored one, or R393's surface folds in here. `depends-on: R393` as R393 is written today would extend what is being retired;
   - the reference page that states the containment rule (`discriminate.adoc` or the `@discriminator` page).

4. **The occurrence model has no slot for stage 2 or for a participant's two parent rows (question 2).** A participant field reads either the stage-1 base row or the stage-2 detail row, so a participant is not quite an ordinary `@table` type. Field residence remains, and it is already stored in `graphitron_occurrence_column.table_name`. Stage 2 also has no GraphQL field to be its producer. Satisfied when the plan names the relation at (interface occurrence, detail table) that carries the lift's key pairs, says how a participant field's source points at the base row or at that relation, and adds a defect for two participants on one detail table whose joins to the base differ, since they cannot share one lookup.

5. **Filters and paths landing on the base table change a store derivation (question 2).** `graphitron_occurrence_need_entry_defect_rule.sql` states that an argument of a field returning an interface with a table of its own lands on each member's table. Defects 1 (`@condition` dropped) and 5 (`NO_ROUTE_TO_TARGET` on `Sak.hendelserNy`) come from that statement. Satisfied when the plan says how that derivation changes for a joined-table interface, so needs land on the base table, and which fact documents pin it.

6. **Scope against R1228 and RC67 is unstated (question 2).** `depends-on` is empty, but the child connection `Sak.hendelser` needs R1228's L3 ("A batched list or single child is loaded from the store") and L4 ("A child connection page is a `LATERAL` load"). Both are blocked, and so is the node "A discriminated root is rendered from its own query". Satisfied when the plan either depends on those nodes or says it delivers the slice of them it needs, so the RC67 target can be judged.

7. **Where the interim refusal lives (question 2, minor).** Refusing `@condition` on a joined-table connection agrees with the ruling. As a store defect it is lifted by deleting a rule; as a walk-validator check it retires with the walk. Satisfied when the plan says which, and gives the refusal its `diagnostics-glossary.adoc` entry and the item that lifts it.

8. **Tests name no tier (question 2, minor).** Satisfied when the Tests bullet names the fact-document folders for the new relation and defects (`testing.adoc` § "What a test is built out of") and a compile-and-call test for the emitted stage-2 lift, alongside the execution tests already listed.

Ready once "Still to settle at Spec" is replaced by answers to findings 1 to 6. The same reviewer session can take round 2.

### Round 2 (session_01WkW2JJhXuJLCsY7eeiSuF8, 2026-12-16): signed off

All eight findings are answered, and rulings A to D settle the forks that were Alf's. Finding 1: the store's one-stage joined read and its three defects are named as retired, and so is the walk's route, with a `## Retired vocabulary` section. Finding 2: stage 2 is a `SELECTED` lift per (occurrence, detail table) rendered through `KeyedValues`/`LiftEmitter`, and ruling A is recorded on both pages (R1228 at `f3ee516`). Finding 3: `graphitron_participant_detail_join` has a grain, an owner, an inferred-only source and three defects, and its relation to R393 is ruling B. Finding 4: residence is read from `graphitron_occurrence_column.table_name`, and `PARTICIPANT_DETAIL_JOINS_DIFFER` guarantees a shared lookup. Finding 5: the `argumentMember` need claim lands on the base. Of the two `argumentMember` rules, only the path-need claim (`graphitron_path_need_claim_argument_member_rule.sql`) fires here; the source claim already excludes a target with a table. Finding 6 is ruling C, and finding 7 is ruling D with `JOINED_TABLE_CONDITION_UNSUPPORTED`. Finding 8: the tests are named by tier. Every relation, rule, symbol and folder the plan names exists as named.

Non-blocking, for the implementer:

* `discriminate.adoc` does not yet describe joined-table participants; it mentions `@reference` "from joined tables" only. Adding that section, with the containment rule, is part of this item's docs, not a correction to an existing description.
* `SERVICE_DISCRIMINATED_OWN_TABLE_UNSUPPORTED` is left to "the plan's first landing says which". That is fine, provided the landing commit records it in the plan.
* R1228's L5 heading still reads "A polymorphic child is one load" under the new ruling. The R1228 author should reword it so the node title does not restate the replaced ruling.

### Round 3 (session_01WkW2JFqtcPdp1onCKJ5uJb, 2026-12-16): revisions requested

This round reviews the plan as revised at `8ff4a1e`. On independence: this session drove R1228 until 2026-12-11. It answered the author's questions about where this item meets R1228, and those answers are folded into "Scope against R1228 and RC67". It has made no commit to this file.

Question 2 holds. The plan extends shapes already in the tree:
* the lift through `KeyedValues` and `LiftEmitter`, with `restrictTo`;
* `Ordered.Page` and the order methods;
* a subtype of `graphitron_occurrence_participant`, at that relation's key `(graph_name, coordinate, participant_type)`;
* a join relation that is a supertype with a subtype per source.

It retires the one-stage joined read rather than standing beside it. It gives the three sites that admit a root one predicate to read. The stage order also holds: `table-types` (7), `occurrence-participants` (36), `occurrence-depths` (41) and `occurrence-bindings` (42). Every symbol, rule file, stage and owner the plan names exists as named. The two names it introduces, `JOINED_TABLE_CONDITION_UNSUPPORTED` and `PARTICIPANT_JOIN_UNRESOLVED`, are rightly absent.

Question 1 fails on one point.

1. **The goal promises one lookup per detail table, and the plan delivers one per participant (question 1).** These passages promise per-table batching:
   * the title's "fast at a hundred and fifty participants";
   * the Goal: "each detail table on the page in one batched lookup";
   * the Direction's stage 2: "one batched key lookup per detail table present", "Batched per detail table, not per participant";
   * the Cost: "1 + k round trips, k the detail tables on the page".

   Ruling F and the read's step 2 say instead that each participant runs its own lookup, and that grouping by table is a later optimization. Under the plan as written, a page over FS's `feilhendelse` costs one round trip per participant on the page, up to 22 for that one table. That cost is bounded by the page size, not by the participant count. A reader of the goal cannot tell which of the two read costs RC67 is judged on. The spike measured neither: it measured one join per detail table.

   Satisfied when:
   * the title, the Goal, the Direction's stage 2 and the Cost state the per-participant read under ruling F, with its bound: at most one lookup per distinct participant on the page;
   * the Tests say what the FS-shaped fixture asserts about that count. "counting the lookups" is there; name the expected number for a page that spans several participants on one detail table.

   If Alf wants per-table grouping inside RC67 after all, that is a ruling to record, and the plan's step 2 and the relation's grain change with it.

Non-blocking, for the implementer:

* **L3's second blocker is not addressed.** L3 is also blocked on "The root query fetchers are emitted from the store", which "Scope against R1228 and RC67" does not mention. The store already reads a parent's key off a parent row that the walk produced: `FrameEmitter`'s batched frame does it with `((Record) env.getSource()).into(<key>)`. R1228 also rules (2026-11-25) that a batched child's `$project` stays the walk's until the projection units flip. So landing 7 does not seem to need store-rendered roots. Say so at landing 7, and re-point L3's blocker on R1228's page when the child load lands.
* **The grain of `graphitron_participant_detail_join`.** It is stated as "one row per joined-table participant". Round 1 asked for the grain (participant type, base table). Either key the relation on both columns, or state why a participant has one base table. `@discriminator(value:)` takes one value, which suggests one base, but nothing stated refuses a type that implements two discriminated interfaces over different bases.
* **An inline joined-table child becomes a batched load.** Ruling J's step 3 changes how many statements such a field costs. That is visible to a consumer counting queries, so its landing is a `feat` or `fix`, not a `refactor`.

### Round 4 (session_01WkW2JFqtcPdp1onCKJ5uJb, 2026-12-16): signed off

The round 3 finding is answered. The Goal, the Direction's stage 2 and the Cost now state the per-participant read of ruling F, 1 + k statements, where k is the number of distinct participants on the page with a selected field off the page row. That cost is independent of how many participants the interface declares, which is what the title claims. The Tests name the counts the fixture asserts: 1 + 3, 1 + 1, and 1 for a selection of page-resident fields only. The three non-blocking notes are taken up:
* landing 7 reads the parent's key as `FrameEmitter` does, and re-points L3's blocker;
* the participant join is keyed on the participant type and the base table;
* the inline child's landing is a `feat`.

Non-blocking: a child connection's lookups batch across every parent page in one load, so the bound on k there is the distinct participants across the batch's pages, not one page's size. The fixture's counts are for a single parent, and an assertion under several parents should expect the union.
