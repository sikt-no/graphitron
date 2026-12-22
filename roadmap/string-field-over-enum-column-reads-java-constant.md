---
id: R754
title: "A String or ID field over a database enum column answers the value the database stores"
status: In Review
bucket: bug
priority: 6
theme: codegen-correctness
depends-on: []
created: 2026-08-20
last-updated: 2026-12-22
---

# A String or ID field over a database enum column answers the value the database stores

## Goal

A field typed `String` or `ID` over a column whose database type is an enum answers the value the
database stores. Today it answers the name of the Java constant jOOQ generated for that value, so a
film whose rating is stored as `PG-13` comes back as `PG_13`, a string the database does not hold.

```graphql
type Film @table(name: "film") {
  rating: MpaaRating @field(name: "RATING")     # a GraphQL enum: answers PG_13, and still does
  sameRowNested: FilmSameRowNest
}

type FilmSameRowNest {
  rating: String @field(name: "RATING")         # text: answers "PG_13" today, "PG-13" after
}
```

`film.rating` is of the Postgres type `mpaa_rating`, whose values are `G`, `PG`, `PG-13`, `R` and
`NC-17`. The first field keeps answering `PG_13`, because that is the name of a value in the GraphQL
enum and GraphQL allows no `-` there. The second field promises text, and the text is the column's.

The two spellings differ only where a database value is no valid Java identifier, which is why the
fault has gone unseen: the enums behind the `String` fields our tests select all spell the same both
ways. Where they differ, today's answer is no value of the column: jOOQ reads `PG-13` back as the
rating and `PG_13` as `null`.

This changes what a client reads, so it ships as a breaking fix (see "Compatibility").

## What is affected

Reproduced against PostgreSQL through the sakila example schema: film 3 stores `NC-17`, and
`sameRowNested { rating }` answered `NC_17`.

The generated fetcher reads the typed jOOQ column, `record.get(Tables.FILM.RATING)`, and gets the
generated Java enum constant. graphql-java's `String` and `ID` scalars turn an object they do not know
into text with `String.valueOf`, and a jOOQ-generated enum keeps the database value on `getLiteral()`
alone. The read is right; the step from constant to database value is missing. It is missing wherever a
column's value reaches a `String` or `ID` without passing through SQL:

* a column of the type's own table, also through a nested type;
* a column reached through `@reference`, also on one participant of a `@discriminate` interface, which
  has a fetcher of its own;
* a slot of the type a `@pivot` returns (a pivot turns rows into fields, one slot per row value), and
  any other field of that type;
* a column of a jOOQ record a `@service` returns, directly or as a member of a plain Java object;
* a field of a type built by `@construct`, where the column fills a slot of the generated record;
* a field a voucher vouches for. A voucher is the signed token `@issue` puts on a type, carrying some
  of its field values. The `@issue` page promises the value the field itself answers, so the two change
  together. Where the accepting side's column is the same enum, a vouched `PG_13` names no value of it.

The first and the pivot's were run; the others are read from the emitters, and "Tests" runs each.

Not affected: an `@outbox` message, which renders a written row's columns to JSON in SQL; a connection
cursor, which already carries the database value; and a node id, whose text must not change, since
clients store it.

## Implementation

**The store states which reads take the database value.** The *store* is the database of facts the
generator derives from the schema and the jOOQ catalog. A new stored relation,
`graphitron_scalar_enum_literal`, holds one row per scalar and generated enum class where the scalar
reads the class's value as its database literal, for example `String` and `MpaaRating`.

* Columns, all in the key: `graph_name`, `type_name`, `source_name`, `class_fqn`. Foreign keys to
  `graphitron_scalar_class` and to `sql_enum_binding`, the Java enum classes the catalog's columns bind
  to, both `ON DELETE CASCADE`. A row's presence is the fact, so there is no payload column.
* Rule: scalars whose `graphitron_scalar_class` row is `BUILT_IN` with class `java.lang.String`, which
  is `String` and `ID`, against enum classes with a `type_name`, which is those jOOQ generated for a
  database type. Catalog sources are the graph's own, through `store_graph_source`.
* Owner: the `macro-expansion` stage, in `MacroExpansion`, directly after `graphitron_scalar_class`. It
  is the earliest stage holding both inputs, and the `graphitron` gatherer already declares that it
  reads the `jooq` family. No rule in this stage reads an `sql_` table yet, so check
  `StageRosterGateTest`.
* The table comment says what a missing row does *not* mean. It is no claim that the value is passed
  through unchanged: a GraphQL enum over a text column has no row and is still mapped by its enum, and
  an array column has none because its element class is not captured.

**One generated helper does the step.** `ColumnValuesClassGenerator` gains
`ColumnValues.literal(Object value)`: `getLiteral()` for an `org.jooq.EnumType`, any other value
unchanged, `null` for `null`. `ConnectionHelperClassGenerator`'s `databaseValue` spells that same test
inline today and calls the helper instead. Asking jOOQ to convert, `record.get(field, String.class)`,
is no substitute where the column's type is not known: it changes the text of `jsonb` and binary
values.

**The fetchers.** The classifier that still decides most fetchers, `FieldBuilder` (the "walk"), states
what happens between read and answer as a `CallSiteCompaction`.

* `CallSiteCompaction.PlainValue` gains an arm, `EnumLiteral`. The read sites switch over `PlainValue`
  with no default, so the compiler lists them; `FetcherEmitter.plainValueRead` is where it is emitted.
* `FieldBuilder.databaseReadCompaction` picks the arm when the relation holds the field's scalar and the
  column's class (`ColumnRef.columnClass`). The rows reach it as a set on `BuildContext`, handed over in
  `GraphitronSchemaBuilder.buildBundle` as `generatedScalars` and `storeConnections` are.
* A read by name has no known column class (`ValueLocator.ByName`). There the walk asks only whether the
  scalar has any row, and the helper tests the value. Only here, and on a type a `@pivot` returns
  (below), is the helper called without a matching class.
* `ChildField.ParticipantColumnReferenceField` has no compaction today and gains one, so its read in
  `FetcherEmitter` goes through `plainValueRead` like the others.
* `ChildField.PivotSlotField` has none either and gains one. Its two reads, in `FetcherEmitter.bindRaw`
  and `dualShapeRecordArmRead`, go through `plainValueRead`.
* Two constructors refuse `EnumKnownOrNull` on a value that is no column's: `ChildField.RecordReadField`
  and `ErrorFieldRead`. They test with `instanceof`, which the compiler does not list, so extend both to
  `EnumLiteral` by hand.

**A type with several uses has one fetcher per field**, taken from the use the walk meets first
(`NestingReach.compute`). Where every use is a nested object, the build already requires them to agree
on the column's Java class, so they agree on the arm: `NESTING_SLOT_TYPES_DIFFER` for a column of the
parent's row, `GraphitronSchemaValidator.compareNestedFieldsShape` for one reached through `@reference`.
A `@pivot` may return the same type, and nothing compares its value column with a nested field's column:
one can be text and the other an enum. Either can come first, and both orders answered `NC_17` when run.

So on a type some `@pivot` returns, the slots and the nested column fields all ask only whether the
scalar has any row, as a read by name does. Every use then picks the same arm, whichever comes first,
and the helper returns text unchanged. The names of those types reach the walk as a second set beside
the first, read from `graphitron_directive_application` (`pivot`) joined to `graphitron_field_target`.
`graphitron_result_pivot` holds them too, but R1228 is moving the emitters off it. The comment in
`FetcherRegistrationsEmitter.collectNestedTypes` says either use gives the same fetcher because the read
name is the same. Correct it: for a plain column the uses agree because of this rule too, and it claims
nothing about `@reference` or `@nodeId`, which a nested use honours and a slot ignores.

**A pivot over an enum column takes `String` as well as `ID`.** Today the build refuses `String` slots
there and accepts `ID` only because `FieldBuilder.valueColumnMapsToScalar` cannot load the consumer's
enum class. For these two scalars it also accepts a class the relation holds for the scalar. That only
relaxes a refusal, and the two scalars then follow one rule.

**The emitters that read the store** ask the same relation in their own query and emit the same helper:

* `VoucherIssueQuery` holds the column's class already; its `Component` says whether the value is
  read as its literal, and `VoucherIssueEmitter` wraps the value before the scalar serializes it. The
  generated `Vouchers` class then depends on `ColumnValues`, so the `VOUCHER_FETCHERS` arm of
  `PlanCompileGraph.addFixedKindEdges` declares that edge. The blanket edges reach fetcher classes only.
* `ConstructEmission` holds each slot's Java class; `ComponentRead` says the same, and
  `ProjectionEmitter.componentFetcher` wraps the component it returns.

**What this adds to code on its way out.** The walk is being replaced by emitters that read the store
(R1228), and the rule is to replace such an emitter rather than extend it, unless the replacement proves
hard (`pipeline-overview.adoc`, "The strangler frame"). It does here: a column field's replacement waits
for the projection units, a pivot's has no store piece yet, and the answer is wrong now. The arm, the
two sets on `BuildContext` and the compactions on `ParticipantColumnReferenceField` and `PivotSlotField`
go with the walk, at that item's nodes "A projected child field's fetcher is emitted from the store" and
"A pivot's fetcher is emitted from the store". The relation, the helper and the two store-fed emitters
stay. `EnumKnownOrNull`, the arm for a GraphQL enum over a text column, is a different fact and stays
where it is.

## Left out

* **A list field over a database enum array column**, `[String]` over `mpaa_rating[]`, keeps answering
  constant names. The store holds no element class for an array column, so the fix starts in the
  catalog's capture. It is a wrong answer on a valid schema and gets an item of its own.
* **A hand-written Java enum bound by a converter.** It has no database literal; its answer is
  unchanged.
* **A custom scalar** (`@scalarType`, `@generatedScalar`). Its own coercion decides what it answers.
* **A Java value that is no column's**: a member of a class a `@service` returns, or an `@externalField`
  method's result. The author's method chose the type; the `@externalField` page requires it to match
  the scalar. This holds also where the class's type is one a `@pivot` returns.
* **A GraphQL enum over a database enum column** whose names do not match is R1078.
* **A `String` facet over an enum column.** The filter it belongs to is refused unless an overriding
  `@condition` replaces it. Whether a facet can still be reached that way was not run.

## Compatibility

Clients that read such a field see its value change where the two spellings differ, so this is a break
made on purpose, as "Existing schemas keep working" in `docs/graphitron-principles.adoc` asks. The case
for it: today's value is one the database does not hold, and the column does not read it back.

Only version 10 clients can hold the old value. By reading the 9.3.0 generator, version 9 passed the
column's Java enum into a generated class whose component is a `String`, which does not compile.

A `@pivot` with `String` slots over an enum column, refused today, builds.

The commit is `fix(R754)!: ...` with a `BREAKING-CHANGE:` footer: a client comparing such a field with
the constant's name compares it with the database value instead. Fetchers and vouchers change in the
same commit, since a voucher must agree with its field.

## User documentation (first-client check)

`docs/manual/how-to/map-types-to-tables.adoc`, § "Enum values: text-column and jOOQ-enum", after the
jOOQ-typed enum case:

> *Text over a database enum.* A field typed `String` or `ID` over a database enum column answers the
> value the database stores: `rating: String` over `mpaa_rating` answers `"PG-13"`, where
> `rating: MpaaRating` answers `PG_13`. Prefer the GraphQL enum, which tells clients which values
> there are. Text is for a set of values you do not want in the schema. A filter on the column still
> takes the GraphQL enum, as below. A list over an enum *array* column is not covered: its elements
> answer the Java constants' names.

`docs/manual/reference/directives/field.adoc` states the rule in one sentence where it describes a
column on a field, linking to that section.

`docs/manual/reference/directives/pivot.adoc`, § Constraints, where the value column's type must map to
the slots' scalar, adds:

> A database enum column maps to `String` and to `ID`, and the slot answers the value the database
> stores.

The relation's own comment documents it for contributors.

## Tests

* **Fact document**, `facts/scenarios/scalar-enum-literal.graphqls`: claims the relation whole for a
  schema using `String`, `ID`, `Int` and a `@scalarType` scalar that delivers `String`; only the first
  two have rows. The enum class bound by a converter is a near miss too. No column of the test database
  has one, so either the catalog gains such a column or a capture test over its own catalog covers it.
* **Unit tier**: `ColumnValues.literal` compiled and called with an enum constant whose literal differs,
  a `String`, a number, a plain Java enum and `null`. The voucher and construct emitters' output is
  compiled and called the same way, from rows read from a fact document. No assertion on generated text.
* **Execution tier, against PostgreSQL**, each on a film whose stored rating is `NC-17` or `PG-13`, since
  the other three spell the same both ways: `sameRowNested { rating }` answers the stored value (film 3,
  `NC-17`), as does the same column as `ID`; through `@reference`; on a `@discriminate` participant's
  `@reference`; on a record a `@service` returns directly and inside a plain object; on a `@construct`
  type. `Film.rating: MpaaRating` still answers `NC_17` for film 3.
* **Pivots, also against PostgreSQL**: a `@pivot` whose value column is `film.rating` answers `NC-17`
  through an `ID` slot and through a `String` slot. Then a type shared by a pivot and a nested field,
  in both orders: the pivot over a text column met first and the nested field over `rating`, and the
  nested field over a text column met first and the pivot over `rating`. The schema in "Reviewer
  findings" gives the first order. For the second, let `Film` nest a type with `text_rating: ID` and
  `Language` pivot `rating` into it. These run in the sakila example, since `graphitron`'s
  `TestSchemaHelper.buildSchema` builds the walk's schema without the store's rows.
* **Pivot refusal**: `PivotValidationTest.valueTypeMismatch_rejected` still refuses `String` over a
  numeric column.
* **Voucher**: extend `VoucherIssueExecutionTest` with a vouched-for `String` over an enum column whose
  spellings differ; the voucher carries the value the field answers. A test of `PlanCompileGraph` over
  a schema with `@issue` holds the new edge, since `IncrementalCompileHarnessTest`'s schema has none.
* **Unchanged neighbours**: a cursor over an enum column and a node id with an enum key column keep
  their text. Name the existing tests that hold this, or add them.

`GraphitronSchemaBuilderTest.EnumReadCompactionCase` retires with the walk and takes no new cases.

## Roadmap entries

Made when this lands:

* File a Backlog item for a list field over a database enum array column ("Left out", first entry).
* On R1228's node "A projected child field's fetcher is emitted from the store", note that it reads
  `graphitron_scalar_enum_literal`; that `EnumKnownOrNull` still needs a stored fact; and that a column
  of a record held by a plain Java object has no `graphitron_occurrence_column` row, measured
  2026-12-22 with `films: [FilmRow!]!` on a class returning film records.
* On R1228's nodes "A pivot and its slots are stated at the occurrence" (P2) and "A pivot's fetcher is
  emitted from the store", note that a slot must lead to its value column's Java class. The fetcher then
  takes the helper when any use of the field reads a class with a row for its scalar, and the rule that
  asks only about the scalar goes. On "A pivot's author errors are stored defects" (P4), note that an
  enum value column is valid for `String` and `ID`.

## Other solutions we've considered

* **Refuse the schema instead.** The build refuses a `String` *filter* over an enum column
  (`FILTER_ENUM_COLUMN_NOT_ENUM`), because a client could send a value the column cannot hold. An
  output has no such risk: every value comes from the column. Refusing would stop schemas that build
  today, to correct a spelling.
* **State it per field occurrence**, as `graphitron_occurrence_column_conversion` does for values
  written. The answer depends on the scalar and the enum class and nothing else about the field, and a
  fact is not restated at a finer grain than the thing it is about (`fact-model.adoc`). It would also
  miss the record inside a plain object, which has no occurrence row to hang on. The write side's
  relation has the same dependency and sits per occurrence, so the two differ; whether to align them
  is Alf's and Filip's to say, and this plan does not depend on it.
* **Leave it a join in each reader's query.** The relation is a product of two others, so nothing in it
  is new. But three readers would each repeat which scalars and which enum classes count, and could
  come to disagree.
* **Convert once, in the scalar.** graphql-java refuses a schema that replaces its built-in `String`.
* **Refuse a pivot and a nested field that share a type but disagree on the column's class.** One rule
  would then cover every use. But the `@pivot` page allows the sharing, and it would stop schemas that
  build today.
* **Convert only the pivot's own slots.** Where the nested field is met first, its fetcher also reads
  the pivot's row, so the pivot would still answer `NC_17`.
* **Ask only about the scalar on every nested type.** It needs no set of pivot types, but it puts the
  helper around text reads in every schema with an enum in its catalog, where the store already settles
  the class.
* **Wait for the store-fed fetchers.** That node is blocked on the projection units, and the answer is
  wrong now.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvtSGm9pQgCmRynJK1a, 2026-12-22)

Question 1 fails on one point: the goal is clear, but the plan does not reach every field it promises.
Question 2 passes: the relation, the helper and the new `PlainValue` arm each extend a shape the tree
already has.

1. **A field read by a `@pivot` slot's fetcher still answers the constant's name (question 1).** "What
   is affected" lists a `@pivot` slot as not affected, because the build refuses to type it `String`
   over an enum column. Two shapes get past that. Both were added to the sakila example schema, built
   with the Maven plugin and run against PostgreSQL. On film 3, which stores `NC-17`, `ADAPTATION` and
   `bProbeNest { rating }` both answered `NC_17`.

   ```graphql
   type Language @table(name: "language") {
     probeIdPivot: ProbeIdSlots @reference(path: [{key: "film_language_id_fkey"}])
       @pivot(on: "title", value: "rating", vocabulary: "ProbeFilm")
   }
   enum ProbeFilm { ADAPTATION @field(name: "ADAPTATION HOLES") }
   type ProbeIdSlots { ADAPTATION: ID }

   type Film @table(name: "film") {
     aProbePivot: ProbeShared @reference(path: [{table: "film_translation"}])
       @pivot(on: "lang_code", value: "title_txt")
     bProbeNest: ProbeShared
   }
   type ProbeShared { rating: String }
   ```

   * **An `ID` slot over an enum column is accepted.** `FieldBuilder.valueColumnMapsToScalar` refuses
     `String`, but for `ID` it asks whether the column's class is a number. It looks the class up on
     the generator's own class loader, does not find a consumer's enum there, and accepts the slot. By
     reading, `graphitron`'s own tests have the enum on that loader and would refuse it, so a test in
     that module would not show the fault.
   * **A nested `String` field shares the pivot's fetcher.** `pivot.adoc` § Constraints allows one type
     to be both a pivot's result and an ordinary nested object. Such a type has one fetcher per field,
     from whichever use is met first (`FetcherRegistrationsEmitter.collectNestedTypes`). Here that was
     the pivot, whose read in `FetcherEmitter.bindRaw` is by name and has no compaction, so the new arm
     never applies to `Film.bProbeNest.rating`. The plan's reason that a shared type's parents agree on
     the arm does not cover a pivot among them; nothing refused this schema.

   What would satisfy it: the plan says, for each of the two shapes, whether the field answers the
   database value, is refused, or is left out. "What is affected", the sentence on shared nested types,
   the user documentation and "Tests" then say the same.

   *Response (author, 2026-12-22):* both shapes answer the database value. On a type some `@pivot`
   returns, every slot and nested column field asks only about the scalar, so all uses pick the same arm
   in either order. The order you did not run, nested field first, was run and is wrong today too, which
   is why converting the slot alone is not enough. The build also accepts `String` slots over an enum
   column, so `String` and `ID` follow one rule. Changed: "What is affected", "The fetchers", "Left
   out", "Compatibility", "User documentation", "Tests", "Roadmap entries" and "Other solutions we've
   considered".

## Handover (implementation, In Review)

Landed as one `fix(R754)!` commit. The plan above is unchanged; deviations and gaps:

* **Fixtures moved.** A scalar `@reference` through `film_pkey` is refused (a primary key is admitted
  only as the whole path of a table-bound field), so the referenced case is `Inventory.filmRating`
  through `inventory_film_id_fkey`. The `@service` holder is a top-level record, `FilmRatingShelf`:
  a nested record renders its binary name in the generated import, a known separate defect.
* **Where each case is shown.** `EnumLiteralExecutionTest` (nested `String` and `ID`, referenced,
  discriminated participant, `@service` direct and held, `@construct`, pivots as `String` and `ID`,
  and the shared-type orders A and B); `VoucherIssueExecutionTest` (a vouched-for rating carries
  `NC-17`); `ColumnValuesLiteralTest` (the helper); `EnumLiteralReadTest` (the relation, the construct
  and voucher flags, the walk's sets); `PlanCompileGraphTest` (the voucher unit's precise edge to
  `ColumnValues`); fact document `scenarios/scalar-enum-literal`. The cursor case is held by the
  existing `CursorFormatExecutionTest.enumColumn_cursorCarriesTheLiteral_andPagesBackwardFromIt`.
* **Gaps.** No catalog column is bound to a hand-written Java enum by a converter, so that near miss
  has no fact document. The custom-scalar near miss uses a `@generatedScalar` (`Path`) in place of a
  `@scalarType`. The construct and voucher emitters are shown by their flags and at execution, not by
  a unit compile-and-call. A node id over an enum key column has no new test; its encoder never
  reaches the new compaction.
* **`readsAny` is a stand-in.** A slot on a type some `@pivot` returns wraps whenever its scalar has
  any row in the relation, because one fetcher serves every use of the type. That is a type-grain
  stand-in for a fact that belongs per occurrence (the slot's value column class). It goes with the
  walk; noted on R1228's P2 and pivot-fetcher nodes. Do not copy `pivotResultTypes` into a relation.

Architect, at take-up: (1) a generated column on `graphitron_scalar_class` instead of a pair
relation: not taken, the reviewed spec's relation was kept; the walk and emitter work is the same
either way, so the fork is the reviewer's to reopen. (2) Keep the walk's input minimal: the sets are
computed once in `buildBundle` behind one predicate, `FieldBuilder.enumLiteralCompaction`. (3) Answer
the pivot relaxation from the store: `valueColumnMapsToScalar` reads `ctx.enumLiterals`. (4, 5) Taken.

Architect, before handover: (1) `ConstructEmission` matches the relation in Java on `scalar class`
and leaves out `source_name`, where `VoucherIssueQuery` left-joins on all four columns. Kept: a class
name names one class on the classpath, so the two readers cannot disagree; the source is in the key
for the foreign key and cascade. The string key is the weaker shape, and the reviewer may ask for the
join. (2) `EnumLiteralQuery` joins a directive application's coordinate to a built `type.field`
string; acceptable for code retiring with the walk. Harvest note added to R1228: P2 and the pivot
fetcher retire `pivotResultTypes`, `readsAny` and the `enumLiterals.reads` call in
`valueColumnMapsToScalar`. (3) `readsAny` stated as a stand-in above. (4) `EnumLiteralQuery` sits in
`emit` but feeds only the walk; `EmissionCensusTest` does not count it. (5) No action.
