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
2. **Stage 2, details for the detail tables on the page.** The page's rows are grouped by the detail table their discriminator value maps to; one batched key lookup per detail table present (`SELECT ... FROM saksbehandlingshendelse WHERE sakshendelse_id = ANY(?)`), selecting the union of the columns the selected participants on that table need. Batched per detail table, not per participant, and across the whole request (several `Sak` parents share a lookup). Multi-table interfaces already read this way (a narrow first stage, then batched hydration per type name, `docs/manual/reference/polymorphic-types.adoc`); stage 2 reuses that shape.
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
