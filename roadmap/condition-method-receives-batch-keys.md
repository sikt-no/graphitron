---
id: R1231
title: "A condition method on a batched child can receive the batch parent keys"
status: Backlog
bucket: feature
priority: 4
theme: pagination
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# A condition method on a batched child can receive the batch parent keys

## Goal

A batched child fetch whose target sits behind a `condition:` first hop, more than one hop from the parent, or inside a recursive view can be restricted to its batch by the author's own condition method, which receives the batch's parent keys. (A *batched child fetch* is a `@splitQuery` field or a child connection, resolved with one statement per batch of parents.) Today the method sees only the table aliases, so it cannot place `subjekt_id = ANY(?)` inside the source, and Postgres builds the whole view before joining it to the `VALUES` table of the batch's keys. Requested in sikt-no/graphitron#592 (item 2), where that costs about 2 to 4 s per batch against about 0.1 s restricted.

## Notes for the Spec

- R1230 adds the generator-side restriction for batches keyed on the target's own columns (the target lift); this item covers every shape that one cannot reach, which per #592's quoted statement probably includes the reporter's own field.
- Placement: per `docs/architecture/reference/code-generation-triggers.adoc` § Bind, the keys are a value graphitron fills into the call's parameters (the store states a call's fills in `graphitron_occurrence_call_parameter`), beside the jOOQ context, not a new injection arm in `ArgCallEmitter`. R11 (`DSLContext` on `@condition` methods) is the neighbouring fill.
- Open design questions: the parameter's Java shape (`Field<K[]>` against `Collection<K>`), composite keys, and what the method may assume about the keys (a superset is safe because the `VALUES` join stays exact and still pairs rows to parents).
- Owes the `@condition` reference page in the same change.
