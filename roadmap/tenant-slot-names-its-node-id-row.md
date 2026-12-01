---
id: R1223
title: "A tenant slot past a node id names the node-id row it rests on, so the connection read stops re-deriving its node type"
status: Backlog
bucket: cleanup
priority: 4
theme: runtime-connection
depends-on: []
created: 2026-12-01
last-updated: 2026-12-01
---

# A tenant slot past a node id names the node-id row it rests on, so the connection read stops re-deriving its node type

## Goal

A tenant-routed root `@service` reads its tenant out of a node id the same way whether the author wrote the tenant's location (`$tenant: pick.film.film_id`) or graphitron found it (a node id whose key holds the tenant column). Both rest on one stored fact: the node-id occurrence row the slot sits on. Today that is not quite so. A *tenant slot* is one value a call's tenant is read from, recorded in `graphitron_occurrence_tenant_slot`. `ConnectionQuery.read` works out which node a slot past a node id decodes as by taking `min(node_type_name)` from `graphitron_occurrence_node_id` by coordinate and key position. It does not read the row the slot rests on. That gives the right answer only because another stage refuses a routed slot over an id of several node types (the `several_types` arm of the connection rule). Nothing changes for a consumer. The generator stops leaning on an invariant a different stage enforces.

The two arms differ in what they store today. A NODE_ID_KEY slot already points at its exact row: `graphitron_occurrence_tenant_slot_node_id_key` carries `(coordinate, bound, position)` with a foreign key onto `graphitron_occurrence_node_id`. An AUTHORED slot points at its `graphitron_occurrence_binding_tenant` row. That row has a `key_position`, but its `bound` is the tenant binding's own spelling (`<call> tenant`), not the node's table, so it names no node-id row. Joining only the NODE_ID_KEY subtype would drop the node type for the AUTHORED arm. `FrameConnections.slotRead` would then pass the encoded id through as the tenant, silently. The fix is therefore model-side. Each slot past a node id states the node-id row it rests on, in both arms, either through the node's bound carried on the authored arm or through a slot-to-node relation the occurrence-tenants stage writes. `ConnectionQuery` then joins that one fact.

Open question for Alf and Filip, to settle at Spec: does the `several_types` refusal cover the AUTHORED arm too? The tenant-scoping how-to documents it for a slot graphitron finds. A `$tenant` path past an id of several node types has no stated answer. No execution fixture covers an AUTHORED slot past a node id today (`Query.filmByTenantKey` in the `defects/tenant-node-id-column-unnamed` fact document is the shape). The item adds one, with a malformed id answering the decode failure.

Split out of R1211, whose re-scope found this while checking the store read against the AUTHORED arm.
