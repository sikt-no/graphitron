---
id: R1281
title: "A write payload field can read metadata of the operation"
status: Backlog
bucket: architecture
priority: 5
theme: mutation-write
depends-on: []
created: 2026-12-18
last-updated: 2026-12-18
---

# A write payload field can read metadata of the operation

## Goal

A schema author can declare a field on a write's payload that reads metadata of the write operation itself, such as how many rows an UPDATE touched or which keys matched no row (`updatedCount: Int`), and graphitron fills it. Today such a field is not expressible as a need: a payload field is a re-read of rows, a node id or an errors field, and any other scalar under a write's payload is refused by `WRITE_RESULT_HOLDS_ONLY_KEYS`. The write's statement shape is chosen when graphitron produces the query, so it can fill a record of graphitron's own with the rows it returned and what the operation reported, inside the write's transaction, the payload's fields reading that record after the commit. The precedent is the connection's `totalCount`: a position in a graphitron-built type that each producing occurrence fills. Split out of R1228's UPDATE slice by Alf on 2026-12-18, where a write is made an ordinary producer entering the general need chain first.
