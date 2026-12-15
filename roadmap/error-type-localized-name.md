---
id: R1266
title: "An @error type carries a localized, user-facing name that clients and @outbox(on: ERROR) can read"
status: Spec
bucket: feature
priority: 5
theme: error-channel
depends-on: []
created: 2026-12-14
last-updated: 2026-12-14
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
- **The anchored pair.** `graphitron_argmapping_pair.context` gains a `LITERAL` arm when `bound_to` starts with `"`, ahead of the bare-name arms. Every rule that resolves a path keys on `ROW`, `ARGUMENT` or a sigil's context, so it skips a literal without change. The implementer confirms this by checking `path_head`'s readers. The generated path columns are meaningless on a literal row. `LITERAL_SITE_UNSUPPORTED` is a rule over `context = 'LITERAL'` pairs whose `directive_name` is not `construct`, or whose construct is not on a field of an `@error` type. It is entered in the diagnostics glossary.
- **The construct.**
  - `graphitron_construct_slot` already links a slot to the pair filling it, so a literal fill needs no new relation.
  - `graphitron_construct_component.java_type`, "the Java type every fill of the slot gives", gives `java.lang.String` for a literal fill. A slot filled by a literal in one construct and by a non-`String` column in another then disagrees, and the existing `NESTING_SLOT_TYPES_DIFFER` refuses it.
  - `CONSTRUCT_SOURCE_UNSUPPORTED`'s rule judges only constructs with a path-filled slot.
  - The `ARGMAPPING_SOURCE_MISFIT` arm for a literal names a slot read by anything but a plain `String` field.
- **The `@error` field.**
  - `FieldBuilder.classifyChildFieldOnErrorType` returns a `StoreOwnedField` for a field `ConstructEmission.owns`, the seam nesting fields already use for store-owned constructs (`ctx.constructOwned`). Its refusal of any other object field keeps its place, and its message now names `@construct`.
  - `GraphitronSchema.errorFieldReads` folds over `RecordReadField` leaves, so it never sees the field, and `ErrorFieldRead` gains no arm.
  - `ERROR_FIELD_UNREADABLE`'s rule in `graphitron_code_reference_entry_defect_rule.sql` skips a field with a `graphitron_binding_claim` of kind `CONSTRUCT`, a claim `@construct` already makes. The existing `@nodeId` exclusion, written today as a directive name, moves to the same form (kind `NODE_ID`), so the rule skips fields by what claims their binding rather than by directive name.
- **Emission.**
  - `ConstructEmission` reads, per construct field, whether every slot is a literal, and the texts.
  - For an all-literal construct, the field's fetcher returns a `static final` instance of the construct's record (`ProjectionEmitter.constructRecord`), built from the texts once, and ignores its source.
  - It is registered beside the `@error` type's other fetchers in `GraphitronSchemaClassGenerator.buildErrorTypeFieldFetchers`, reading the construct from `ConstructEmission` rather than from the classified model.
  - The constructed type's own field fetchers are `ProjectionEmitter.componentFetcher`'s, unchanged, so a type built from texts here and from rows elsewhere is one record and one set of fetchers.
- **Outbox.**
  - The `$error` arm of `graphitron_outbox_key_rule.sql` admits a two-segment `source_path` whose head is a field every member declares with one type, carrying a `CONSTRUCT` claim on every member, and whose tail is a `String` field of that type.
  - It also admits a one-segment path ending on such a field.
  - The misfit rule in `graphitron_outbox_entry_defect_pair_rule.sql` keeps refusing everything else, its detail naming the deeper reading.
  - `OutboxEmitter.errorLeaf`'s per-type `switch` reads the same constant the field's fetcher returns. For the whole object it builds a JSON object of the record's components keyed by the type's field names (a constructed type's field may read a slot of another name). For one field it reads that component.
- **Relation to the store migration.** The construct side is already store-read (`ConstructEmission`). The `@error` side's field wiring is still the walk's until the "Each field's wiring is stated" node of R1228 (`emitters-read-the-store`) lands. This item adds no arm to `ErrorFieldRead`; its one touch on the walk is the `StoreOwnedField` return above, the shape that node keeps.

## Tests

- **Fact documents:**
  - A scenario under `graphitron-model/src/test/resources/facts/scenarios/` (`error-constant-field.graphqls`) pins:
    - the literal entries in `graphitron_ast_argmapping_literal_entry`;
    - the `LITERAL` context on the pairs;
    - the `CONSTRUCT` claim on `navn`;
    - the `String` components of `Feilnavn`;
    - the `graphitron_outbox_key` rows for `$error.navn` and `$error.navn.nb` over a union of two error types.
  - Defect documents under `facts/defects/` cover each refusal:
    - a literal at `@service` and at `@outbox` (`LITERAL_SITE_UNSUPPORTED`);
    - a literal construct on a `@table` type's field (`LITERAL_SITE_UNSUPPORTED`);
    - a literal for an `Int` slot (`ARGMAPPING_SOURCE_MISFIT`);
    - a construct mixing a literal and a path on an `@error` type (`CONSTRUCT_SOURCE_UNSUPPORTED`);
    - `$error.navn.xx` and `$error.navn` where one union member lacks `navn` (`ARGMAPPING_SOURCE_MISFIT`).
  - `outbox-error-outcome-misfits.graphqls` gains the deeper misfits rather than a sibling.
- **Unit:** `ArgMappingSigilTest` as above, and a test that compiles the emitted constant fetcher and the outbox leaf for one all-literal construct and calls them (`testing.adoc` § "Unit tier").
- **Execution (the acceptance evidence):**
  - In `graphitron-sakila-example`, `FilmInsertLanguageMissing` and `FilmInsertValueMissing` gain a `navn` field built from texts.
  - `Mutation.insertFilmReportingFailure`'s `@outbox(on: ERROR)` gains `feilnavn: $error.navn, navnNb: $error.navn.nb`.
  - `OutboxFailureExecutionTest` asserts that a failing insert answers with `navn` in the response and writes both keys to the outbox row, the object with all three texts.
  - A client query selecting `navn { nb nn en }` on each union member asserts the response directly.
- **Docs:** the three passages above land in `construct.adoc`, `error.adoc` and `outbox.adoc`, and `LITERAL_SITE_UNSUPPORTED` enters the diagnostics glossary.

## Architect's advice and what the author did

The `principles-architect` was consulted when the item was taken up, on a draft that proposed a dedicated field directive (`@text(values: [{language, text}])`).

- *It found that the draft's output shape was already `@construct`'s slot model, and that a `language:` key stated the type's own field set a second time.* The plan adopts literals in `@construct`'s mapping instead, so Graphitron holds no idea of a language. It also raised the cost: the comma-splitting reader cannot carry a quoted text. The plan pays that cost with a narrow literal lexer, not by waiting for R1201's parser, and keeps the literal's syntax `JSONSelection`'s so R1201 inherits it.
- *It advised stating a dedicated directive as a binding-claim kind, and skipping fields in `ERROR_FIELD_UNREADABLE` by claim kind rather than by directive name.* With `@construct` the claim kind already exists, and the plan moves the rule's `@nodeId` exclusion to the claim form too.
- *It advised keeping the fact general and narrowing admission with a located defect.* The literal fact is general (any `argMapping` entry), and `LITERAL_SITE_UNSUPPORTED` narrows where it is generated.
- *It warned against a new `ErrorFieldRead` arm, since that code is being retired.* The plan adds none; it uses the `StoreOwnedField` seam and `ConstructEmission`, which are already store-side.
- *It found that a per-request choice cannot be the outbox's snapshot, and that a list of language/text pairs would make `$error.navn` a list of objects.* The plan returns all languages as the author's object type and leaves the per-request choice to R1096.
- *It noted that no page says whether Graphitron's directives may carry a fixed locale vocabulary.* The plan does not need an answer, since it introduces no such vocabulary. The question is left for Alf and Filip if R1096 raises it.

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
