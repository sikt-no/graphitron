---
id: R1276
title: "Is a field's own accessor path an implicit argMapping entry?"
status: Backlog
bucket: architecture
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-16
last-updated: 2026-12-16
---

# Is a field's own accessor path an implicit argMapping entry?

## Goal

Decide whether a field's own accessor path and a `@construct` entry's accessor landing are one fact, and if so store them once. Today two relations state "the members called on a class, from a start class, to reach a value", both through the one resolver `AccessorChains`: `graphitron_accessor_path` with its steps, the `ACCESSOR` subtype of a field occurrence's path (one member found by the field's own name, or a pass-through), written a depth at a time in `occurrence-depths` because the class it reaches is the next depth's object source; and `graphitron_argmapping_landing_accessor` with its steps, where a construct entry's right-hand side lands under an object parent (a chain of names), written at `occurrence-bindings`. Their grains differ (one per occurrence and need, one per entry and construct occurrence), and their shapes match. The question is whether a field's path is an implicit argMapping entry, its name naming a member, so that a field's path and a construct's landing become rows of one relation, and what the depth staging of the path requires of that relation, since its readers in the depths cannot read anything written at `occurrence-bindings`. Nothing changes for a consumer; the payoff is one accessor-chain fact instead of two.
