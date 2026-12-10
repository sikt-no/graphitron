---
id: R1249
title: "@outbox argMapping through a list of input objects carries every element's value, or is refused at build"
status: In Progress
bucket: bug
priority: 3
theme: mutation-write
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# @outbox argMapping through a list of input objects carries every element's value, or is refused at build

## Goal

An `@outbox` payload key whose `argMapping` path reads through a list (`booking: input.links.bookingId`, where `links` is a list of input objects) carries one value per element as a JSON array, in the order the client sent them; today the build accepts the path and the generated code never finds the value, so the key is silently left out of every message. Origin: [issue 588](https://github.com/sikt-no/graphitron/issues/588).

```graphql
type Mutation {
  removeTags(input: RemoveTagsInput!): RemoveTagsPayload
    @service(service: {className: "com.example.TagService", method: "removeTags"})
    @outbox(event: "TagsRemoved", argMapping: "booking: input.links.bookingId, tag: input.links.tagId")
}
input RemoveTagsInput { links: [TagLinkInput!]! }
input TagLinkInput {
  bookingId: ID! @nodeId(typeName: "Booking")
  tagId: ID! @nodeId(typeName: "Tag")
}
```

With `links: [{bookingId: "B1", tagId: "T1"}, {bookingId: "B2", tagId: "T2"}]` the message is `{"booking": ["B1", "B2"], "tag": ["T1", "T2"]}`: the two arrays line up element for element, so a consumer can pair them. A key column named past the id (`input.links.bookingId.booking_id`) gives that column decoded out of each element's id. This is what the `@outbox` spec (R1113) drafted as "a path through a list yields an array"; its shipped notes record the walk through a list as not built, and the build did not refuse it either. A `@service` parameter already reads a scalar through a list element by element (a `List` parameter collects them), so this brings the payload in line with the parameter, and goes further on node ids, which a payload carries as sent and a parameter would have to decode.

## What is wrong today

`OutboxEmitter.argumentLeaf` renders an argument path as a chain of `instanceof Map` patterns over the written segments (`Leaf.segments()`), the last a `containsKey`. It has no idea which step is a list, so on `input.links.bookingId` it tests `links` for a `Map`; at run time `links` is a `List`, the guard is false on every call, and the key is never added. The issue's reading of the generated code is right.

Nothing at build stops it. `graphitron_outbox_key_rule.sql` admits an argument key whenever its path lands (`graphitron_argmapping_landing`, or the key-column landing `graphitron_argmapping_landing_key_column`), with no look at the steps above the landing. `graphitron_outbox_entry_defect_pair_rule.sql` does refuse a path through a list with `ARGMAPPING_SOURCE_MISFIT` ("through a list, where a key holds one value"), but only for a `$result.` path, and only for a key the key rule left out; an argument key always has a row, so it is never judged.

The store already knows the cardinality: `graphitron_occurrence_argument_step` holds, for every argument and input-field occurrence, each step from its argument down with `is_list`, and `graphitron_occurrence_list_element` holds a row for each list above an input field. `FillQuery.landingPaths` reads the former for exactly this question on a `@service` parameter, and `FillEmitter.lifted` renders the per-element walk. No new relation is needed.

## Plan

Support the list rather than refuse it (fork 1 below). The change is in the reader and the emitters; no rule changes, because whether a step is a list is already stored at occurrence grain and a column on `graphitron_outbox_key` would restate it.

- **`OutboxQuery`.** An `ARGUMENT` leaf carries its landing's steps: select `graphitron_outbox_key.landing_coordinate` and, nested under the leaf as the query already nests leaves under messages, the landing's `graphitron_occurrence_argument_step` rows (`name`, `is_list`, by `depth`). `Leaf` gains the step names and the set of list positions as plain values. The query reads them itself, as each emitter's query is its own; it does not borrow `FillQuery.landingPaths` or `FillQuery.Landing`. Because the walk follows the landing's steps, `Leaf.segments()` and the trim of a key column named past an id in `argumentLeaf` go: the landing is already the id.
- **The landing as a constraint.** `graphitron_outbox_key.landing_coordinate` gains a cascading foreign key to `graphitron_occurrence`, as `graphitron_argmapping_landing.landing_coordinate` has. The emitter now joins through it to the steps, so a key whose landing the corpus no longer has should go with it rather than leave a reader joining to nothing.
- **The walk, shared in `ArgumentReads`.** `FillEmitter.lifted` and `FillEmitter.step` move into `ArgumentReads` as one method over plain values: the step names (`List<String>`), the list positions (`Set<Integer>`), and what to render at the landing. `FillEmitter` passes its cast; `OutboxEmitter` passes its JSON value, or the decode below. Nothing in it reads the store or takes another emitter's row type, which is what lets render helpers be shared between emitters. Two rules for it:
  - *No limits of its own.* It walks any number of lists and lands on any type. The parameter-container limits stay in `FillEmitter` (`listedForEachLift`'s cap at two lists, `unreadThroughList`'s refusal of a node id, an input object or an enum constant through a list), where they mirror the store's `SERVICE_ARGUMENT_PATH_UNSUPPORTED`. The outbox key rule admits a landing at any depth, so a capped shared walk would make the generator refuse what the store admitted.
  - *Statements, not nested expressions.* Each list read through is rendered as a named private helper of the generated class (or a loop in statement form), not as the nested ternary with stream lambdas `lifted` renders today. `FillEmitter`'s output changes shape with it and its emitted-code tests hold its behaviour.
- **`OutboxEmitter.argumentLeaf`.** Down to the first list it keeps the outbox's own rule, now as an `ArgumentReads` variant beside `value`: absent where an argument or input field on the way was left out or null, so the key is absent, which a parameter has no notion of. From the first list down it calls the shared walk: one JSON array per list read through, an element with no value there (a null element, or a field it left out or set to null) giving `null` at its position. The landing's own value, a list included, is carried as `outboxJsonValue` carries it now. This replaces `argumentLeaf`'s own chain of `instanceof Map` patterns.
- **Key column past an id (`addArgument`).** Decided by the steps at generation, not by inspecting the value at run time. The decode is the landing action of the walk, so it runs once per element the lists above yield; where the landing step's own `is_list` says the id field is a list, the action maps the decode over that list, and otherwise decodes one id. The run-time `instanceof Collection` branch goes, for the flat case too.
- **The misfit wording.** `ARGMAPPING_SOURCE_MISFIT`'s catalog text in `graphitron-model.sql` ends "not ... a path through a list", and its guidance fragment `graphitron-model/src/main/resources/no/sikt/graphitron/model/defects/ARGMAPPING_SOURCE_MISFIT.adoc` says the build refuses "a path through a list" in its first paragraph and in its list of refused sources. With argument paths admitted, all three say a path through a list of what a service returned.
- **Reference.** `docs/manual/reference/directives/outbox.adoc`, the `in.title` row of "Where a value comes from", states the rule: a path through a list reads each element, one array per list, in the order sent; a list left out or null on the way leaves the key absent; inside the array an element with no value is `null`. The node-id sentence gains the through-a-list case for `input.links.bookingId.booking_id`.

## Tests

- **Pipeline.** The claims pin what the emitter newly reads, the landing's `graphitron_occurrence_argument_step` rows (`name`, `is_list` by `depth`); the `graphitron_outbox_key` rows do not change and pin nothing new.
  - The id cases go in the keystone `scenarios/outbox-node-id.graphqls`, which already holds `Mutation.recast` and its `CastRef` input: a list of `CastRef` beside `ref`, mapped whole-id and key-column (`films: refs.film`, `filmIds: refs.filmActor.film_id`, and a list field read through the list, `refs.filmActors`). Its header comment gains the through-a-list rule.
  - The cases with no id, a scalar through a list argument (the `createFilmsOutbox` shape, `titles: in.title`), and paths through two and three lists, go in a new `scenarios/outbox-argument-through-list.graphqls`, which states only what `outbox-node-id` does not.
- **Unit (emitted code run).** An emitter test in the shape of `OutboxFailureEmitterExecutionTest` reads those documents through `FactGraphs`, compiles the companion with `EmittedCodeHarness` and calls it on PostgreSQL with argument maps built per case: two elements give two values in order; an element missing the field gives `null` at its position; the list left out gives no key; an explicit `null` list gives no key; an empty list gives `[]`; two lists give arrays two deep and three lists three deep; a key column is decoded per element, and per element of an id list read through a list.
- **Execution.** In `graphitron-sakila-example`, a fixture beside `outboxAssignFilmActors` taking a list of input objects with `@nodeId` fields, and a case in `ServiceOutboxExecutionTest` sending it through GraphQL and reading the message: the ids as the client sent them, in order, and a key column decoded per element. This is the issue's case end to end.
- `FillEmitter`'s existing emitted-code tests (`FillEmitterTest`) cover the walk's move into `ArgumentReads` and its change of rendered form; no new case is needed there.

## As implemented

Everything in the plan landed; this records where the build differs from it, and the evidence for the Done gate.

- **Fork choices.** Support (fork 1), nested arrays (fork 2), `null` at the element's place (fork 3), as recommended.
- **The walk.** `ArgumentReads.throughLists` renders the per-element walk as statements, at any depth, with no limits of its own, and takes its landing as statements too (`ArgumentReads.Landing`). `ArgumentReads.reached` is the outbox's rule down to a step (absent unless every step was sent; a list must also be non-null), and `ArgumentReads.value` now renders the same `instanceof Map` chain through it. `FillEmitter` puts the walk in a named private helper per fill (`read<coordinate>_<position>`), since its read must be an expression at the parameter's declaration; `OutboxEmitter` renders it inline, its companion already being statements. `FillEmitter`'s limits stay where they were, and its lists above the landing are read through one helper.
- **The reader rows.** `OutboxQuery.Leaf` carries `steps`, the lists above the landing, and `landingIsList` as separate components, read off `graphitron_occurrence_argument_step` by a correlated MULTISET on the key's `landing_coordinate`. `FillQuery.Landing` keeps its one `lists` set: splitting it is left for whoever next touches that row.
- **Key column past an id.** The decode is the walk's landing, chosen at generation by `key_position` and the landing's `is_list`: an `if` block decoding one id, or a loop decoding each id of a list. The run-time `instanceof Collection` branch and the lambda local are gone.
- **Tests, as named in the plan.**
  - Pipeline: `scenarios/outbox-node-id.graphqls` gains `refs: [CastRef]` and the keys `eachFilm`, `eachFilmId`, `eachActors`, `eachActorIds` (the plan's names collided with the message's existing keys), with a claim on the landings' `graphitron_occurrence_argument_step` rows; `scenarios/outbox-argument-through-list.graphqls` states one, two and three lists through `Mutation.listed`.
  - Unit: `OutboxArgumentEmitterExecutionTest`, eight cases on PostgreSQL, every case the plan lists plus an id that does not decode.
  - Execution: `outboxLinkFilmActors` in the sakila example (it reuses `MutationScopeService.writeOne`, so no new service class) and `ServiceOutboxExecutionTest.aPathThroughAListOfInputObjects_readsEachElement_inTheOrderSent`.
  - `FillEmitterTest`'s probes now carry the helpers a fill emits; its cases are unchanged.

### Open question for Alf or Filip

A key column named past an id gives `null` where the value is no id of the node, as it did before this item, now per element. A `@service` parameter's decode refuses such an id as a client error instead, so one wire format has two failure modes. The reference row now states the payload's (`docs/manual/reference/directives/outbox.adoc`), and the unit test pins it. Whether a payload key should refuse it too is a ruling, not taken here.

## Retired vocabulary

- `OutboxQuery.Leaf.segments()`
- `OutboxEmitter.addArgument`, and the key-column trim in `argumentLeaf`
- `FillEmitter.step` and `FillEmitter.lifted`, the nested ternary of stream lambdas a path through lists was read by

## Open forks

1. **Support, or refuse.** Recommended: support. The `@outbox` spec drafted it, the store states the cardinality, a `@service` parameter reads a scalar through a list element by element today, and the change is a reader column and a walk the generator already renders elsewhere. The alternative is a refusal: the key rule's argument arm leaves out a landing with a `graphitron_occurrence_list_element` row (or the key-column landing's), and the misfit rule's `rl` join covers argument paths as well as `$result.`, so the existing "through a list, where a key holds one value" detail fires at the entry. It is about as much work and takes away a documented capability, so it is the fallback only if the reviewer judges the payload shape (fork 2) unsettled enough to wait for R1201.
2. **Two lists: nested or flattened.** The issue asks for a flattened array. Recommended: nested, one array per list read through. It is what the `@service` parameter already receives (a `List` per list, `FillEmitter.listedForEachLift`), it keeps the element boundaries a consumer may need, and for one list, the issue's case and the common one, the two agree. A flat array is a later option if a consumer needs it; going from flat to nested would change published payloads.
3. **A missing value inside the array.** Recommended: `null` at the element's position, as the `@service` parameter receives it, so arrays read off one list line up. Dropping the element would make `booking` and `tag` arrays of different lengths with no way to pair them.

## Relation to other items

- **R1113** (`@outbox`, In Review) drafted this behaviour and records it as not built. This item delivers it; R1113's Done gate need not wait for it, and its "narrower than drafted" note stops being true when this lands.
- **R1201** (`@outbox` events as schema types, Backlog) replaces payload building with a `construct` selection, where a subselection over a list maps each element and can emit one event per element. It explicitly leaves `@outbox`'s `argMapping` on its current reader, so this is no fold; the array shape here is the per-element mapping R1201 also starts from, and nothing here constrains its one-event-per-element case. The array-per-list shape stays `argMapping`'s own after R1201 lands, since `argMapping` keeps its job of filling the table or function that receives the event, so this work is not thrown away.
- **R627** (`@routine` list leaf to a scalar parameter, Backlog) is a cardinality gap at a different site: a list landing bound to a parameter that takes one value. The shared fact is the same (`is_list` on the steps), not a shared rule; the outbox key takes any value JSON carries, so it has no mismatch of that kind to refuse.
- **R1099** (inputs navigate through output fields, Spec) renames how a mapping names its source and does not change what an argument path through a list reads.

## Architect consultation

The coordinating session consulted `principles-architect` on the first draft. It endorsed support over refusal, nested arrays, `null` at the element's position, and a walk driven by the stored steps rather than the written string. Its points, and what this plan did with each:

1. **Put the shared walk in `ArgumentReads`, over plain values, not a new helper and not over `FillQuery.Landing`.** Adopted. This is where `emitters-read-the-store` puts render helpers shared between emitters, and it keeps `OutboxEmitter` off another emitter's row type. `OutboxQuery` keeps its own step read, and `Leaf.segments()`, the key-column trim and `argumentLeaf`'s own walk go. The absent-key rule above the first list becomes an `ArgumentReads` variant beside `value`.
2. **Keep `FillEmitter`'s limits out of the shared walk.** Adopted. The two-list cap and the through-a-list type refusals are parameter-container limits mirroring `SERVICE_ARGUMENT_PATH_UNSUPPORTED`; the outbox admits any depth. The plan says the walk has neither, and the unit test gains a three-list case.
3. **Decide the decode from the steps at generation, not by recursing over collections at run time.** Adopted, and extended to the flat case: the run-time `instanceof Collection` branch in `addArgument` goes as well, so there is one rule for both.
4. **Do not carry `lifted`'s nested-ternary form into the outbox.** Adopted for both emitters, since the walk is shared: each list renders as a named helper or statements. `FillEmitter`'s generated form changes with it, held by its existing tests.
5. **The key rule should not own the list fact; optionally add a foreign key on `graphitron_outbox_key.landing_coordinate`.** Adopted both. No rule changes. The foreign key is taken into scope rather than left as an existing gap, because this item makes the emitter join through that column for the first time.
6. **Update the guidance fragment `ARGMAPPING_SOURCE_MISFIT.adoc` too.** Adopted; it is in the misfit-wording step beside the catalog text.
7. **Claim the steps the emitter newly reads, and use the `outbox-node-id` keystone for the id case.** Adopted. The id cases extend `scenarios/outbox-node-id.graphqls`; the new document carries only the scalar and depth cases, and the claims are on `graphitron_occurrence_argument_step`. I chose extending the keystone over pulling it in with `@withFacts`, since the new id cases are one more argument on the mutation it already states.
8. **Say that R1201 does not make this throwaway.** Adopted as a line under Relation to other items.

### Before handover

Consulted again on the implementation as first committed. What it raised and what was done with it:

1. **The key-column decode was still an expression** (a lambda local, and a stream over a list of ids), because the walk took its landing as one expression. Taken: the landing is statements, and the decode an `if` block or a loop.
2. **What an id that does not decode gives is decided in the emitter and written nowhere**, and differs from a parameter's decode, which refuses it. Partly taken: the reference row and a unit test now state today's behaviour; whether to refuse is raised above as a question for Alf or Filip.
3. **`reached` repeated `value`'s `instanceof Map` chain.** Taken: one chain, its last-step test an `AtLast`.
4. **One `lists` set carried two facts**, the lists to walk and whether the landing is one, split by position in five places. Taken for the outbox's `Leaf` and inside `FillEmitter`; `FillQuery.Landing` keeps one set.
5. **`FillEmitter`'s helper per fill** is the readability rule's own escape for an expression site, and the outbox inlining the same walk follows from its call site. No change.
6. **A `Retired vocabulary` section** was missing. Taken.
