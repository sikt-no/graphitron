---
id: R1289
title: "Why an outbox target fails is decided from one stored resolution of the named table"
status: Backlog
bucket: architecture
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-21
last-updated: 2026-12-21
---

# Why an outbox target fails is decided from one stored resolution of the named table

## Goal

Whether a configured outbox target is valid, and why not, is decided from one stored resolution of the named table instead of from predicates two rules each write out. `graphitron_outbox_target_fault` holds the reason text the `OUTBOX_TARGET_INVALID` arms report, but its rule restates the predicates of the target rule (the table's resolved roles, its key, its first unfilled column). When this lands, those are stored once beside `graphitron_outbox_named_table`, and both the target rule and the fault rule filter the same rows, so the two cannot disagree on whether a target resolves. What an author sees does not change. Raised by `principles-architect` at R1129's handover (its follow-up 4).
