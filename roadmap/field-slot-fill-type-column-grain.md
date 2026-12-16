---
id: R1271
title: "Whether a slot fill type stored at the field, collapsing its nesting occurrences, keeps the finest-grain rule"
status: Backlog
bucket: architecture
priority: 6
theme: error-channel
depends-on: []
created: 2026-12-16
last-updated: 2026-12-16
---

# Whether a slot fill type stored at the field, collapsing its nesting occurrences, keeps the finest-grain rule

## Goal

The fact store states the Java type each field fills a slot with in `graphitron_field_slot_fill_type`, with one arm per source: `LITERAL`, a text a `@construct` writes, which is a definition-level fact, and `COLUMN`, a column of the parent's row under a nesting occurrence, which is stored with `SELECT DISTINCT` at the nesting field and so collapses what varies per occurrence. `fact-model.adoc` #grain (Alf, 2026-11-13) says a fact is stored at its finest grain and a coarser reader collapses it. When this lands, Alf and Filip have ruled whether the field-level collapse of the `COLUMN` arm is acceptable because both of its readers (`graphitron_construct_component` and `NESTING_SLOT_TYPES_DIFFER`) report at the field, and the page states the ruling. If it is not acceptable, the `COLUMN` arm moves to per-occurrence grain and the readers collapse it. The question was raised by the `principles-architect` at the handover of R1266, which shipped the relation, and was left open there for this ruling.
