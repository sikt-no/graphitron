---
id: R1274
title: "A joined-table discriminated interface is read from the store: correct, accepted as consumers declare it, and fast at a hundred and fifty participants"
status: Spec
bucket: feature
priority: 1
theme: classification-model
depends-on: []
created: 2026-12-16
last-updated: 2026-12-16
---

# A joined-table discriminated interface is read from the store: correct, accepted as consumers declare it, and fast at a hundred and fifty participants

## Goal

A discriminated interface whose participants each live on a detail table of their own (joined-table inheritance) is read from the fact store, under a root field and under a child connection, and gives the right rows with every field a participant declares, at the size a real consumer has: FS hendelseslogg's `SakshendelseNy`, 153 participants on 26 detail tables, under `Sak.hendelser`. Today the walk generates it, builds green and answers wrong (filters dropped, references failing at runtime, ambiguous columns), refuses the consumer's real keys and paths, and plans slowly. When this lands the store owns the shape, every defect below is fixed or refused at build, and the read stays fast however many participants the interface has, since it never joins a detail table: it reads a page from the base table and then each detail table on the page in one batched lookup. It is wanted in RC67, together with `@construct` under such participants.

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
2. **Stage 2, details for the detail tables on the page.** The page's rows are grouped by the detail table their discriminator value maps to; one batched key lookup per detail table present (`SELECT ... FROM saksbehandlingshendelse WHERE sakshendelse_id = ANY(?)`), selecting the union of the columns the selected participants on that table need. Batched per detail table, not per participant, and across the whole request (several `Sak` parents share a lookup). Per ruling A, multi-table interfaces read the same way, a narrow page then follow-up batches; that half is R1228's L5.
3. **A participant is an ordinary `@table` type on its detail row.** `@reference`, `@construct`, `@externalField` and `@nodeId` resolve as on any `@table` type with the detail row as parent; fields inherited from the base read the stage-1 row.

What it removes by construction: the ambiguous shared columns (each detail table read once per row); the failing participant references (ordinary resolution off the detail row); the dropped `@condition` and the refused child path (the connection is a base-table query); the detail-key-equals-foreign-key refusal (stage 2 needs only the detail key from the base row, so a foreign key containing it suffices); `@construct` on a participant (its parent is the detail row); and the planning cost (no statement joins a detail table that is not on the page). What it retires, the store's one-stage joined read and the walk's joined-table route, is listed below.

Cost: 1 + k round trips, k the detail tables on the page. This is the only strategy: no join strategy, no bound on participants. Merging stage 2 into one statement is outside this item.

### The participant's join to the base

Which foreign key makes a participant's rows specialisations of base rows is a fact about the participant, declared once or inferred once, never a side effect of one of its fields (R393's finding, absorbed per ruling E).

**The surface.** `@discriminator` gains `reference: [ReferenceElement!]`, the shared path grammar unchanged, written from the detail table to the base:

```graphql
type MaskinportenApplikasjon implements Applikasjon
        @table(name: "maskinporten_applikasjon")
        @discriminator(value: "MASKINPORTEN", reference: [{key: "fk_maskinporten_applikasjon_subjekt"}]) {
```

It sits on `@discriminator`, not on the field returning the interface (`@referenceFor`) or on `@table`, because the join is the same for every field that returns the interface and exists only for a discriminated participant (R393's grain argument). It takes exactly one element naming a foreign key; a chain or a `{condition:}` element has no meaning as an identity join. The application decodes into the existing path family (`graphitron_ast_reference_entry` and its elements, whose parent is any application), so no grammar is added.

**The relation.** `graphitron_participant_detail_join`, one row per joined-table participant: "the participant type `T` on detail table `D` joins the base table `B` by the foreign key `K`". A supertype with a subtype per source, each written by its owner (`modeling-discipline.adoc`): the declared join, from `@discriminator(reference:)`, and the inferred join, a foreign key from `D` to `B` whose columns contain `D`'s primary key, written only where none is declared. Containment, not equality, is the single-valued test either way, so FS's `(sakshendelse_id, hendelsestype, table_name)` against primary key `sakshendelse_id` is accepted. Its column pairs are a child relation at the grain of one pair. It is at type grain, derived from `graphitron_type_member`, `graphitron_tabletype` and the `@discriminate`/`@discriminator` entries, not by collapsing occurrence rows, so it is written in or just after `table-types` and ahead of `occurrence-depths` and `occurrence-bindings`, which read it. Marked and swept with the type facts it reads.

Defects, at the participant's `@discriminator` (or `@table` where none is written):

* `PARTICIPANT_JOIN_UNRESOLVED`: nothing declared and no foreign key from `D` to `B` contains `D`'s primary key. The detail names the candidate foreign keys and `@discriminator(reference:)` as the remedy. Replaces `PARTICIPANT_DETAIL_UNJOINED`, whose test was the field-order guess.
* `PARTICIPANT_JOIN_AMBIGUOUS`: nothing declared and two or more such foreign keys, the audit-column case R393 was filed for. The detail names them and the argument.
* `PARTICIPANT_REFERENCE_NOT_AN_IDENTITY_JOIN`: the declared `reference:` is not one foreign-key element from `D` to `B` whose columns contain `D`'s primary key. The detail says which of the three it fails.
* `PARTICIPANT_REFERENCE_ON_SHARED_TABLE`: `reference:` written on a participant whose table is the base. A single-table participant has no identity join.

Ruling F makes the planned `PARTICIPANT_DETAIL_JOINS_DIFFER` unnecessary: a lookup is per participant, so two participants on one detail table with different joins are two lookups, not a conflict.

The surface and the containment rule go on the `@discriminator` reference page, with a joined-table example beside the single-table one, and correct its stale "the implementer's `@table` must match the interface's" constraint; `discriminate.adoc` gains the joined-table participants section; `how-to/polymorphic-types.adoc` says when to name the join (several foreign keys back to the base).

### The read: a page, then lookups

The read is the same at a root and under a parent (ruling A), and its two halves are separate per ruling F: the page is what differs between interface kinds, the participant lookups are one piece of code for all of them.

1. **The page** is the base table alone: discriminator, `@condition` (argument and input field), `@defaultOrder`/`@orderBy`, cursor, `totalCount` and the path from the parent. It answers, per row, its position, its discriminator value, the participant's key on its own table and the page-resident columns the selection reads. A multi-table interface's page is R1228's L5 (a narrow `UNION ALL`); it answers the same per-row shape, so the lookups below serve it unchanged.
2. **The participant lookups.** For each participant with rows on the page and a selected field that is not page-resident, one batched lookup on its own table by that table's primary key, read off the page row, through `KeyedValues` (`VALUES (__idx__, key...)`), selecting what the participant's selected fields read. A relation `graphitron_occurrence_participant_lift`, one row per interface occurrence and participant, states it: "under occurrence `O`, participant `T`'s own row is read from table `P` by its primary key, taken from the page row's columns `C`". Its key is a primary key with target origin (`code-generation-triggers.adoc` § Producer), whatever foreign key joined it to the base: for FS, `sakshendelse_id = base.id`, not the three foreign-key pairs. It is a new grain keyed into `graphitron_occurrence`, not a kind of `graphitron_occurrence_producer_lift` (which is one row per producer), and the interface occurrence is its producer, so it has no GraphQL field of its own. A same-table participant's row is a row of the base, so for a single-table interface its fields are all page-resident and it runs no lookup: the same code, an empty set of lookups. Several participants on one table (22 on FS's `feilhendelse`) each run their own lookup; grouping them into one per table and key is the optimization ruling F leaves for later, and the relation's grain does not stand in its way.
3. **A participant field reads one of two rows, and which is stored.** `graphitron_occurrence_column.table_name` is not enough: a base column reached from a detail participant is a path from `D` to `B`, and it reads the page row only when that path is one step over the participant's identity join with no condition; any other path is a real join off the participant's row. So residence is a stored fact per participant field occurrence, `PAGE` or `PARTICIPANT`, derived in `occurrence-bindings` from the join relation and the path steps, and the emitter reads it rather than deciding. A participant's `@reference`, `@construct`, `@externalField` and `@nodeId` resolve with its own row as parent, as on any `@table` type, through its `$project` restricted to its `PARTICIPANT`-resident fields (the `restrictTo` path `LiftEmitter.lift` uses).
4. **What graphql-java receives** for a participant is one record per page row: the page row's columns, and the participant row's under its alias, merged by `__idx__` in the fetcher before the type resolver sees it. Which participant a row is comes from the discriminator value on the page row, as the single-table read resolves it today.

### Needs land on the base table

Two need claims land a field returning an interface on each member's table: `fieldMember` (`graphitron_path_need_claim_field_member_rule.sql`), which carries the field's own path, and `argumentMember` (priority 70 in `graphitron_path_need_precedence`), which carries its arguments. For a joined-table interface each member's table is a detail table, so defect 5 (`NO_ROUTE_TO_TARGET` on `Sak.hendelserNy`, a written path ending on the base) comes from `fieldMember`, and defect 1 (the dropped `@condition`, whose filter terms have no landing on the detail tables) from `argumentMember`. For an interface with a table of its own and at least one participant on another table, both claims land once, on the interface's base table, with the interface as target: the page is a base-table query, so its path, arguments and filter terms end there, and one need about the base replaces 153 identical ones. The single-table and multi-table cases are unchanged (ruling G); a single-table interface's per-member needs already land on the base, and folding them into the one claim is left to a reader that wants it. Pinned by fact documents: a written path from a parent to a joined-table interface's base resolving, an argument and a `@condition` input field on a joined-table connection landing on the base, and the single-table case answering as before.

### What it retires, and what it leaves

The store's one-stage joined read goes, since its root is taken over by the page-then-lookups read (ruling H): `RootQuery`'s `Joined`, `BaseTerm` (`Inherited`, `SharedKey`), `Reason.JOINED_DETAIL` and the method `RootQuery.joined`, with its field-order guess at the join. In `graphitron_occurrence_participant_detail_entry_defect_rule.sql`, `PARTICIPANT_DETAIL_NODE_ID_UNSUPPORTED` and `DISCRIMINATED_OWN_TABLE_SHARED_ELSEWHERE_UNSUPPORTED` go by construction (a participant's `@nodeId` resolves off its own row; a table shared by several participants is one lookup each), and `PARTICIPANT_DETAIL_UNJOINED` becomes `PARTICIPANT_JOIN_UNRESOLVED`. `SERVICE_DISCRIMINATED_OWN_TABLE_UNSUPPORTED` stays: a service's joined participants are refused before any read, and lifting that is not this item's.

The walk is not touched (ruling G). Its joined-table route, `JoinedTableReprojection`, `GraphitronSchemaValidator.validateJoinedTableReprojection`, `GraphitronSchema.joinedTableReprojectionOf`, `ParticipantRef.JoinedTableBound`, `LaunchSource...JoinedDetail` and `TypeBuilder.resolveJoinedTableParticipant`, keeps emitting for the shapes this item does not take: a joined-table child list or single child, the re-read after a DML write, and the inline `TableInterfaceField`. The fields this item covers are wired to what the store emits. Two consequences are accepted and stated:

* The walk still refuses what the store now accepts. `TypeBuilder.resolveJoinedTableParticipant` raises a build-failing diagnostic for a foreign key that only contains the detail key, a participant with no base-resident `@reference`, and a `@reference` to a third table, and drops the participant. FS's schema hits the first and the second, so adding the store's read alone does not get FS a build. Open, and Alf's call: either those three diagnostics stop being fatal where the store accepts the participant (the walk keeps dropping it, and the store refuses every walk-emitted shape that reaches a participant the walk dropped, so nothing answers without it), or the walk's PK=FK test is widened to containment. The first changes no walk emission and lets the walk's refusal retire with its route; the second is a patch to the walk.
* `@discriminator(reference:)` is not read by the walk. A shape the walk still emits for keeps the field-scan join; the store's declared join reaches it when that shape moves to the store.

The walk's route is retired by whichever item takes its last reader; R752 (the reprojection's first-wins fold) waits for that, and R1253 is unaffected.

### Scope against R1228 and RC67

Per ruling C, this item builds the slice of R1228's L3 and L4 that `Sak.hendelser` needs: a child connection page over a base table, cut per parent (`LATERAL`, ordered by the order method's own sort fields, as R1228's ruling of 2026-12-04 says), and the batched detail lookups after it. It is built as the first piece of L3 and L4, in their terms and on their relations, so R1228 extends it rather than replacing it; R1228's L5 (the multi-table half) and the general batched child stay R1228's. The root case comes through the same read and takes over the discriminated root's joined path; "A discriminated root is rendered from its own query" in R1228 keeps the single-table half.

### Until it lands

`JOINED_TABLE_CONDITION_UNSUPPORTED`, a store defect at a `@condition` on a field returning a joined-table interface (argument or input field), so the walk's silent drop becomes a build error now. It has a `diagnostics-glossary.adoc` entry naming this item's goal in prose, and this item deletes its rule.

### Tests

* Fact documents, in `graphitron-model/src/test/resources/facts/scenarios/` and `facts/defects/`: the participant join, inferred with a key equal to the detail primary key and one extending it, declared over an ambiguous pair (the audit-column shape), and each defect (none, several candidates, a declared reference that is a chain, a condition, to a third table or not containing the key, and one on a same-table participant); residence of a participant field, page-resident over the identity join, participant-resident over another path or a condition; the participant lift per occurrence and participant; needs landing on the base; the interim refusal and its near miss on a single-table interface.
* Compile-and-call tests at unit tier for the emitted page method and the emitted participant lift, calling the generated methods with keyed values (`testing.adoc` § "Unit tier").
* A sakila fixture shaped like FS's: several participants per detail table sharing column names, a composite detail-to-base key containing the detail key, a second foreign key from a detail table back to the base (so only a declared `reference:` resolves it), a child connection with `@defaultOrder` and `@condition`, participants with `@reference`, `@construct`, `@externalField` and `@nodeId`. Execution tests for each of the consumer's defects, at the root and under the child connection; a page spanning several participants and one on a single participant, counting the lookups; a selection of page-resident fields only, running none. The existing `Party` and `Subject` execution tests keep passing unchanged, root ones now through the store.

## Retired vocabulary

`RootQuery.Joined`, `RootQuery.BaseTerm` (`Inherited`, `SharedKey`), `RootQuery.Reason.JOINED_DETAIL`, `RootQuery.joined`; `PARTICIPANT_DETAIL_UNJOINED`, `PARTICIPANT_DETAIL_NODE_ID_UNSUPPORTED`, `DISCRIMINATED_OWN_TABLE_SHARED_ELSEWHERE_UNSUPPORTED`; and, when this item lands, `JOINED_TABLE_CONDITION_UNSUPPORTED`. The walk's joined-table symbols are not retired here (ruling G).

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
