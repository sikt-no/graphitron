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
2. **Stage 2, details for the detail tables on the page.** The page's rows are grouped by the detail table their discriminator value maps to; one batched key lookup per detail table present (`SELECT ... FROM saksbehandlingshendelse WHERE sakshendelse_id = ANY(?)`), selecting the union of the columns the selected participants on that table need. Batched per detail table, not per participant, and across the whole request (several `Sak` parents share a lookup). Multi-table interfaces already read this way (a narrow first stage, then batched hydration per type name, `docs/manual/how-to/polymorphic-types.adoc`); stage 2 reuses that shape.
3. **A participant is an ordinary `@table` type on its detail row.** `@reference`, `@construct`, `@externalField` and `@nodeId` resolve as on any `@table` type with the detail row as parent; fields inherited from the base read the stage-1 row.

What it removes by construction: the ambiguous shared columns (each detail table read once per row); the failing participant references (ordinary resolution off the detail row); the dropped `@condition` and the refused child path (the connection is a base-table query); the detail-key-equals-foreign-key refusal (stage 2 needs only the detail key from the base row, so a foreign key containing it suffices); `@construct` on a participant (its parent is the detail row); and the planning cost (no statement joins a detail table that is not on the page). `JoinedTableReprojection` should have no counterpart: a joined-table interface becomes a single-table first stage plus a multi-table-style second stage.

Cost: 1 + k round trips, k the detail tables on the page. This is the only strategy: no join strategy, no bound on participants. Merging stage 2 into one statement is outside this item.

### Still to settle at Spec

Written by the implementing session, consulting the principles architect and R1228, weighed against the code (the proposal was made from the manual and the spike, not from `JoinedTableReprojection` or `TypeBuilder`):

* **The store's reading of a joined-table participant.** Where the participant, its detail table and its join to the base are stated (R393's declared join is the natural source; an FK whose columns contain the detail key is accepted), and how `DiscriminatedQuery` (which refuses a participant on a table of its own, `SERVICE_DISCRIMINATED_OWN_TABLE_UNSUPPORTED`) and the root and child emitters of R1228 take it.
* **Filters and paths on the base.** `@condition`, argument and input-field alike, applies to the base query; a child field's path ends on the interface's base table.
* **Participant fields.** Column fields, `@reference` fields (a key step, a condition step, both), `@construct`, `@externalField` and foreign and local `@nodeId`, each read under its participant's rows alone.
* **Until it lands.** The walk refuses defect 1 at build (a `@condition` on a joined-table connection it would drop) so no consumer gets a silent wrong answer in the meantime; nothing else is patched in the walk.
* **Tests.** A sakila fixture shaped like FS's: several participants per detail table sharing column names, a composite detail-to-base key containing the detail key, a child connection with `@defaultOrder` and `@condition`, participants with `@reference`, `@construct`, `@externalField` and `@nodeId`. Execution tests for each defect above; a page whose rows span several detail tables and one whose rows sit on one, counting the statements stage 2 runs; a selection of base fields only, running no stage 2.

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
