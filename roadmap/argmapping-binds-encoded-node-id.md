---
id: R1217
title: "An argMapping binds a node id as sent with encoded(...)"
status: Spec
bucket: feature
priority: 5
theme: service
depends-on: []
created: 2026-11-30
last-updated: 2026-12-31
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
2. **Out of the node-id slot, at the one rule that defines it.** `graphitron_occurrence_node_id_slot_parameter_rule` leaves out a fill whose pair is `encoded(...)`. Every slot-keyed rule and defect reads that slot, so the parameter stops being a node-id slot everywhere at once: no `NODE_ID_RECORD` extraction, and no `NODE_ID_COLUMN_UNNAMED`, `NODE_ID_KEY_ARITY_EXCEEDS_SLOT` or other slot-keyed refusal on it.
3. **`AS_SENT`, not a new kind.** Out of the slot, `graphitron_occurrence_binding_extraction_rule` already gives the parameter `AS_SENT`, the value as it arrives, and the renderers already read that off the environment unchanged (`RoutineArgumentEmitter`, `ArgumentReads.value`): for a `@nodeId` argument that is the string the client sent. The rule's comment and `graphitron_occurrence_binding_extraction.extraction`'s column comment, which say a node id is never as sent, cite this ruling instead, and `NODE_ID_COLUMN_UNNAMED`'s guidance (which says to drop `@nodeId` to pass the id as sent) points at `encoded(...)`.
4. **Refusals.** The parameter's type is judged by the value-slot fit that already judges every value that is no node id (`graphitron_occurrence_value_slot`, `graphitron_type_arrival`): an `encoded(...)` pair is admitted there as no node id, so a parameter whose class an `ID` (or a list of them) does not arrive as is `PARAMETER_MISMATCH` at a `@service`, and the routine fit's own mismatch at a `@routine`. Two refusals are new, both on the pair, in `graphitron_argmapping_pair_defect`:
   - `encoded(...)` around a path not ending on a `@nodeId`: the marker only means something for an id.
   - steps past the id inside it (`encoded(input.sakId.sak_id)`): a column is the decoded form.
5. **Emission.** None new: `AS_SENT` is already rendered by the store-side binding renderers. The test proves the string arrives unchanged.
6. **Docs.** `docs/manual/reference/directives/service.adoc` and `routine.adoc` (the `argMapping` sections) and `nodeId.adoc` gain the form, and the rule that a node id reaches a parameter only decoded or as a named column gains its third, explicit form.

## Tests

- A fact document with a `@service` binding `encoded(...)` and the decoded record of the same argument, pinning `AS_SENT` beside `NODE_ID_RECORD` for the same argument and no slot-keyed defect on the encoded parameter; the two pair refusals and a `PARAMETER_MISMATCH` for an encoded id at an `Integer` parameter as defect rows.
- An execution test: the service receives the exact string the client sent and the decoded record, for a single id and a list.
- The same for a `@routine` with a `varchar` parameter.

## Reviewer findings

Spec → Ready review (session_01WkW2JEx1vP9zaxfdD1U8o5), 2026-11-30: request revisions, question 2.

Question 1 holds: a `@service` or `@routine` can take one `@nodeId` argument twice, decoded and as the client sent it, by writing `encoded(...)` in `argMapping`, so a service handing the id on stops re-encoding it. Every relation, class and page the plan names exists as named.

1. **A second kind for what `AS_SENT` already is.** `AS_SENT` is "the value as it arrives", and its renderers read the argument off the environment unchanged (`RootReadEmitter.argumentReads`, `ArgumentReads.value`); for a `@nodeId` argument that value is the string the client sent. Plan step 2's `NODE_ID_ENCODED` would render the same thing under another name. Either say what reader treats the two differently, or let an `encoded(...)` pair's parameter take `AS_SENT`, amending the rule's comment and the column comment, which say "never the id as sent", to cite the new ruling.
2. **Where an `encoded(...)` pair leaves the node-id path is unstated.** `graphitron_occurrence_node_id_slot_parameter_rule` takes every `ARGUMENT` fill landing on a `@nodeId` element, whatever its pair says. `graphitron_occurrence_binding_extraction_rule` tests that slot before anything but a scalar component, so the parameter would take `NODE_ID_RECORD`, and the slot-keyed refusals, `NODE_ID_COLUMN_UNNAMED` among them, would fire on the `String` parameter the form exists to fill. Say where the pair's flag is read: the slot rule excludes an encoded pair, or the extraction decides it ahead of the slot and every slot-keyed defect skips it. The answer moves the extraction, the refusals and the defects together.
3. **The type refusal may already exist.** Once the parameter is no node-id slot, an `ID` argument reaching a parameter is fitted by the value-slot rules (`graphitron_occurrence_value_slot`, `graphitron_type_arrival`), which already refuse a parameter whose class nothing arriving fits. Plan step 3's second refusal ("not `String`") should be that fit's verdict and name its defect, or say why the fit does not cover it; a check of its own beside it is a second judgement of one question.

Ready once the plan says which kind the parameter takes and where an encoded pair leaves the node-id slot and its defects.

Round 2 (session_01WkW2JEx1vP9zaxfdD1U8o5), 2026-11-30: sign off. The encoded pair leaves the node-id slot at the one rule that defines it, takes the existing `AS_SENT`, and is typed by the value-slot fit's `PARAMETER_MISMATCH`, which the routine fit raises too; only the two pair refusals are new. Non-blocking: if the value-slot fit or its mismatch rules exclude node ids by a test other than the slot relation, step 4's "admitted there as no node id" adjusts that test as well.

## Pulled back to Spec, 2026-12-31

Was Ready; pulled back because the plan no longer matches the tree (Alf, 2026-12-31: "we should pull all stale ready items back to spec at least"). Found by reading the plan against the code, not by running anything. The goal stands. What a revision has to answer before a new sign-off:

A light revision. Step 4 puts both refusals in `graphitron_argmapping_pair_defect`, which is gone; pair defects are now arms of `graphitron_argmapping_pair_entry_defect_rule.sql`. And the plan says no emission is new and tests a `@routine`, while the walk still parses a `@routine`'s argMapping (`RoutineDirectiveResolver`): say whether that half waits on R1228's routine nodes or the walk's parser must tolerate the form until it goes.
