---
id: R1243
title: "The vouched-for order is stored once, at graph grain"
status: Backlog
bucket: architecture
theme: model-cleanup
depends-on: []
created: 2026-12-08
last-updated: 2026-12-08
---

# The vouched-for order is stored once, at graph grain

## Goal

The order of a voucher's vouched-for components in `ConnectionKey.VouchedFor` is stored once, at graph grain, and every reader reads it: today `AcceptVouchedForQuery` (and so `ConnectionKeyShape.read`) and `EntityKeyQuery` each derive "the first accepting type by name" in their own SQL, so they can drift apart silently. A test shows the shape and the dispatch agree on `scenarios/voucher-accept-two-orders`. This is the rest of R1208's substance, which R1207 absorbed and delivered only in part.
