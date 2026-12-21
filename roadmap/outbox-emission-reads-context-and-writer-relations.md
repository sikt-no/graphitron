---
id: R1288
title: "The outbox emitter reads begin messages and transaction owners from the store instead of assembling them in Java"
status: Backlog
bucket: architecture
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-21
last-updated: 2026-12-21
---

# The outbox emitter reads begin messages and transaction owners from the store instead of assembling them in Java

## Goal

The outbox emitter reads what the store already states instead of deriving it again in Java. Today `OutboxQuery` assembles an applied begin message from the field's raw `@outbox` messages by ordinal, filters `BEGIN` out of its `Row` after the fetch and splits the coordinate on `.`; `OutboxQuery.services`/`coordinates` and `ServiceEmission.serviceControlled` derive a field's producer kind and transaction owner, which `graphitron_occurrence_mutation_writer` states; and `TypeFetcherGenerator` keeps `producer() instanceof Write/Service` filters. When this lands, the begin read is driven from `graphitron_outbox_context` with its keys as a nested `MULTISET`, the message queries say `outcome <> 'BEGIN'`, and producer kind and transaction owner are read from the writer relation, so each of these facts has one derivation, in the store. Nothing an author or consumer sees changes. Raised by `principles-architect` at R1129's handover (its follow-ups 2 and 3), which landed the context relation and the writer relation this reads.
