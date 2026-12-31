---
id: R1251
title: "A facet value can carry the row its key references"
status: Spec
bucket: feature
priority: 5
theme: pagination
depends-on: [emitters-read-the-store]
created: 2026-12-10
last-updated: 2026-12-31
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

The plan resolves the row as a child load kept by a lift, keyed on what the parent holds (here the bucket's value) and batched through a DataLoader, the way graphitron re-reads a `@table` child under a parent that holds an object. Two pieces of that are not in the tree yet in a form this can extend without growing what is retiring:

- **The bucket type's third field must be wired.** The records and the registrations of the facets and facet value types are written from the store (`FacetTypesQuery`, `FacetsEmitter`), but a facet value type is rendered there with the two fields every one of them has, `value` and `count`. A field minted in `graphitron_field_minted_candidate_rule.sql` would have no component and no registration until the query reads the facet value type's own fields too. The walk still mints the types beside the store (`ConnectionPromoter`), and R1228's node "`@asFacet` behind an authored connection type" is the first to mint them in the store alone; this item follows it.
- **The load under a generated record needs a store-rendered child load.** The bucket is a generated record, not a class on the classpath at capture, so its child load cannot be described by the reflected lift members the walk's lifts use. R1228's L3, "A batched list or single child is loaded from the store", renders a child load from the store's lift facts alone.

So `depends-on` names R1228, and the two nodes are "`@asFacet` behind an authored connection type" and "L3. A batched list or single child is loaded from the store". Building it on the walk now would mean a third facet path through `ConnectionPromoter` and a reflected lift for a generated class, both on R1228's delete list.

## Implementation

Directive: `directive @asFacet(references: String) on INPUT_FIELD_DEFINITION` in `graphitron-model`'s `directives.graphqls`, its description saying what the argument names.

Store, definition grain (what the author wrote):

- The decode of the argument at capture: `graphitron_ast_facet_entry`, one row per `@asFacet` application that writes `references:`, keyed on the application's own position as `graphitron_ast_connection_entry` is for `@asConnection`, and written beside it by `GraphitronFieldEntries`. It carries the type name as written.
- An authored subtype of `graphitron_facet_binding`, `graphitron_facet_binding_reference`, carrying only the referenced type name. Not a nullable column on the binding: most facets carry none. `graphitron_facet_binding_rule.sql` decides both the binding row and the subtype row, one rule answering whether the application is well formed, so the two cannot disagree; `MacroExpansion` stores the subtype after the binding.
- Well formed means `references:` names an object type carrying `@table`. Macro-expansion runs before the table-types stage and cannot read `graphitron_tabletype`, so the rule asks the document (`graphql_type`, `graphql_directive_application`), as `graphitron_producer_candidate_rule.sql` asks whether a statement lands on a type. A `@table` naming a table the catalog lacks is that directive's own defect. An application failing the check has no binding row, and `FACET_REFERENCE_NOT_A_TABLE_TYPE` is raised at it by `graphitron_macro_expansion_entry_defect_rule.sql`.
- The bucket type name stays a generated column of `graphitron_connection_facet`, stated nowhere else. That relation already copies the binding's columns, and now also copies the subtype's type name into a nullable `referenced_type_name`. `bucket_type_name` becomes `COALESCE(referenced_type_name, value_type_name) || CASE WHEN value_nullable THEN 'FacetValueOrNull' ELSE 'FacetValue' END`, so `<Scalar>FacetValue` stays as it is and a referencing facet's bucket is `<Type>FacetValue`. The mint takes it there, and the emit side reads it off the facets type's own field, whose named type it is (`FacetTypesQuery`, `ConnectionsQuery.byField`).
  - `FacetNaming.facetValueTypeName` has no emit reader. `ConnectionPromoter`'s mint is gone by the time this lands (see above), and the spelling goes with it.

Store, occurrence grain (what it resolves to where it is used): which foreign key and which target key a facet's value resolves through is a use-site fact, since the column a facet groups by is resolved at the use site (`graphitron_facet_binding.column_name`'s comment: the table "is resolved against the catalog at the use site and is not here"). A derived relation, `graphitron_occurrence_facet_reference`, keyed by the facet's filter input occurrence (`graphitron_occurrence_producer_facet.filter_coordinate`), states three things. First, the foreign key from that column's table into the referenced type's table (`graphitron_tabletype`) that has the column among its columns. Second, the column the key maps it to there. Third, the target's unique key consisting of that column alone: its `sql_primary_key`, or a one-column unique key. The occurrence-bindings stage fills it from `graphitron_occurrence_column` (the column the occurrence binds where its path lands), `graphitron_facet_binding_reference` and the catalog's constraints. It is written after `OccurrenceColumns` in `OccurrenceBindings.derive`, the step that writes `graphitron_occurrence_column`, that being the first stage holding the column. The stage's defect rule raises these at the `@asFacet` position, for a filter occurrence of a referencing facet that has no row:

- `FACET_REFERENCE_KEY_UNRESOLVED`: no foreign key containing the column takes it into the type's table, or more than one does; the detail says which. The rule broken is "a facet's column reaches the referenced table through exactly one foreign key containing it". That is a different rule from the route codes. `NO_ROUTE_TO_TARGET` and `ROUTE_AMBIGUOUS` are about a path joining two tables, and any foreign key between the tables satisfies them, while a facet's key must contain the column its values come from. `ROUTE_AMBIGUOUS`'s remedy, naming the foreign key, also has no counterpart here: `references:` names a type, not a key. The guidance fragment says so. An author bound to a column that several keys contain can only drop `references:`.
- `FACET_REFERENCE_KEY_NOT_UNIQUE`: the target column is not unique on its own, so one value could name several rows. A composite foreign key passes when the target column alone is unique and the other columns only narrow it, which is the reporter's `(hendelsestype, har_organisasjon)` case if `HENDELSESTYPE.kode` is the code table's key.

With `FACET_REFERENCE_NOT_A_TABLE_TYPE` that makes three new codes, each with a catalogue row in `graphitron-model.sql` and a guidance fragment under `graphitron-model/src/main/resources/no/sikt/graphitron/model/defects/`. Two bindings that would mint one bucket type differently need no code of their own. One example is two facets naming `Language` over an `Int` and a `String` column. Another is a referenced type whose lower-camel name is `value` or `count`. Both are two disagreeing `graphitron_field_minted_candidate` rows at one coordinate, so `graphitron_minted_conflict` already holds the coordinate and raises `MINTED_NAME_CONTESTED`.

Mint: a referencing binding's bucket gains a third field. It is named the referenced type's name in lower camel case, typed by it, and non-null exactly when the value is. Every minted field fills a `graphitron_connection_position`, so the catalogue gains `REFERENCE`, of role `BUCKET`, `GRAPHITRON` requirement, and no fixed field name, its field being named by the type it carries. The catalogue's `CHECK ((field_name IS NULL) = (role = 'FACETS'))` becomes "no fixed field name exactly at `FACET` and `REFERENCE`": the two positions whose field is named by what it carries. `graphitron_field_minted_candidate_rule.sql` gains the arm, beside the `VALUE` and `COUNT` ones, reading `graphitron_connection_facet.referenced_type_name`.

Position: `graphitron_field_position_rule.sql` states positions for a connection's, its edge's and its page info's fields only, so no bucket field has a row there today. It gains a bucket arm: each surviving minted bucket field's position, read off its `graphitron_field_minted_candidate` row (arm `BUCKET`) joined to `graphitron_field`, so a contested coordinate states none. That adds `VALUE` and `COUNT` rows beside `REFERENCE`. The relation's three readers never meet a bucket row: the macro-expansion defect rule and the producer candidate rule match positions by name, and none of them names a bucket position, and `ConnectionsQuery.read` reads only the rows of connection and edge types.

Producer: the field's key is what its parent bucket holds, not values a caller supplies, so it is a child `SELECT` kept by a lift. It is not a `LOOKUP`: by `code-generation-triggers.adoc` a `LOOKUP` is keyed by the values the caller supplies. And R1228's node L8, "A lookup is a plural identifying field", strips the `LOOKUP` arms that cover parent-keyed re-reads today. The store's record-backed arm could not classify the field in any case: in `graphitron_producer_candidate_rule.sql` that arm needs a `graphitron_type_backing` class for the parent type, and the bucket, a generated record absent at capture, has none.
- The rule gains an arm beside its `COUNT` and `FACETS` ones, both of which classify by the position a field fills: a field filling `REFERENCE` is a `SELECT`. This adds to the field-grain producer family, which R1228's L12 marks deprecated. Nothing classifies at the occurrence grain yet, so this is the smallest change, and the arm moves to the occurrence grain whenever `COUNT` and `FACETS` do.
- `graphitron_occurrence_producer_rule.sql` then states each occurrence of the field a `CHILD` `SELECT`, and `graphitron_occurrence_producer_result_rule.sql` its result a `SINGLE_RECORD` of the referenced type, both unchanged. The step rule already walks a connection's `facets` field into its bucket types, so the field has an occurrence under each facet that surfaces it.

Source: the bucket's fields get a source of a third kind. `code-generation-triggers.adoc` § Source says an occurrence's source is what its values come from, and today no rule gives anything under a connection's `facets` field one: `nestedCopy` does not copy past a connection field. A bucket's values are grouped column values, not rows, so the source is neither `TABLE` nor `OBJECT`.
- `graphitron_occurrence_source.kind` gains `FACET`, and `graphitron_occurrence_source_facet` names the facet: the faceted producer's coordinate and the facet name. It has a foreign key to `graphitron_occurrence_producer_facet`, which the occurrence-producers stage writes upstream of every source claim.
- The claim follows the shape the other kinds have: a claim kind `FACET` with a precedence row, a claim subtype `graphitron_occurrence_source_claim_facet`, and a rule `graphitron_occurrence_source_claim_facet_rule.sql` in occurrence-source-claims. The rule claims, for each field occurrence whose parent is a bucket occurrence, the facet its grandparent producer surfaces under that bucket's name. This is the one place the occurrence chain is walked; every later rule reads the stored source.
- `value` and `count` get the source too. The readers of `graphitron_occurrence_source` are audited in the same change, so a `FACET` row reaches none that takes it for a table or an object: in occurrence-depths the reader, table, object and claim rules; in occurrence-depth-defects the result-shape defect rule; the three lift rules; `OccurrenceSources`; and the language server's `FieldInformation`, `TypeInformation` and `InlayFacts`.
- `code-generation-triggers.adoc` § Source gains the kind in the same change.

Lift: the keys are stated on `graphitron_occurrence_producer_lift`, not by a new kind or relation. Its `read` check gains `VALUE`, meaning the key is the source's value: what the bucket holds at its `VALUE` position, neither columns off a row nor a classpath member.
- A fifth rule, `graphitron_occurrence_producer_lift_value_rule.sql`, joins the four that `OccurrenceLifts.write` fills the relation from. It reads the `CHILD` `SELECT` producer whose source is a `FACET`, its `graphitron_occurrence_producer_facet` row, and the `graphitron_occurrence_facet_reference` its `filter_coordinate` keys.
- It writes `read` `VALUE` and `arity` `ONE`. `key_*` is the reference's target unique key. `origin` is `TARGET`, the value being the target's key. `start_*` is null, the query starting at the key's own table.
- Where the read came from is held the way `ACCESSOR`'s is: by a subtype pinned to its `read` through the lift's `UNIQUE (graph_name, coordinate, read)`. That subtype is `graphitron_occurrence_producer_lift_value`, with a foreign key to the `graphitron_occurrence_facet_reference` row, so the lift goes when the reference does, and L3 reads its way back to the facet from the store. `OccurrenceLifts.write` stages it right after the lift, as it stages the accessor.
- The selected, handed, member and service lift rules all start from a `TABLE` source or a class member, so none of them writes for this producer, and the lift's primary key holds it to one row. A value with no row finds nothing, as a one-hop join would.

Order: `OccurrenceLifts.write` moves from second place in `OccurrenceBindings.derive` to after `graphitron_occurrence_facet_reference` is written, and `OccurrenceBindings`' class javadoc, which narrates the order, follows. None of the writers it moves past reads a lift. Those writers are node ids, foreign node ids, carried columns, landing key columns and columns. The lift's readers in this stage are the condition-parent-keys rules, which `OccurrenceConditions` writes later, and the later stages. `OccurrenceNestings` stays first. `code-generation-triggers.adoc` § Producer gains the case in the same change: a table-bound field on a facet bucket, keyed on the bucket's value.

Readers of a `VALUE` lift: `development-principles.adoc` asks that every reader of a relaxed shape be audited in the same commit. Each reader below either handles `VALUE` or provably never meets it:
- in occurrence-depth-defects, `graphitron_occurrence_depth_entry_defect_rule.sql` (`MANY_KEYS_INTO_ONE` reads every lift);
- `outbox/graphitron_outbox_key_rule.sql`;
- the condition-parent-keys rules (`graphitron_occurrence_condition_parent_keys_rule.sql`, its pair defect rule, `graphitron_condition_parent_keys_fill_rule.sql`);
- in occurrence-depth-defects, `graphitron_occurrence_routine_write_entry_defect_rule.sql`, which reads only `COLUMNS` lifts, and `graphitron_occurrence_result_shape_entry_defect_rule.sql`, which reads lifts only under a `SERVICE` producer or on a `CONNECTION` result, neither of which a `VALUE` lift is.

The emitters need nothing. `FrameQuery.read` selects only `SERVICE` and `ROOT` producers, and `ProjectionQuery.liftColumns`, `ConditionQuery` and `RoutineWriteQuery` already filter on `COLUMNS`.

Connection and refusals: the load runs on its parent producer's connection, inherited as `code-generation-triggers.adoc` § Producer has a child do when no tenant fact says otherwise. A routed faceted connection's references are therefore read on the tenant its page was read on, which L3 names in the load. The route and depth refusals join `graphql_ast_field_definition_entry`, and a minted field has no row there, so they pass it over in silence. The fact document claims that none of them fires for the field, and the item adds no refusal in their place: a reference that cannot be keyed is refused at the `@asFacet` position by the codes above.

Runtime: the load is L3's. It is named by the response path, collects the selected buckets' distinct non-null values across the facet, and runs one statement per referenced facet per request, projecting the referenced type's selection. What this item adds is L3's `VALUE` branch, which takes the key from the bucket record's `value()` component: the per-bucket record that `ConnectionConstruction.facetsFrom` builds, nested in the `Facets` helper.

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

- **Pipeline**, graphitron-model fact documents. A scenario claims, for a referencing facet:
  - the decode row and the binding subtype row;
  - `graphitron_connection_facet`'s `referenced_type_name` and its generated `<Type>FacetValue` bucket name;
  - the derived occurrence-grain row (foreign key, target column, target key) and the minted third field;
  - its `REFERENCE` row in `graphitron_field_position`, its `SELECT` producer candidate, and the `FACET` source rows of the bucket's three fields;
  - the lift row with `read` `VALUE` and `origin` `TARGET`, and its `graphitron_occurrence_producer_lift_value` row;
  - that no route or depth refusal fires for the field.

  A plain facet beside it is the near miss, keeping `<Scalar>FacetValue` and having no `REFERENCE` position. There is one defect document per new code, each with its near miss. `FACET_REFERENCE_KEY_UNRESOLVED`'s covers both the none and the several case, and the composite-key pass case uses a composite foreign key whose target column is unique alone. One more defect document claims `MINTED_NAME_CONTESTED` for two facets naming `Language` over an `Int` and a `String` column.
- **Unit**, the `VALUE` branch of the emitted load: compile the loader from a fact document's rows and call it with distinct, repeated and null bucket values, so each distinct non-null value is asked for once and a null value asks for nothing (`testing.adoc` § "Unit tier").
- **Execution**, `GraphQLQueryTest`, over `FilmFacetFilter`: `language` with `references: "Language"` returns `language { name }` per bucket with one lookup statement for all buckets; a nullable twin over `ORIGINAL_LANGUAGE_ID` returns a null row for the NULL bucket; a query selecting the facet without the referenced field issues no lookup.

## Open forks

1. **Field nullability.** Recommended: non-null when the value is non-null, since the foreign key guarantees a row exists. If the referenced type's read can be narrowed (a tenant or row condition on its table), a non-null field could fail on a hidden row; the alternative is always nullable. The store can tell which case holds, so the rule could also be per facet.
2. **Field name.** Recommended: the referenced type's name in lower camel case, as the issue sketches; a fixed name (`row`) never collides with `value` / `count` but reads worse. A collision is `MINTED_NAME_CONTESTED` either way.

## Architect consultation

`principles-architect` was run by the coordinating session on the first draft, where this was phase 2 of R1246. It judged sound: `references:` as a flat scalar with the foreign key inferred, resolution through the existing `CHILD` `LOOKUP` producer and lift, and a subtype over a nullable column; the field name it left to the author. Points concerning this item:

5. *A use-site resolution keyed on the definition: split into an authored subtype carrying only the type name and a derived relation at the facet's occurrence grain, resolving key and target off `graphitron_occurrence_column`, raising the key defects at the `@asFacet` position.* Adopted: the two grains are separate sections of the plan, keyed by `filter_coordinate`.
6. *Give the dependency as the reason for the split: `ConnectionPromoter` still mints value types, a store-only third field goes unwired, and the lookup needs L3.* Adopted: § "Why this waits", `depends-on: [emitters-read-the-store]` with both nodes named in prose, since they are nodes inside R1228 and not items.
7. *State the lift source in model terms: the key is the minted bucket type's `VALUE` position, target origin on the referenced table's unique key; name what `graphitron_occurrence_producer_lift` gains; update `code-generation-triggers.adoc` § Producer; not a new kind or relation.* Adopted: `read` gains `VALUE`, written by a lift rule of its own that reads no source table, the bucket having none (§ "Lift").
8. *State the bucket type name once at the binding grain, referencing-type aware, and have emit readers read it instead of `FacetNaming`.* Adopted, with `ConnectionConstruction.facetsOf` and `EmitPlan` named as the readers to move.
9. *New codes need guidance fragments; `references:` goes on the directive reference page.* Adopted.

Second consultation, on the plan revised for round 1's findings. It was run by this item's author session. In order of leverage:

1. *Make the position-keyed arm a `SELECT`, not a `LOOKUP`: the key is what the parent holds, which makes it a lift, and L8 strips the `LOOKUP` arms that cover parent-keyed re-reads.* Adopted (§ "Producer").
2. *Store the bucket-to-facet link rather than walk the occurrence chain in the lift rule: give the bucket's fields a source of a third kind, beside `TABLE` and `OBJECT`, referencing `graphitron_occurrence_producer_facet`.* Adopted (§ "Source"). The lighter fallback, extending `graphitron_occurrence_producer_facet` with the bucket occurrence, was not taken: it would leave the bucket without a source, which every source-keyed rule reads.
3. *Hold a `VALUE` lift's provenance in a subtype pinned to its `read`, as `ACCESSOR` does, with a foreign key to the reference row.* Adopted (§ "Lift").
4. *Moving `OccurrenceLifts.write` later is sound; only `OccurrenceBindings`' javadoc narrates the order.* Adopted (§ "Order").
5. *`NO_KEY` and `SEVERAL_KEYS` sit beside `NO_ROUTE_TO_TARGET` and `ROUTE_AMBIGUOUS`; a code names a rule, not a place it breaks; say why this rule differs, and what the remedy for several keys is.* Adopted: the two became `FACET_REFERENCE_KEY_UNRESOLVED`. The plan says why it is not a route code, and that dropping `references:` is the only remedy for several keys.
6. *The emitters named as `VALUE` readers never meet a child lift or already filter on `COLUMNS`; the readers to audit are the model-side ones.* Adopted (§ "Readers of a `VALUE` lift").
7. *State which connection the load runs on, and that the route and depth refusals skip a minted field.* Adopted (§ "Connection and refusals").
8. *Keep `bucket_type_name` generated: carry the referenced type name onto `graphitron_connection_facet` and generate the name there; one rule decides both the binding and its subtype.* Adopted. This supersedes first-consultation point 8's binding-grain name: the name is still stated once, as a generated column, and the emit side reads it there.
9. *The `VALUE` branch is emitted code and owes a unit-tier test.* Adopted (§ Tests).

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5UvwJDfLVS9pqps8zwbT, 2026-12-10)

Question 1 passes. The goal is clear: a facet value can carry the row its key points at, so a filter dropdown gets its labels in the same query. The plan can be built in this codebase. The occurrence walk already steps through the connection's `facets` field into the bucket type, so a third bucket field gets an output occurrence. `graphitron_occurrence_column` binds input-field occurrences, so the occurrence-grain relation has its source. The R1228 nodes named as dependencies exist and are blocked for the reason the spec gives. Every symbol the plan names exists under that name.

Question 2 fails. The plan does not define how the minted field becomes a lookup child. § "Producer and lift" calls the minted field "a `CHILD` `LOOKUP` producer like any `@table` child under a record-backed parent" and states the lift row it should get. The store derives neither from the facts a bucket can have:

1. **Producer classification.** `graphitron_producer_candidate_rule.sql` classifies a table-bound child of a non-table parent as `LOOKUP` only when the parent type has a `graphitron_type_backing` row with `declared_via` `PRODUCER` or `ACCESSOR`. A backing is a Java class and references `graphql_type`, and the spec itself says the bucket is not a class at capture. As the rules stand, the minted field falls through every arm and gets no producer.
2. **The lift rule and its source.** Every lift rule (`graphitron_occurrence_producer_lift_selected_rule.sql`, `_handed_rule.sql` and `_service_rule.sql`) starts from `graphitron_occurrence_source_table`, which requires a table. The bucket has no table. The plan sets the basis to `SELECTED` but leaves open which relation records it, and names no rule that writes the `read` `VALUE` row.
3. **The position the field fills.** Every non-`CARRIER` row of `graphitron_field_minted_candidate` must name a `graphitron_connection_position`. That catalogue's `CHECK ((field_name IS NULL) = (role = 'FACETS'))` rules out a `BUCKET` position whose field name varies with the referenced type. "A third bucket field beside the `VALUE` and `COUNT` roles" names no position.

Author response (session_01FY5UvwJDfLVS9pqps8zwbT, 2026-12-10), one note per finding:

1. § Implementation, "Producer": an arm beside `COUNT` and `FACETS` in `graphitron_producer_candidate_rule.sql` classifies a field filling the new `REFERENCE` position. It needs no backing, and it is a `SELECT`, not a `LOOKUP`: its key is what the parent holds, which makes it a lift (second architect consultation, point 1).
2. § "Source" and § "Lift". The bucket's fields get a source of a third kind, `FACET`, which names the facet through `graphitron_occurrence_producer_facet`. It is not a `graphitron_occurrence_source_table` row, and the `SELECTED` basis sentence is gone. A fifth lift rule, `graphitron_occurrence_producer_lift_value_rule.sql`, writes the `VALUE` row from that source and the facet's occurrence-grain reference. `graphitron_occurrence_producer_lift_value` records where it came from. `OccurrenceLifts.write` moves after `OccurrenceColumns`, because the new rule reads what that writes; none of the writers it moves past reads a lift.
3. § "Mint" and § "Position": `REFERENCE` joins the catalogue, and the check becomes "no fixed field name exactly at `FACET` and `REFERENCE`". `graphitron_field_position_rule.sql` gains a bucket arm stating the minted bucket fields' positions.

Checking these brought in further changes:
- `FACET_REFERENCE_NOT_A_TABLE_TYPE` moves to macro-expansion, read from the document, because that stage runs before table-types.
- `FACET_VALUE_TYPE_CONTESTED` is dropped: two bindings disagreeing about a bucket's mint already give a `graphitron_minted_conflict` row and `MINTED_NAME_CONTESTED`.
- The no-key and several-keys codes merge into `FACET_REFERENCE_KEY_UNRESOLVED`.
- The bucket name stays generated, now on `graphitron_connection_facet`.
- The readers to audit for a `VALUE` lift are the model-side ones.

## Pulled back to Spec, 2026-12-31

Was Ready; pulled back because the plan no longer matches the tree (Alf, 2026-12-31: "we should pull all stale ready items back to spec at least"). Found by reading the plan against the code, not by running anything. The goal stands. What a revision has to answer before a new sign-off:

Its lift, its order and its tests are built on `graphitron_occurrence_producer_lift`, which was split into `graphitron_occurrence_source_key` and `graphitron_occurrence_lift`, with the rule files renamed to match. The value read goes on the source key and the lift states its start; the section's readers have to be audited again. It also cannot be taken while R1228's "`@asFacet` behind an authored connection type" and L3 are open.
