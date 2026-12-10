---
id: R1251
title: "A facet value can carry the row its key references"
status: Spec
bucket: feature
priority: 5
theme: pagination
depends-on: [emitters-read-the-store]
created: 2026-12-10
last-updated: 2026-12-10
---

# A facet value can carry the row its key references

## Goal

A facet (an `@asFacet` filter field, whose connection lists each value of the field's column with its count) can name the `@table` type its value is a key of, with `@asFacet(references: "<Type>")`, and each facet value then carries that row as a field of the synthesised value type. A client building a filter dropdown gets the code, its display name and its count in one query, instead of reading the names from a separate query over the code table. Origin: [issue 597](https://github.com/sikt-no/graphitron/issues/597); the issue's other ask, facets on child and `@table` interface connections, is R1246.

In sakila, `film.language_id` is a foreign key into `language`, which the `Language` type exposes:

```graphql
input FilmFacetFilter {
    language: [Int!] @field(name: "LANGUAGE_ID") @asFacet(references: "Language")
}
```

generates

```graphql
type LanguageFacetValue { value: Int!  count: Int!  language: Language! }
```

so `filmsFaceted { facets { language { value count language { name } } } }` returns each language id, its film count and its name. Without `references:` the value type stays `IntFacetValue { value count }`, as today. In the reporter's schema the same argument, `@asFacet(references: "Hendelsestype")` on a facet over `SAKSHENDELSE.HENDELSESTYPE`, gives `HendelsestypeFacetValue { value count hendelsestype }`.

## Why this waits on the store-emission work

The plan resolves the row the way graphitron resolves every other `@table` child under a record-backed parent: a child lookup, keyed on what the parent holds (here the bucket's value), batched through a DataLoader. Two pieces of that are not in the tree yet in a form this can extend without growing what is retiring:

- **The bucket type's third field must be wired.** Facet value types are still minted by the walk: `ConnectionPromoter` builds each `<Scalar>FacetValue` (around `ConnectionPromoter.java:589`) and the connection's `facets` field (around `:689`), and the runtime schema-shape classes (`SchemaShapePlanner`) and fetcher registrations are built from the classified schema. A field minted only in `graphitron_field_minted_candidate_rule.sql` would have no runtime type field and no registration. R1228's node "`@asFacet` behind an authored connection type" is blocked on exactly this, emitting the schema's types and their registrations from the store; this item needs the same.
- **The lookup under a generated record needs a store-rendered child load.** The bucket is a generated record, not a class on the classpath at capture, so its child lookup cannot be described by the reflected lift members the walk's lookups use. R1228's L3, "A batched list or single child is loaded from the store", renders a child load from the store's lift facts alone.

So `depends-on` names R1228, and the two nodes are "`@asFacet` behind an authored connection type" and "L3. A batched list or single child is loaded from the store". Building it on the walk now would mean a third facet path through `ConnectionPromoter` and a reflected lift for a generated class, both on R1228's delete list.

## Implementation

Directive: `directive @asFacet(references: String) on INPUT_FIELD_DEFINITION` in `graphitron-model`'s `directives.graphqls`, its description saying what the argument names.

Store, definition grain (what the author wrote):

- An authored subtype of `graphitron_facet_binding`, one row per `@asFacet` application that writes `references:`, carrying only the referenced type name. Not a nullable column on the binding: most facets carry none.
- The bucket type name stated once, at the binding grain: `<Scalar>FacetValue` / `<Scalar>FacetValueOrNull` for a plain facet, `<Type>FacetValue` / `<Type>FacetValueOrNull` for a referencing one. `graphitron_connection_facet.bucket_type_name` stops computing its own spelling and carries the binding's. `ConnectionConstruction.facetsOf` and `EmitPlan` (around `EmitPlan.java:209`) read the stored name instead of calling `FacetNaming.facetValueTypeName`; `FacetNaming`'s spelling then has the store as its only user, or moves into the rule that writes it, and `ConnectionPromoter`'s mint is gone by the time this lands (see above).

Store, occurrence grain (what it resolves to where it is used): which foreign key and which target key a facet's value resolves through is a use-site fact, since the column a facet groups by is resolved at the use site (`graphitron_facet_binding.column_name`'s comment: the table "is resolved against the catalog at the use site and is not here"). A derived relation keyed by the facet's filter input occurrence (`graphitron_occurrence_producer_facet.filter_coordinate`), filled in the anchoring phase from `graphitron_occurrence_column` (the column the occurrence binds where its path lands) and the catalog's constraints, states: the foreign key from that column's table into the referenced type's table (`graphitron_tabletype`) that has the column among its columns, the column it maps to there, and the target's unique key consisting of that column alone (its `sql_primary_key`, or a one-column unique key). Its stage raises defects at the `@asFacet` position:

- `FACET_REFERENCE_NOT_A_TABLE_TYPE`: the named type is not a `@table` type (definition grain, raised beside the binding).
- `FACET_REFERENCE_NO_KEY`: no foreign key takes the column into the type's table.
- `FACET_REFERENCE_SEVERAL_KEYS`: more than one does.
- `FACET_REFERENCE_KEY_NOT_UNIQUE`: the target column is not unique on its own, so one value could name several rows. A composite foreign key passes when the target column alone is unique and the other columns only narrow it, which is the reporter's `(hendelsestype, har_organisasjon)` case if `HENDELSESTYPE.kode` is the code table's key.
- `FACET_VALUE_TYPE_CONTESTED`: two bindings would mint one bucket type name with different value scalars or nullability.

Each code gets a catalogue row in `graphitron-model.sql` and a guidance fragment under `graphitron-model/src/main/resources/no/sikt/graphitron/model/defects/`.

Mint: `graphitron_field_minted_candidate_rule.sql` mints a third bucket field beside the `VALUE` and `COUNT` roles, for a referencing binding: named the referenced type's name in lower camel case, typed by it, non-null exactly when the value is.

Producer and lift: the minted field is an output occurrence under the bucket, a `CHILD` `LOOKUP` producer like any `@table` child under a record-backed parent. Its keys are stated on `graphitron_occurrence_producer_lift`, not by a new kind or relation: the lift's `read` gains a value, `VALUE`, meaning the key is the value the parent holds at its bucket type's `VALUE` position (the `graphitron_` field fact the mint wrote), neither columns off a row nor a classpath member; `arity` `ONE`; `key_table` / `key_constraint` the target's one-column unique key from the derived relation; `origin` `TARGET`, the value being the target's key. The bucket's values are ones graphitron grouped from rows it selected, so its source basis is `SELECTED`, and a value with no row finds nothing, as a one-hop join would. `docs/architecture/reference/code-generation-triggers.adoc` § Producer gains the sentence for the new read in the same change.

Runtime: nothing new beyond L3. The load is named by the response path, collects the selected buckets' values across the facet, and runs one statement per referenced facet per request, projecting the referenced type's selection; the bucket record exposes its value for the load to read.

Docs, the first-client draft, a section of `asFacet.adoc` (the SDL signature there gains the argument):

> == Facet values that reference a row
>
> When a facet's column is a foreign key into a table a `@table` type exposes, `references:` names that type, and each facet value carries the row its value points at:
>
> ```graphql
> input FilmFacetFilter {
>     language: [Int!] @field(name: "LANGUAGE_ID") @asFacet(references: "Language")
> }
> ```
>
> generates `type LanguageFacetValue { value: Int!  count: Int!  language: Language! }`, so a client selects `facets { language { value count language { name } } }` and needs no separate query for the names. The rows are read in one statement per facet, and only when the field is selected.
>
> The column must belong to exactly one foreign key into the type's table, and the column it maps to there must be unique on its own (the table's primary key, or a one-column unique key), so a value names at most one row. A composite foreign key qualifies when its other columns only narrow it. The field is non-null when the facet value is, and nullable otherwise, the NULL bucket having no row.

## Tests

- **Pipeline**, graphitron-model fact documents: a scenario claiming, for a referencing facet, the binding subtype row, the derived occurrence-grain row (foreign key, target column, target key), the bucket type name at the binding, the minted third field, and the lookup producer's lift row with `read` `VALUE` and `origin` `TARGET`; a plain facet beside it as the near miss keeping `<Scalar>FacetValue`. One defect document per new code, each with its near miss; the composite-key pass case uses a composite foreign key whose target column is unique alone.
- **Execution**, `GraphQLQueryTest`, over `FilmFacetFilter`: `language` with `references: "Language"` returns `language { name }` per bucket with one lookup statement for all buckets; a nullable twin over `ORIGINAL_LANGUAGE_ID` returns a null row for the NULL bucket; a query selecting the facet without the referenced field issues no lookup.

## Open forks

1. **Field nullability.** Recommended: non-null when the value is non-null, since the foreign key guarantees a row exists. If the referenced type's read can be narrowed (a tenant or row condition on its table), a non-null field could fail on a hidden row; the alternative is always nullable. The store can tell which case holds, so the rule could also be per facet.
2. **Field name.** Recommended: the referenced type's name in lower camel case, as the issue sketches; a fixed name (`row`) never collides with `value` / `count` but reads worse. A collision is a defect either way.

## Architect consultation

`principles-architect` was run by the coordinating session on the first draft, where this was phase 2 of R1246. It judged sound: `references:` as a flat scalar with the foreign key inferred, resolution through the existing `CHILD` `LOOKUP` producer and lift, and a subtype over a nullable column; the field name it left to the author. Points concerning this item:

5. *A use-site resolution keyed on the definition: split into an authored subtype carrying only the type name and a derived relation at the facet's occurrence grain, resolving key and target off `graphitron_occurrence_column`, raising the key defects at the `@asFacet` position.* Adopted: the two grains are separate sections of the plan, keyed by `filter_coordinate`.
6. *Give the dependency as the reason for the split: `ConnectionPromoter` still mints value types, a store-only third field goes unwired, and the lookup needs L3.* Adopted: § "Why this waits", `depends-on: [emitters-read-the-store]` with both nodes named in prose, since they are nodes inside R1228 and not items.
7. *State the lift source in model terms: the key is the minted bucket type's `VALUE` position, target origin on the referenced table's unique key; name what `graphitron_occurrence_producer_lift` gains; update `code-generation-triggers.adoc` § Producer; not a new kind or relation.* Adopted: `read` gains `VALUE`. I did not find a basis column on the lift relation itself (basis is on `graphitron_occurrence_source_table`), so the plan states the bucket's basis as `SELECTED` and leaves which relation records a minted-bucket source to the same change's `code-generation-triggers.adoc` update.
8. *State the bucket type name once at the binding grain, referencing-type aware, and have emit readers read it instead of `FacetNaming`.* Adopted, with `ConnectionConstruction.facetsOf` and `EmitPlan` named as the readers to move.
9. *New codes need guidance fragments; `references:` goes on the directive reference page.* Adopted.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvwJDfLVS9pqps8zwbT, 2026-12-10)

Question 1 passes. The goal is clear: a facet value can carry the row its key points at, so a filter dropdown gets its labels in the same query. The plan can be built in this codebase. The occurrence walk already steps through the connection's `facets` field into the bucket type, so a third bucket field gets an output occurrence. `graphitron_occurrence_column` binds input-field occurrences, so the occurrence-grain relation has its source. The R1228 nodes named as dependencies exist and are blocked for the reason the spec gives. Every symbol the plan names exists under that name.

Question 2 fails. The plan does not define how the minted field becomes a lookup child. § "Producer and lift" calls the minted field "a `CHILD` `LOOKUP` producer like any `@table` child under a record-backed parent" and states the lift row it should get. The store derives neither from the facts a bucket can have:

1. **Producer classification.** `graphitron_producer_candidate_rule.sql` classifies a table-bound child of a non-table parent as `LOOKUP` only when the parent type has a `graphitron_type_backing` row with `declared_via` `PRODUCER` or `ACCESSOR`. A backing is a Java class and references `graphql_type`, and the spec itself says the bucket is not a class at capture. As the rules stand, the minted field falls through every arm and gets no producer.
2. **The lift rule and its source.** Every lift rule (`graphitron_occurrence_producer_lift_selected_rule.sql`, `_handed_rule.sql` and `_service_rule.sql`) starts from `graphitron_occurrence_source_table`, which requires a table. The bucket has no table. The plan sets the basis to `SELECTED` but leaves open which relation records it, and names no rule that writes the `read` `VALUE` row.
3. **The position the field fills.** Every non-`CARRIER` row of `graphitron_field_minted_candidate` must name a `graphitron_connection_position`. That catalogue's `CHECK ((field_name IS NULL) = (role = 'FACETS'))` rules out a `BUCKET` position whose field name varies with the referenced type. "A third bucket field beside the `VALUE` and `COUNT` roles" names no position.

The plan needs to say what replaces the record-backed case here. Two shapes would do: a position-keyed arm beside the `COUNT` and `FACETS` arms the candidate rule already has, or a backing of some other kind. It should then name the lift rule that writes the `VALUE` row and the facts that rule reads, and either make the bucket a `graphitron_occurrence_source_table` row or say why the rule does not need one. It should also add the new position to the catalogue, with whatever change the check needs. Without these, the implementer designs the seam this item exists to extend.

