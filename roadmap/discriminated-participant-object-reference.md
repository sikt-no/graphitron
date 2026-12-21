---
id: R1270
title: "An object-typed @reference on a @discriminate participant is a reference, also when a base-table column shares its name"
status: In Progress
bucket: bug
priority: 1
theme: classification-model
depends-on: []
created: 2026-12-15
last-updated: 2026-12-21
---

# An object-typed @reference on a @discriminate participant is a reference, also when a base-table column shares its name

## Goal

On a participant of a `@discriminate` interface, a field that returns an object type through a one-step FK `@reference` resolves to the row the FK points at, as it does on any other table type, whether or not the base table has a column with the field's name. Today the build refuses it when such a column exists (GitHub #593, reported on RC60, unchanged on trunk). That is a defect on a valid schema, so it is a regression and is fixed first (`docs/architecture/explanation/defects-as-facts.adoc`).

```sql
create table hendelsestype (hendelsestype text primary key, navn_nb text not null);
create table sakshendelse (id bigint primary key,
  hendelsestype text not null references hendelsestype (hendelsestype));  -- sakshendelse_hendelsestype_fk
```

```graphql
interface Sakshendelse @table(name: "SAKSHENDELSE") @discriminate(on: "HENDELSESTYPE") {
  hendelsestype: Hendelsestype!
}
type SaksbehandlingsstatusEndret implements Sakshendelse
    @table(name: "SAKSHENDELSE") @discriminator(value: "SAKSBEHANDLINGSSTATUS_ENDRET") {
  hendelsestype: Hendelsestype! @reference(path: [{key: "sakshendelse_hendelsestype_fk"}])
}
type Hendelsestype @table(name: "HENDELSESTYPE") {
  kode: String! @field(name: "HENDELSESTYPE")
  navn: String @field(name: "NAVN_NB")
}
```

Today the build fails with `SaksbehandlingsstatusEndret.hendelsestype ... carries @reference but its resolved column 'hendelsestype' already exists on the interface/base table 'sakshendelse'; ... must be removed`. After, the build passes and `hendelsestype { kode navn }` reads the `hendelsestype` row, as an object-typed `@reference` on a participant already does where no base column shares the name (`FanAlpha.target` in the sakila example schema). Lookup tables named like their code column (code → code table) are a common shape, so the refusal hits real schemas.

## Cause

`TypeBuilder.extractCrossTableFields` collects a participant's fields read one FK step off the shared table, to project each as a column from the other table. Its javadoc says it collects scalar fields, but the loop never looks at the field's return type. It takes `@field(name:)`, else the field name, as a column name. For `hendelsestype` that name is a base-table column, so the contradiction check fires. Had the base not had that column, the loop would have found `hendelsestype` on the target table (its primary key) and recorded a scalar column read for an object field, which is just as wrong; `FanAlpha.target` escapes only because `fan_target` has no column named `target`.

The store already draws the line: `graphitron_field_cross_column_rule.sql` admits a field only when its named type is not an `OBJECT` and not a table type. The walk is behind the store, not the other way round.

## Plan

Shipped at `9ad2b25`; what follows is the reviewer's map of it, and where it departs from the approved plan.

* **The fix.** `TypeBuilder.extractCrossTableFields` skips a `@reference` field whose named type is an object type or a `@table` interface (`readsRowNotColumn`), the two arms of `graphitron_field_cross_column_rule.sql`'s type test (`kind <> 'OBJECT'`, no `graphitron_tabletype` row). Unions and plain interfaces are not skipped, because the rule admits them. The contradiction check for scalar fields is unchanged; `DiscriminatorReferenceContradictionPipelineTest` passes unchanged. The javadoc says object returns are skipped and why.
* **Fixture.** `init.sql` gains `milestone` (code table, key column `milestone`) and `milestone_event`, whose `milestone` column is both the discriminator and the FK, as `hendelsestype` is in #593. Labels differ from codes, so a read of the base column where the row was asked for shows.
* **Tests.**
  * `facts/scenarios/participant-object-reference.graphqls`, a case of the `participant-fields` keystone: `CaseOpened.milestone` and `CaseClosed.milestone` draw no `graphitron_field_cross_column` row, and `CaseClosed.milestoneLabel` (a scalar over the same FK) draws one. As a scenario it stores no defect, and `graphitron` generates it at `generate-test-sources`, which the old walk refused. So the document pins the store's answer and the generation pins the walk's.
  * Sakila example: `MilestoneEvent` / `CaseOpened` / `CaseClosed` / `Milestone` and `Query.allMilestoneEvents`. `GraphQLQueryTest.milestoneEvents_objectReferenceNamedLikeBaseColumn_readsTheCodeTableRow` reads `milestone { code label }` over mixed participants, and `milestoneLabel` beside it. `EmissionCensusTest` lists the new root, units and order method.
* **Departures from the plan.**
  * No new `*PipelineTest`. The architect pointed out that `TestSchemaHelper.buildSchema` pipeline tests take no new cases (`testing.adoc`, "What is not an example") and that asserting the walk leaf (`ParticipantColumnReferenceField` or not) pins vocabulary that is being retired. The scenario's generation and the execution test cover the same ground.
  * The near miss is the scalar `milestoneLabel`, which keeps its cross-column row, not a field that is still refused. A refused field cannot sit in a scenario or in the example schema, since both must build. The refused shape stays covered by `DiscriminatorReferenceContradictionPipelineTest`, and its missing store defect is already an open decision in the emitters-read-the-store graph, so no new gap is filed.
* **Docs.** None for authors: no reference page states the contradiction refusal, and no rule an author reads changes. At Done, the changelog entry names GitHub #593.
