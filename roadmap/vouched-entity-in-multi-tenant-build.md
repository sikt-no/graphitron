---
id: R1239
title: "A vouched entity in a multi-tenant build"
status: Backlog
bucket: feature
theme: service
depends-on: []
created: 2026-12-07
last-updated: 2026-12-07
---

# A vouched entity in a multi-tenant build

## Goal

An accepting subgraph built with a `<tenantColumn>` can take vouchers: `@accept` is no longer refused
there (`VOUCHER_ACCEPT_WITH_TENANT_COLUMN`), and a type-marked entity reached through `_entities` is
read on a connection chosen by both its tenant and its voucher. Today the entity dispatch's tenant
routing names, per key alternative, where a representation's tenant is read (`Source.KeyColumn`) and
groups the representations per tenant; under a type marker it gains a source reading the
representation's voucher beside it, and the key it chooses is the vouched key the pending loads
register under. The `@requiresVoucher` spec describes this path, but the refusal keeps every valid
schema off it, so the source was not built with the type marker: code no test can reach would have been
emitted. Lifting the refusal is the work, and the routing source comes with it.
