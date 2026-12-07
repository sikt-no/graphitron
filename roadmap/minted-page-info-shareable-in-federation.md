---
id: R1240
title: "A minted PageInfo is shareable in a federated graph"
status: Backlog
bucket: bug
theme: codegen-correctness
depends-on: []
created: 2026-12-07
last-updated: 2026-12-07
---

# A minted PageInfo is shareable in a federated graph

## Goal

In a federation-linked graph, the `PageInfo` Graphitron mints for a connection carries `@shareable`, and the link imports it, so two Graphitron subgraphs that both page connections compose without either author declaring `PageInfo`. Today each subgraph mints `PageInfo` with no `@shareable`, and composition refuses the supergraph with `INVALID_FIELD_SHARING` on every `PageInfo` field. The sakila-example issuing and accepting fixtures, composed in CI, declare `PageInfo @shareable` themselves to work around it; they drop that declaration when this lands, and the voucher how-to's sentence that a `PageInfo` both subgraphs page connections with is `@shareable` on both goes with it. Found composing those fixtures for R1207.
