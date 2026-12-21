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

* **The fix.** At the top of `extractCrossTableFields`'s loop, skip a field whose unwrapped return type is an object type or a table-bound type, in the same terms as `graphitron_field_cross_column_rule.sql`, so walk and store cannot answer differently. Such a field then reaches `FieldBuilder` as an ordinary table reference, as `FanAlpha.target` does. The contradiction check itself stays as it is for scalar fields (`DiscriminatorReferenceContradictionPipelineTest` keeps passing unchanged). The javadoc states that non-scalar returns are skipped.
* **No new refusal, no store move.** Nothing an author is told changes except that the false refusal is gone. The contradiction check has no store defect code yet; giving it one (a code, a rule over `graphitron_join_path`, a fact document with a near miss) is design work of its own and is not bundled into this fix. It is named as a gap for the emitters-read-the-store graph.
* **Fixture.** `init.sql` gains a lookup table and a discriminated base whose FK column shares the lookup table's primary-key name, as in the issue (the test database serves examples). The sakila example schema gains the issue's interface, a participant with the object-typed `@reference`, and a scalar near miss (a participant field whose `@reference` names a base-table column, still refused).
* **Tests.**
  * Pipeline tier: the issue's schema builds with no diagnostic, and the participant field classifies as a table reference, not a `ParticipantColumnReferenceField`.
  * Fact document: no `graphitron_field_cross_column` row and no defect for the object field; the scalar near miss keeps its row. This pins walk and store to the same answer.
  * Execution tier: a root list over the interface selects `hendelsestype { kode navn }` on mixed participants and gets each row's lookup row.
* **Docs.** None for authors: no rule they read changes. The changelog entry names #593.
