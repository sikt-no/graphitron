---
id: R1266
title: "An @error type carries a localized, user-facing name that clients and @outbox(on: ERROR) can read"
status: In Progress
bucket: feature
priority: 5
theme: error-channel
depends-on: []
created: 2026-12-14
last-updated: 2026-12-15
---

# An @error type carries a localized, user-facing name that clients and @outbox(on: ERROR) can read

## Goal

A schema author gives each `@error` type a user-facing name for that kind of error, in as many languages as the author's schema declares, and Graphitron serves it as an ordinary field of the error, separate from `message`, which keeps describing the concrete failure. A client that logs or shows which kind of error happened (an audit log, a case history) reads the name from the subgraph that owns the error type, instead of hard-coding it or keeping a lookup table that drifts whenever a subgraph adds a type. An `@outbox(on: ERROR)` message (a failure event written to the transactional outbox) carries the name, so the receiving log stores it as it was when the user hit the error and needs no knowledge of other subgraphs' error types. Origin: [issue 601](https://github.com/sikt-no/graphitron/issues/601).

The author declares the name's shape as a type of their own and fills it with text written in the schema. `@construct` already builds a field's object from named slots; a slot can now be filled with a quoted text as well as with a column:

```graphql
type Feilnavn {
  nb: String!
  nn: String!
  en: String!
}

type SoknadsmangelFinnesIkkeFeil implements Error
  @error(handlers: [{handler: GENERIC, className: "no.example.SoknadsmangelFinnesIkkeException"}]) {
  path: [String!]!
  message: String!
  navn: Feilnavn! @construct(argMapping: """
    nb: "Mangelen finnes ikke",
    nn: "Mangelen finst ikkje",
    en: "The deficiency does not exist"
  """)
}

type Mutation {
  slettSoknadsmangel(id: ID!): SlettSoknadsmangelPayload
    @service(service: {className: "no.example.SoknadsmangelService"})
    @outbox(on: ERROR, event: "SoknadsmangelSlettingFeilet",
            argMapping: "feiltype: $error.__typename, feilnavn: $error.navn, melding: $error.message")
}
```

The type, its texts and the error type are the issue's own; the handler's class and the mutation are illustrative. A client selecting `errors { ... on SoknadsmangelFinnesIkkeFeil { navn { nb } } }` (or `... on Error`, once the shared interface declares `navn`) reads `"Mangelen finnes ikke"`, and the outbox message's payload is `{"feiltype": "SoknadsmangelFinnesIkkeFeil", "feilnavn": {"nb": "Mangelen finnes ikke", "nn": "Mangelen finst ikkje", "en": "The deficiency does not exist"}, "melding": "..."}`. A subgraph that adds a language adds a field to `Feilnavn` and a text to each construct, and the outbox mapping does not change.

Graphitron gains no idea of a language. The languages are the fields of the author's type, so nb, nn and en are this schema's choice, not a vocabulary in Graphitron's directives. Choosing one language per request from the client's preferences is a separate item (R1096, `@localized`), which can later read the same texts.

## Design

Three changes, each an extension of a mechanism already in the tree.

**A quoted text is a value an `argMapping` entry can name.** An entry's right-hand side today is a path, possibly behind a sigil (`$result`, `$error`, ...). It may now also be a JSON string literal, `"..."` with JSON's escapes, as Apollo Connectors' `JSONSelection` writes a literal. Only string literals arrive here; numbers, booleans and `null` wait for R1201's `JSONSelection` parser. A literal can hold commas and dots, so the reader stops splitting a mapping on every comma and every dot: commas and dots inside a literal belong to it. The literal is accepted only where a site says what it means, and in this item only `@construct` does. At every other site (`@service`, `@routine`, `@condition`, `@outbox`'s own `argMapping`, the plugin's `<outbox><payload>` block) it is refused with the new `LITERAL_SITE_UNSUPPORTED`, in the shape of `CONTEXT_SITE_UNSUPPORTED`. A literal at `@outbox` (`version: "2"`) is an obvious later use. It is left out because nothing here needs it.

**A `@construct` whose every slot is a literal builds a constant, and a field of an `@error` type may carry one.** (A *slot* is the value a constructed type's field reads, named by the field.) Such a construct reads nothing from its parent, so it needs no table row. Today a field of an `@error` type must be a scalar or an enum read from the matched exception through a getter. It may now also be an object field carrying a `@construct` whose slots are all literals, and its value is the same for every error of the type. A slot a literal fills must be read by a plain `String` field. A literal for a slot a foreign `@nodeId` or a non-`String` field reads is refused as `ARGMAPPING_SOURCE_MISFIT`, at the mapping. The two refusals that already exist still apply:

- `CONSTRUCT_SOURCE_UNSUPPORTED` refuses a slot filled by a path on an `@error` type, whose parent is an exception rather than a row. It no longer refuses a construct with no path-filled slot.
- `LITERAL_SITE_UNSUPPORTED` refuses a literal in a construct on any other parent.

An all-literal construct is parent-independent, so lifting that second refusal is cheap. It waits for a use, since under a table parent the construct's fetcher is wired through the projection emitter, and that path would need its own tests.

**`$error` reads one field deeper, and may end on a constructed object.** An `@outbox(on: ERROR)` path `$error.<field>` today names one scalar field every `@error` type of the errors field declares with one type. It may now also:

- end on a field whose type a `@construct` builds on every such error type, yielding a JSON object with one key per field of the constructed type, each the value that field returns;
- go one step further, to a `String` field of that type (`$error.navn.nb`), yielding the text.

A constructed type holds only scalar and foreign-id fields, so the path is at most two steps long. The rule that every error type declares the first field with one type is unchanged. It already answers the issue's "missing name" question: an error type without `navn` makes `$error.navn` a build error (`ARGMAPPING_SOURCE_MISFIT`) on every outbox that reads it. Without an outbox, a type without the field just lacks it, as with any other field.

## User documentation (first-client check)

`construct.adoc` gains a section, after "The mapping":

> **A text as a slot's value.** A right-hand side may be a text in double quotes, written as in JSON (`\"` for a quote, `\\` for a backslash). It fills the slot with that text under every parent, so a construct whose slots are all texts builds the same object wherever it is read. Write the mapping as a block string (`"""`) so the quotes need no escaping. A text fills only a slot a `String` field reads.
>
> A construct of texts is how an `@error` type carries something that is the same for every error of the type, such as a name for the kind of error in each of your languages; see xref:error.adoc#constant-fields[Fields that are the same for every error]. A text is not yet accepted in a construct under any other parent (`LITERAL_SITE_UNSUPPORTED`).

The opening sentence of `construct.adoc` § "Where the parent's row comes from", "A construct is built from a table row", becomes "A construct whose slots name columns is built from a table row". The rest of that section holds for such a construct as written.

`construct.adoc` § "One type under several parents" opens "Every column filling one slot has the same Java type". A text now takes part in that rule, so the sentence becomes "Every value filling one slot has the same Java type: a column's, after any converter it carries, or `String` for a text", and the refusal it describes covers a slot a text fills under one parent and a non-`String` column under another. The `NESTING_SLOT_TYPES_DIFFER` entry in the defects reference gains the same case.

`error.adoc` § "Extra fields" gains a subsection after the `@nodeId` one, and its opening sentence changes from "Each extra field is read from the matched exception" to "An extra field is read from the matched exception, unless it is built by a `@construct` of texts":

> **Fields that are the same for every error** (`#constant-fields`). An extra field whose value does not depend on the failure, such as a user-facing name for the kind of error, is an object field carrying a xref:construct.adoc[`@construct`] whose slots are all texts. [The `Feilnavn` example from the Goal.] A client reads it like any other field, and an `@outbox(on: ERROR)` message can carry it through `$error.navn` (the whole object) or `$error.navn.nb` (one text). Declare the field on every error type the errors field can hold, ideally through the interface they share, or an outbox reading it is refused.

`outbox.adoc`'s `$error` row gains, after "a field of it": "or, where that field's type is built by a `@construct` on every error type, the whole object, one key per field of the type, or one `String` field of it, `$error.navn.nb`".

These read simply, and the user needs no new directive and no new idea: a text is one more thing a mapping can name. That is the evidence that the design holds.

## Implementation

- **The `argMapping` reader.** `ArgMappingSigil.scan` and `ArgMappingSigil.entries` split on a comma outside a literal, not on every comma. `ArgMappingSigil.Binding` gains `Literal(String value)`, the unescaped text, lifted before `GraphQLSelectionParser.parseEntries` the way the `$` sigils are. An unterminated literal or a bad escape is `ARGMAPPING_UNPARSEABLE`. The LSP's `ArgMapping`, which slices the text on commas on its own, gets the same quote-awareness so a literal does not break hover or completion. `ArgMappingSigilTest` pins:
  - a comma and a dot inside a literal;
  - each JSON escape;
  - an unterminated literal;
  - a block-string mapping across lines.
- **Capture.** A literal entry is still a row of `graphitron_ast_argmapping_pair_entry`, with `bound_to` the right-hand side as written, quotes included. Its text lands in a new subtype, `graphitron_ast_argmapping_literal_entry`, keyed on the pair entry's key, with `value` the unescaped text and an `ON DELETE CASCADE` foreign key to the pair entry, so the sweep that removes the entry removes the text. Grain: "one literal right-hand side of an argMapping entry as one document wrote it: at this position in this mapping, this parameter is bound to this text." Its owner is the writer of `graphitron_ast_argmapping_pair_entry`, declared in `meta_relation`. It is a subtype, not a nullable `value` column, because a literal's key shape differs from a path's (`fact-model.adoc` § "Entry facts are what the author said").
- **The anchored pair.** `graphitron_argmapping_pair.context` gains a `LITERAL` arm when `bound_to` starts with `"`, ahead of the bare-name arms. Every rule that resolves a path keys on `ROW`, `ARGUMENT` or a sigil's context, so it skips a literal without change. The implementer confirms this by checking `path_head`'s readers. The generated path columns are meaningless on a literal row. `LITERAL_SITE_UNSUPPORTED` is an arm of the `argmapping-pairs` stage's `graphitron_argmapping_pair_entry_defect_pair_rule.sql`, beside `CONTEXT_SITE_UNSUPPORTED`. It covers `context = 'LITERAL'` pairs whose `directive_name` is not `construct`, or whose construct is on a field of a type no `error` directive application is on. It is entered in the diagnostics glossary.
- **The construct.**
  - `graphitron_construct_slot` already links a slot to the pair filling it, so which pair fills which slot needs no new relation.
  - **The Java type a field fills a slot with is stored once, in a new `graphitron_field_slot_fill_type`.** Today `graphitron_construct_component_rule.sql` and the `NESTING_SLOT_TYPES_DIFFER` rule (`graphitron_occurrence_nesting_slot_entry_defect_rule.sql`) each type a slot by the same chain, `graphitron_occurrence_nesting`, its child occurrences, `graphitron_occurrence_slot_fill_column` and `sql_column.binding_type`, the defect rule twice. A literal fills no column, so it reaches neither, and a type only literals fill would have no components. A literal cannot join that chain at its grain either: a construct field on an `@error` type has an occurrence but no `graphitron_path` (its parent has no table for `Paths` to start from), so it is no `graphitron_occurrence_nesting` row, and the per-occurrence `graphitron_occurrence_slot_fill` cannot hold its fills without restating a definition fact once per occurrence. The new relation is the fact both rules build on, with one arm per source:
    - Grain: "one Java type a field fills one slot of the type it returns with: at this field, the slot this element reads at this position is filled with a value of this Java type." Key `(graph_name, coordinate, element_coordinate, position, java_type)`, `coordinate` the nesting or construct field, foreign keys to `graphitron_element_slot` and to the field, both `ON DELETE CASCADE`. `kind`, `COLUMN` or `LITERAL`, says which source answered and is marked as the column identifying the subtype; neither source adds columns, so there are no subtype tables.
    - The `COLUMN` rows are today's chain, `SELECT DISTINCT` to the nesting field's coordinate, written by `occurrence-bindings` in `OccurrenceSlotFills` after `graphitron_occurrence_slot_fill_column`.
    - The `LITERAL` rows are `graphitron_construct_slot` joined to its pair where the context is `LITERAL`, `java_type` `java.lang.String`, written by `binding-claims` beside `graphitron_construct_slot`. Each writer prunes its own kind, as `OccurrenceSlotFills` already prunes `COLUMN` fills, and the relation's `meta_stage` write rows are split by `kind`, as `graphitron_occurrence_binding`'s are. Both stages already declare the reads they need (`binding-claims` reads `argmapping-pairs`; `occurrence-values` reads both writers), so no stage edge is added.
    - The relation gets its `meta_relation` row and its registration in `RelationRegistrationGateTest`.
  - `graphitron_construct_component_rule.sql` reads the new relation joined to `graphitron_element_slot` and `graphitron_field`, grouped by type and slot spelling with `HAVING COUNT(DISTINCT java_type) = 1`. Its `meta_relation` rationale changes from "decided once, from the fills of every nesting occurrence of the type" to "from every fill of the type's slots: a column under a nesting occurrence, or a text a construct writes", and its `java_type` column comment gains the text case.
  - `NESTING_SLOT_TYPES_DIFFER` reads the same relation against itself for a disagreeing row of the same type and spelling, reported at the field of `coordinate`. A slot filled by a literal in one construct and by an `Int` column in another is refused at both fields, the construct field on the `@error` type and the nesting field on the `@table` type. Its population is unchanged otherwise: every nesting type, not only constructed ones.
  - `CONSTRUCT_SOURCE_UNSUPPORTED`'s rule judges only constructs with a path-filled slot.
  - The `ARGMAPPING_SOURCE_MISFIT` arm for a literal names a slot read by anything but a plain `String` field.
- **The `@error` field.**
  - `GraphitronSchemaBuilder` fills a new `BuildContext.constructFields`, the coordinates of the construct fields (`ConstructEmission.constructs()`'s keys), beside `constructOwned`, which holds the fields *of* the types constructs build. `FieldBuilder.classifyChildFieldOnErrorType` returns a `StoreOwnedField` for a field in `constructFields`. Its refusal of any other object field keeps its place, and its message now names `@construct`.
  - `GraphitronSchema.errorFieldReads` folds over `RecordReadField` leaves, so it never sees the field, and `ErrorFieldRead` gains no arm.
  - `ERROR_FIELD_UNREADABLE`'s rule in `graphitron_code_reference_entry_defect_rule.sql` skips a field carrying a `construct` directive application, beside its `nodeId` exclusion, in the same form. Its stage, `code-references`, runs before `binding-claims` and declares no read of it, so it cannot skip by claim kind; the `@nodeId` exclusion stays as it is.
- **Emission.**
  - `ConstructEmission` gains `constantOf(coordinate)`: for a construct field all of whose slot pairs have context `LITERAL`, the texts in the record's component order (`graphitron_construct_component.position`, through the slot's spelling), read at the definition's grain off `graphitron_construct_slot`, the pair and `graphitron_ast_argmapping_literal_entry`; empty for any other.
  - `ProjectionFlip.requireEveryConstructEmitted` skips a constant construct when it checks that a construct field's declaring type has a projection unit. Nothing is selected for it, so no parent query has to be emitted. `ProjectionFlip.constructRecords` already renders a record for every type `ConstructEmission.types()` holds, so the record exists however the type is reached.
  - `ErrorTypeFetcherClassGenerator.generateFor` takes the type's constant constructs beside its `ErrorFieldRead`s. For each it emits a `static final` instance of the construct's record built from the texts, a read `<field>Of(Object source, DataFetchingEnvironment env)` (`readMethodName`) returning it, and a fetcher `<field>(DataFetchingEnvironment env)` delegating to the read. That is the pair `encodedFieldMethod` / `encodedFieldReadMethod` already makes for an encoded field. `TypeFetcherGenerator` and `GraphitronSchemaClassGenerator` read the constant constructs from `ConstructEmission` and pass them to `generateFor` and to `buildErrorTypeFieldFetchers`, which registers `<ErrorType>Fetchers::<field>` for each.
  - The constructed type. When only constant constructs on `@error` types reach a type, no `NestingField` embeds it, so `GraphitronSchemaBuilder.registerNestingTypesIn` leaves it out of `schema.types()`. It is wired the way a payload type is that only a query root routine read returns, a type the classified model also leaves out:
    - `FetcherOwnership` gains `constructFields()`: each type `ConstructEmission.types()` holds, with its fields.
    - `SchemaShapePlanner.produce` and `FetchersPlanner.produce` add a schema-shape row (`OBJECT`, registering fetchers) and a fetchers row for each such type that has no row yet, using the dedup they already apply to `payloadFields()`.
    - `TypeFetcherGenerator`, at the arm where an unclassified row has no reach wiring (a throw today), renders the class from `ProjectionEmitter.componentFetcher`, one per field `ConstructEmission.Type.fields()` reads.
    - `FetcherRegistrationsEmitter` registers `<Type>Fetchers::<field>` for each such field, in the shape of `payloadBody`.

    A type a nesting field also reaches keeps today's path, which renders the same `componentFetcher`s off the same record. So a type built from texts here and from rows elsewhere is one record and one set of fetchers.
- **Outbox.**
  - The `$error` arm of `graphitron_outbox_key_rule.sql` admits a two-segment `source_path` whose head is a field every member declares with one type, carrying a `CONSTRUCT` claim on every member, and whose tail is a `String` field of that type. It reads `graphitron_binding_claim`, so the `outbox` stage (50) declares a read of `binding-claims` (24), which runs before it.
  - It also admits a one-segment path ending on such a field.
  - The misfit rule in `graphitron_outbox_entry_defect_pair_rule.sql` keeps refusing everything else, its detail naming the deeper reading.
  - `OutboxEmitter.errorLeaf` splits the leaf's path at its first dot. Its per-type `switch` reads the head through `ErrorReads.fieldRead`, which names the `<field>Of` read above, so the outbox reads the very constant the field's fetcher returns. For the whole object it builds a JSON object of the record's components keyed by the type's field names, as `ConstructEmission.Type.fields()` maps them (a constructed type's field may read a slot of another name). For one field it reads that component. A constant construct's type holds only `String` fields, since a literal fills only a slot a plain `String` field reads, so every value is a JSON string.
- **Relation to the store migration.** The construct side is already store-read (`ConstructEmission`). The `@error` side's field wiring is still the walk's until the "Each field's wiring is stated" node of R1228 (`emitters-read-the-store`) lands. This item adds no arm to `ErrorFieldRead`. Its touches on the walk are the `StoreOwnedField` return above, the shape that node keeps, and `BuildContext.constructFields`, a store fact handed to the walk as `constructOwned` already is.

### As built: where the implementation departs from the plan

- **No `Binding.Literal`.** The take-up consultation advised against a binding arm no reader consumes. `ArgMappingSigil.scan` refuses a literal outright with `LITERAL_SITE_UNSUPPORTED`'s message. `entries` lifts it verbatim, as it lifts a sigil, and `Entry.literal()` gives the unescaped text. The splitter is `ArgMappingSigil.spans`, which the LSP's `ArgMapping` now calls. Its GraphQL-escaped mode reads a mapping inside a plain string without padding it.
- **The capture column is `text`, not `value`.** `value` is reserved in H2.
- **A literal in the plugin's `<outbox><payload>` block** is refused by the existing `OUTBOX_PAYLOAD_INVALID` rather than by `LITERAL_SITE_UNSUPPORTED`, since that block has no source position.
- **The outbox key states what an `ERROR` key reads.** The take-up consultation advised the store to state this. `graphitron_outbox_key.reads` is `CONSTRUCT` for `$error.<field>` on a constructed object and `CONSTRUCT_FIELD` for one field of it. The table's checks are relaxed so that `reads` may be set on `ERROR` keys. `OutboxQuery` turns these into the leaf kinds `ERROR_CONSTRUCT` and `ERROR_CONSTRUCT_FIELD`, each carrying the record's components keyed by field name, and `OutboxEmitter` switches on the kind. The head and tail of the path are still split from `source_path` in `OutboxQuery`.
- **A constant construct that leaves a slot unfilled** is refused as `PARAMETER_UNFILLED`, the refusal every construct already has. `CONSTRUCT_SOURCE_UNSUPPORTED` gains no arm for it. `ConstructEmission.constantOf` holds a construct constant only when its texts fill every component.
- **Two rule views per stage.** `graphitron_field_slot_fill_type`'s two writers each have a rule file named for their kind: `graphitron_field_slot_fill_literal_type_rule.sql` and `graphitron_field_slot_fill_column_type_rule.sql`. One rule view name cannot serve two stages.
- **`LITERAL_SITE_UNSUPPORTED` reads the `@error` application at the field's type,** the coordinate's head, instead of joining `graphql_field`. The rule-plan gate wants an index probe there.

## Tests

- **Fact documents:**
  - A scenario under `graphitron-model/src/test/resources/facts/scenarios/` (`error-constant-field.graphqls`) pins:
    - the literal entries in `graphitron_ast_argmapping_literal_entry`;
    - the `LITERAL` context on the pairs;
    - the `CONSTRUCT` claim on `navn`;
    - the `LITERAL` rows of `graphitron_field_slot_fill_type` for `navn`, and the `String` components of `Feilnavn`;
    - the `graphitron_outbox_key` rows for `$error.navn` and `$error.navn.nb` over a union of two error types.
  - Defect documents under `facts/defects/` cover each refusal:
    - a literal at `@service` and at `@outbox` (`LITERAL_SITE_UNSUPPORTED`);
    - a literal construct on a `@table` type's field (`LITERAL_SITE_UNSUPPORTED`);
    - a literal for an `Int` slot (`ARGMAPPING_SOURCE_MISFIT`);
    - a construct mixing a literal and a path on an `@error` type (`CONSTRUCT_SOURCE_UNSUPPORTED`);
    - one type whose slot a literal fills in a construct on an `@error` type and an `Int` column fills in a construct on a `@table` type (`NESTING_SLOT_TYPES_DIFFER`, at both fields);
    - `$error.navn.xx` and `$error.navn` where one union member lacks `navn` (`ARGMAPPING_SOURCE_MISFIT`).
  - `outbox-error-outcome-misfits.graphqls` gains the deeper misfits rather than a sibling.
- **Unit:** `ArgMappingSigilTest` as above, and a test that compiles the emitted constant fetcher and the outbox leaf for one all-literal construct and calls them (`testing.adoc` § "Unit tier"). A planner test pins that a type only constant constructs build gets one schema-shape row and one fetchers row, and that a type a nesting field also reaches gets no second one.
- **Execution (the acceptance evidence):**
  - In `graphitron-sakila-example`, every member of `FilmInsertError` gains a `navn` field built from texts: `FilmInsertLanguageMissing`, `FilmInsertValueMissing` and `FilmWriteInvalid`. `FilmWriteInvalid` is also a member of `FilmCreateError` and `FilmDraftError`, which gain a field and change nothing else. Its VALIDATION source is a `GraphQLError` rather than an exception, and the constant ignores its source, so it exercises that case too.
  - `Mutation.insertFilmReportingFailure`'s `@outbox(on: ERROR)` gains `feilnavn: $error.navn, navnNb: $error.navn.nb`.
  - `OutboxFailureExecutionTest` asserts that a failing insert answers with `navn` in the response and writes both keys to the outbox row, the object with all three texts.
  - A client query selecting `navn { nb nn en }` on each union member asserts the response directly. `Feilnavn` is reached only from `@error` types here, so this is the evidence that such a type is wired.
- **Docs:** the passages above land in `construct.adoc`, `error.adoc` and `outbox.adoc`, and `LITERAL_SITE_UNSUPPORTED` enters the diagnostics glossary.

## Architect's advice and what the author did

The `principles-architect` was consulted when the item was taken up, on a draft that proposed a dedicated field directive (`@text(values: [{language, text}])`).

- *It found that the draft's output shape was already `@construct`'s slot model, and that a `language:` key stated the type's own field set a second time.* The plan adopts literals in `@construct`'s mapping instead, so Graphitron holds no idea of a language. It also raised the cost: the comma-splitting reader cannot carry a quoted text. The plan pays that cost with a narrow literal lexer, not by waiting for R1201's parser, and keeps the literal's syntax `JSONSelection`'s so R1201 inherits it.
- *It advised stating a dedicated directive as a binding-claim kind, and skipping fields in `ERROR_FIELD_UNREADABLE` by claim kind rather than by directive name.* With `@construct` the claim kind already exists. The draft also moved the rule's `@nodeId` exclusion to the claim form, but the Spec → Ready review (round 1) found that the rule's stage, `code-references`, runs before `binding-claims`, and reads go upstream only. The plan keeps the claim kind where a later stage reads it (the `outbox` key rule), and has `ERROR_FIELD_UNREADABLE` skip a `@construct` field by directive name, as it skips a `@nodeId` one. The architect was not consulted on round 1's revision: that session had no `principles-architect` agent available.
- *Consulted again on round 2's finding, at the fork of where a literal fill's type is stated, it advised against both obvious options.* A `LITERAL` subtype of `graphitron_occurrence_slot_fill` restates a definition fact once per occurrence, and widens a supertype whose grain says "nesting occurrence" to a construct occurrence that has no path (`fact-model.adoc` § "Every relation has a grain"). A literal arm added to the component rule and to the defect rule is one union spelled three times, beside a six-table chain the two rules already re-spell, which `fact-model.adoc` names the sign of a fact nobody stored. It advised storing the typed fill once, with one arm per source. The plan takes that, as `graphitron_field_slot_fill_type`, with each kind written by the stage holding its inputs. It also named the `construct.adoc` § "One type under several parents" rewording and the defect document at both fields, both taken. It raised, as lower leverage, reading the text off a `LITERAL` subtype at the pair's key rather than from the entry. The plan keeps the entry read, since `constantOf` is the one reader; a second reader would be the time to store it at the pair.
- *It advised keeping the fact general and narrowing admission with a located defect.* The literal fact is general (any `argMapping` entry), and `LITERAL_SITE_UNSUPPORTED` narrows where it is generated.
- *It warned against a new `ErrorFieldRead` arm, since that code is being retired.* The plan adds none; it uses the `StoreOwnedField` seam and `ConstructEmission`, which are already store-side.
- *It found that a per-request choice cannot be the outbox's snapshot, and that a list of language/text pairs would make `$error.navn` a list of objects.* The plan returns all languages as the author's object type and leaves the per-request choice to R1096.
- *It noted that no page says whether Graphitron's directives may carry a fixed locale vocabulary.* The plan does not need an answer, since it introduces no such vocabulary. The question is left for Alf and Filip if R1096 raises it.

Consulted again before handover for review, on the built tree:

- *It found that the item deletes the six-table chain to a slot's Java type, which the component rule and `NESTING_SLOT_TYPES_DIFFER` (twice) each spelled out; both now read `graphitron_field_slot_fill_type`.* It judged the `kind` column the sanctioned shape (`modeling-discipline.adoc` § "A relation filled from several sources is a supertype": no source adds a column, so subtype tables would be empty). Kept.
- *It listed four retiring seams the item extends, each the smallest change while the `@error` wiring is the walk's:* `BuildContext.constructFields` feeding `FieldBuilder.classifyChildFieldOnErrorType`; `FetcherOwnership.constructFields` feeding `FetchersPlanner`, `SchemaShapePlanner` and `FetcherRegistrationsEmitter`; and the constants parameter of `ErrorTypeFetcherClassGenerator`. They go when each field's wiring is stated in the store (R1228's "Each field's wiring is stated"); recorded here for that removal. It noted that the two shared a name, `constructFields`, but not a meaning. Taken: `FetcherOwnership`'s, the fields *of* a constructed type, is now `constructedTypeFields`.
- *It found the outbox path split by string twice:* the key rule resolves head, construct and `String` tail but stores only `reads`, and `OutboxQuery.withConstructed` splits the path again and finds the type through a stand-in member. It advised generated `path_head`/`path_rest` columns on `graphitron_outbox_written_key`, and the resolved constructed type and tail on a subtype of `graphitron_outbox_key` for `CONSTRUCT` keys. Not taken here: the split is the outbox family's existing shape (every `$result` key is split the same way), and the subtype belongs with that family's own normalization. The reviewer may rule otherwise.
- *It found "this construct is a constant" decided twice:* by counting in `ConstructEmission.constants` and by negation in `CONSTRUCT_SOURCE_UNSUPPORTED`'s rule. On a valid schema they agree, since a construct mixing texts and paths, or leaving a slot unfilled, is refused before emission; on an invalid one the build stops at the defect. It advised a constant-construct fact in `binding-claims` that both read. Not taken here, for the same reason as above; it is the natural next step if a third reader appears.
- *It raised an open grain question for Alf and Filip:* the `COLUMN` arm of `graphitron_field_slot_fill_type` collapses per-occurrence fills to the field, where `fact-model.adoc` #grain (Alf, 2026-11-13) says a fact is stored at its finest grain and a coarser reader collapses it. The `LITERAL` arm is a definition-level fact. Whether the field-level collapse is acceptable because the defect is reported at the field is not written down; it needs a ruling.
- *It noted that `ConstructEmission` took a coordinate apart in Java that `graphitron_field` holds as columns.* Taken: `constantsOn` reads the field name from the store.

## Other solutions we've considered

- **A `typeName` argument on `@error` with fixed `nb`, `nn`, `en` fields (the issue's proposal).** This puts one organisation's language set into Graphitron's own directive declarations. Graphitron would also have to add a field to the author's schema, or reserve a field name the way `path` and `message` are reserved. The issue's own note allows "any equivalent".
- **The texts on `@error`, with a field designated to expose them.** This splits one fact across two sites with a link to keep consistent, the drift the development principles warn against.
- **A dedicated field directive, `@text(values: [{language: "nb", text: "..."}])`.** This restates the output type's field set as `language:` keys and needs a defect for when the two disagree. `@construct` with literals already says the same thing in the shape the schema already has.
- **The field returning a list of language/text pairs, R1096's `{code, value}` shape, or one pair chosen per request.** A list makes the outbox payload a list of objects, which a `$result` path refuses for good reason. A per-request choice records the language of whoever hit the error, not the snapshot a log wants. R1096 can later read a construct's texts if a client wants one language.
- **Waiting for R1201's `JSONSelection` parser and putting the literal there.** That parser is planned for `@outbox`'s typed `construct`, not for `argMapping`, and is a large item. The narrow lexer here uses the same literal syntax, so nothing written now changes when it lands.

## Reviewer findings

### Round 1: Spec → Ready, request revisions (session_01FY5Uvw8sbChKFfaBJTRU5L, 2026-12-15)

Question 1 holds. When this lands, a schema author can give an `@error` type an object field whose value is fixed text written in the schema, by `@construct` with quoted strings in its mapping. A client reads that field like any other, and an `@outbox(on: ERROR)` message can carry the whole object (`$error.navn`) or one string of it (`$error.navn.nb`). Graphitron itself gains no idea of languages. The capture, pair, construct and outbox relations and the reader the plan extends exist as named.

Question 2 fails. The fact side of the plan extends what is there. The `@error` field's rule and its emission do not hold against the tree, and an implementer would end up redesigning both.

1. **`ERROR_FIELD_UNREADABLE` cannot read binding claims.** Its rule is part of the `code-references` stage (stage 3, which depends only on `macro-expansion`). `graphitron_binding_claim` is written by `binding-claims` (stage 24). Skipping a field by its `CONSTRUCT` claim, and moving the `@nodeId` exclusion to a `NODE_ID` claim, both read a family that runs later, which "reads go upstream only" forbids. The rule's own comment says this about `@nodeId`: binding-claims judges it, later. What would satisfy this: either the exclusion stays on what the stage can see (the `construct` directive application, beside today's `nodeId` one), or the plan moves the judgement to a stage after `binding-claims` and says what that stage is. The architect's advice on this point needs another look in light of the stage order.

2. **The emission path does not reach the construct on an `@error` type, or the type it builds.** Three facts in the tree go unaddressed:
   - `ConstructEmission.owns` and `BuildContext.constructOwned` hold the fields *of* a constructed type (`Feilnavn.nb`), not the construct field (`SoknadsmangelFinnesIkkeFeil.navn`). `ConstructEmission.constructOf` or `constructs()` names that field. So the `classifyChildFieldOnErrorType` change as written never fires.
   - `ProjectionFlip.requireEveryConstructEmitted` throws a model bug for any construct field whose declaring type has no projection unit, and an `@error` type has none. The plan has to say how an all-literal construct leaves this path.
   - `Feilnavn` has no directives. `GraphitronSchemaBuilder.registerNestingTypesIn` registers such a type only at a `NestingField` edge, and a type no `NestingField` embeds stays out of `schema.types()`. If `Feilnavn` is reached only through a `StoreOwnedField` on an `@error` type, as in the Goal's example and the sakila test, it gets no fetchers class. Then `TypeFetcherGenerator.emitFromStore` never emits `ProjectionEmitter.componentFetcher` for its fields, and nothing registers them. So "the constructed type's own field fetchers are `componentFetcher`'s, unchanged" does not hold.

   What would satisfy this: an Emission section that names how the construct field on an `@error` type is recognised, how all-literal constructs leave the projection invariant, and how a type that only such constructs build is classified, emitted and registered. Also name the class that holds the constant fetcher's body: today the reified reads of an `@error` type live in `ErrorTypeFetcherClassGenerator`, and `OutboxEmitter.errorLeaf` calls those reads through `ErrorTypeFetcherClassGenerator.readMethodName`.

3. **The acceptance test contradicts the plan's own rule.** `FilmInsertError` is `FilmInsertLanguageMissing | FilmInsertValueMissing | FilmWriteInvalid`. The plan gives `navn` to only the first two, so `$error.navn` on `Mutation.insertFilmReportingFailure` is the `ARGMAPPING_SOURCE_MISFIT` the Design section promises. `FilmWriteInvalid` (VALIDATION, also in `FilmCreateError` and `FilmDraftError`) needs `navn` too, or the test needs another union.

Non-blocking: `construct.adoc` § "Where the parent's row comes from" opens with "A construct is built from a table row". The new section contradicts that sentence, so the sentence needs rewording when the docs land.

### Author response to round 1 (2026-12-15)

All three findings taken, each by extending a mechanism already in the tree.

1. `ERROR_FIELD_UNREADABLE` skips a `@construct` field by directive name, in the form of its `@nodeId` exclusion, and that exclusion no longer moves to claim form. The `CONSTRUCT` claim is read only where a later stage can read it: the `outbox` key rule, whose stage now declares a read of `binding-claims`. The Architect's advice section says why the draft's claim form was dropped.
2. Emission names each seam:
   - the construct field on an `@error` type is recognised by a new `BuildContext.constructFields`, taken from `ConstructEmission.constructs()`;
   - `ConstructEmission.constantOf` carries the texts, and `ProjectionFlip.requireEveryConstructEmitted` skips constant constructs;
   - the constant and its read live on `<ErrorType>Fetchers`, through `ErrorTypeFetcherClassGenerator`, in the shape of the encoded-field pair, so `OutboxEmitter.errorLeaf` reaches it through `ErrorReads.fieldRead`;
   - a type only constant constructs build is wired the way a payload type only a routine read returns is: rows from `SchemaShapePlanner` and `FetchersPlanner`, a class of `componentFetcher`s, and a `payloadBody`-shaped registration, through a new `FetcherOwnership.constructFields()`.
3. `FilmWriteInvalid` gains `navn` with the other two members of `FilmInsertError`, and a planner test and the execution query now cover the type that only constant constructs reach.

The reviewer's non-blocking note is taken too: the plan rewords the opening sentence of `construct.adoc` § "Where the parent's row comes from".

### Round 2: Spec → Ready, request revisions (session_01FY5UvtWs6BBS7WDwbRCb4r, 2026-12-15)

Question 1 holds, as round 1 found. Round 1's three findings are answered: `ERROR_FIELD_UNREADABLE` now skips by directive name, which its stage can see; the emission seams the plan names (`BuildContext.constructOwned`, `ConstructEmission.constructs()` and `types()`, `ProjectionFlip.requireEveryConstructEmitted`, `FetcherOwnership.payloadFields()`, the planners' payload arms, `TypeFetcherGenerator`'s unclassified-row throw, `FetcherRegistrationsEmitter.payloadBody`, the encoded-field read pair in `ErrorTypeFetcherClassGenerator`, `OutboxEmitter.ErrorReads.fieldRead`) exist and do what the plan says they do; and `FilmWriteInvalid` gains `navn`.

Question 2 fails on one point, and it is the point the constant record stands on.

1. **A literal fill never reaches `graphitron_construct_component`, so a type only constant constructs build has no components.** The plan says `graphitron_construct_component.java_type` "gives `java.lang.String` for a literal fill" and that "the existing `NESTING_SLOT_TYPES_DIFFER` refuses" a slot a literal fills in one construct and a non-`String` column fills in another. Neither holds of the rules in the tree. `occurrence-values/graphitron_construct_component_rule.sql` and `occurrence-values/graphitron_occurrence_nesting_slot_entry_defect_rule.sql` both derive a slot's Java type from one source only: `graphitron_occurrence_nesting` joined to its child occurrences' `graphitron_occurrence_slot_fill_column` and that column's `sql_column.binding_type`. A literal fills no column, so it adds no row to either. What follows:
   - For `Feilnavn`, reached only from literal constructs, `graphitron_construct_component` holds no row, so `ConstructEmission.Type.components()` is empty. `ProjectionEmitter.constructRecord` then renders a record with no components, `ProjectionEmitter.componentFetcher` throws at `Type.component("nb")` ("The store states no component nb of Feilnavn"), and `constantOf` has no component order to place the texts in.
   - For a type a literal fills in one construct and an `Int` column fills in another, the component takes the column's type alone and no defect is raised, so the generated constant passes a `String` where the record takes an `Integer`.

   Neither rule reads a construct's pairs today; the `occurrence-values` stage (47) declares reads of `binding-claims`, `macro-expansion`, `occurrence-bindings`, `occurrence-depths` and `occurrences`, not of `argmapping-pairs`, where the plan's `LITERAL` context lives.

   What would satisfy this: the Implementation section names how a literal fill becomes a fill of its slot in both rules, from `graphitron_construct_slot` and the pair whose context is `LITERAL`, giving `java.lang.String`, beside the column fills under nesting occurrences; restates the component relation's grain where it now says "under every nesting occurrence of the type"; adds the stage read the new arm needs; and adds a defect document for the mixed literal/column slot, which the Tests section does not have today (its `Int` slot case is `ARGMAPPING_SOURCE_MISFIT`, a different refusal).

Non-blocking:

- The revision was handed over without a `principles-architect` consultation, which CLAUDE.md asks for before a handover to review. The author should consult it on the next revision, which touches a relation's grain.
- `OutboxEmitter.errorLeaf` passes the field's read through `JSON_VALUE_HELPER` today. The plan's whole-object arm builds the JSON object itself, which is right: that helper turns a map, an iterable, an enum or a scalar into JSON, and a construct record is none of them.

### Author response to round 2 (2026-12-15)

The finding is taken. Implementation § "The construct" now stores the Java type a field fills a slot with once, in `graphitron_field_slot_fill_type`, with a `COLUMN` arm (today's chain, written by `occurrence-bindings`) and a `LITERAL` arm (`graphitron_construct_slot` and the `LITERAL` pair, written by `binding-claims`). `graphitron_construct_component` and `NESTING_SLOT_TYPES_DIFFER` both read it, so a type only literals fill has `String` components, and a slot a literal and a non-`String` column fill is refused at both fields. No stage edge is added: both writers already read what they need, and `occurrence-values` already reads both. A probe document showed that a construct field on an `@error` type has an occurrence but no path, so it is no nesting occurrence; that is why the literal arm is definition-keyed rather than a subtype of `graphitron_occurrence_slot_fill`. The relation's grain, the component relation's restated rationale, the mixed-slot defect document and the `construct.adoc` rewording are in the plan. The `principles-architect` was consulted at this fork; § "Architect's advice" says what it raised and what the plan did with it.
