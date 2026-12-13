---
id: R1265
title: "An @outbox $result path reads through lists into arrays on every source, as an argument path does"
status: Backlog
bucket: feature
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-13
last-updated: 2026-12-13
---

# An @outbox $result path reads through lists into arrays on every source, as an argument path does

## Goal

An `@outbox` argMapping path reads through a list the same way whatever it starts from: each element gives its value and the key holds an array, one deep per list. Today that holds for an argument path (`input.links.bookingId.customer_id`) and for an `@mutation` field's list result, but a `$result` path on a `@service` field that steps through a list is refused (`ARGMAPPING_SOURCE_MISFIT`, "through a list, where a key holds one value"), because the emitter reads a service's value by one accessor per segment and never iterates. No documented reason backs the difference; it is a gap, not a rule. When this lands, `$result.items.id`, `$result.items.title` and, once R1263 lands, `$result.items.id.soker_id` give arrays on a `@service` field, with the argument form's rules for `null` elements and a `null` list on the way, and `outbox.adoc` states one list rule for every source instead of one per source. Asked by Alf, 2026-12-13, while revising R1263: "File a backlog item for consolidating this."
