---
id: R1301
title: "A lift row states where its path starts, so a start hop not found is not read as starting at the key table"
status: Backlog
bucket: backlog
priority: 5
depends-on: []
created: 2026-12-26
last-updated: 2026-12-26
---

# A lift row states where its path starts, so a start hop not found is not read as starting at the key table

## Goal

A lift row's path is read from the hop its `start_position` names, and a NULL there means two things today: start at the key's table, every step a hop (the rule's first two arms write `CAST(NULL AS INT)`), and the start hop was not found (the third arm's `ck.position` comes from a LEFT JOIN). `LiftQuery` coalesces both to the first reading, so a third-arm row whose start hop is missing walks hop 0 again from the target and emits wrong SQL without a word. When this lands the rule states the start for every row it writes, so a start that cannot be found writes no row or a defect, and the emitter reads the start instead of guessing it. Found while emitting a payload's fields from the store: it is why the handed rule's third arm could not take a given start.
