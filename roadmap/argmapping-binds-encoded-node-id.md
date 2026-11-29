---
id: R1217
title: "An argMapping binds a node id as sent with encoded(...)"
status: Spec
bucket: feature
priority: 5
theme: service
depends-on: []
created: 2026-11-30
last-updated: 2026-11-30
---

# An argMapping binds a node id as sent with encoded(...)

## Goal

A `@service` or `@routine` can receive a `@nodeId` argument both as the id the client sent and as its decoded value, in two parameters, by naming the encoded form explicitly in `argMapping`:

```graphql
argMapping: "sak: input.sakId, sakIdTekst: encoded(input.sakId)"
```

`sak` binds the decoded record (or `input.sakId.sak_id` one key column), as today, and `sakIdTekst` binds the opaque string the client sent. Today a node id reaches a parameter only decoded, so a service that must pass the id on as the client knows it (an outbox event, a log line, a call to another subgraph) has to re-encode it and can drift from the encoder.

The marker is explicit because the Java type cannot decide: a `String` parameter could equally mean a key column of type text, which is why a node id never reaches a parameter as sent today (`NODE_ID_COLUMN_UNNAMED`). Alf chose the `argMapping` marker over a carrier type or a type-driven rule (2026-11-30); it covers a `@routine`, whose parameters are SQL types, the same way as a `@service`.

## Plan

1. **Grammar.** `encoded(<path>)` is a value of an `argMapping` pair, wrapping a path that ends on a `@nodeId` argument or input field. Captured beside the existing pairs (`GraphitronArgMappingPairs`, `graphitron_argmapping_pair` / `graphitron_argmapping_step`) as a flag on the pair, not a new relation. The LSP's `argMapping` parser and completions (`graphitron-lsp` `ArgMapping`, `ArgMappingCompletions`) learn the form.
2. **Extraction.** The bound parameter's extraction is a new kind in `graphitron_occurrence_binding_extraction`, `NODE_ID_ENCODED`, stated by the rule that states `NODE_ID_RECORD` today: the value is the argument's wire string, unchanged. A list-valued `@nodeId` under `encoded(...)` binds the list of strings.
3. **Refusals.**
   - `encoded(...)` around a path not ending on a `@nodeId`: refused, the marker only means something for an id.
   - The parameter's type is not `String` (a `List<String>` for a list, a text type for a routine parameter): refused, naming the expected type.
   - Path steps past the id inside `encoded(...)` (`encoded(input.sakId.sak_id)`): refused, a column is the decoded form.
4. **Emission.** The store-side binding renderers read the new kind and pass the argument's value as read from the environment, before decoding; nothing is emitted through the walk.
5. **Docs.** `docs/manual/reference/directives/service.adoc` and `routine.adoc` (the `argMapping` sections) and `nodeId.adoc` gain the form, and the rule that a node id reaches a parameter only decoded or as a named column gains its third, explicit form.

## Tests

- A fact document with a `@service` binding `encoded(...)` and the decoded record of the same argument, pinning both extraction rows; the three refusals as defect rows.
- An execution test: the service receives the exact string the client sent and the decoded record, for a single id and a list.
- The same for a `@routine` with a `varchar` parameter.

## Reviewer findings

Spec → Ready review (session_01WkW2JEx1vP9zaxfdD1U8o5), 2026-11-30: request revisions, question 2.

Question 1 holds: a `@service` or `@routine` can take one `@nodeId` argument twice, decoded and as the client sent it, by writing `encoded(...)` in `argMapping`, so a service handing the id on stops re-encoding it. Every relation, class and page the plan names exists as named.

1. **A second kind for what `AS_SENT` already is.** `AS_SENT` is "the value as it arrives", and its renderers read the argument off the environment unchanged (`RootReadEmitter.argumentReads`, `ArgumentReads.value`); for a `@nodeId` argument that value is the string the client sent. Plan step 2's `NODE_ID_ENCODED` would render the same thing under another name. Either say what reader treats the two differently, or let an `encoded(...)` pair's parameter take `AS_SENT`, amending the rule's comment and the column comment, which say "never the id as sent", to cite the new ruling.
2. **Where an `encoded(...)` pair leaves the node-id path is unstated.** `graphitron_occurrence_node_id_slot_parameter_rule` takes every `ARGUMENT` fill landing on a `@nodeId` element, whatever its pair says. `graphitron_occurrence_binding_extraction_rule` tests that slot before anything but a scalar component, so the parameter would take `NODE_ID_RECORD`, and the slot-keyed refusals, `NODE_ID_COLUMN_UNNAMED` among them, would fire on the `String` parameter the form exists to fill. Say where the pair's flag is read: the slot rule excludes an encoded pair, or the extraction decides it ahead of the slot and every slot-keyed defect skips it. The answer moves the extraction, the refusals and the defects together.
3. **The type refusal may already exist.** Once the parameter is no node-id slot, an `ID` argument reaching a parameter is fitted by the value-slot rules (`graphitron_occurrence_value_slot`, `graphitron_type_arrival`), which already refuse a parameter whose class nothing arriving fits. Plan step 3's second refusal ("not `String`") should be that fit's verdict and name its defect, or say why the fit does not cover it; a check of its own beside it is a second judgement of one question.

Ready once the plan says which kind the parameter takes and where an encoded pair leaves the node-id slot and its defects.
