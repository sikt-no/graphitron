---
id: R1242
title: "A field marker on a union, interface or @service field reads with the voucher"
status: Backlog
bucket: feature
theme: service
depends-on: []
created: 2026-12-08
last-updated: 2026-12-08
---

# A field marker on a union, interface or @service field reads with the voucher

## Goal

A field marker on a field returning a union or an interface, and on a field a `@service` of its own answers, reads that field with the voucher, and `VOUCHER_GUARD_TARGET_UNSUPPORTED`, the deferral that refuses both today, is shed. A union's or an interface's participants each run a statement of their own, which the walk does not yet run on the vouched key (`MultiTablePolymorphicEmitter`), and a service's call does not yet receive the voucher's connection. `GraphitronSchemaBuilder.requireVouchedRoutesBatched`, which fails generation where a routed field classifies to any leaf but the batched table field, widens with each leaf that learns the voucher step.
