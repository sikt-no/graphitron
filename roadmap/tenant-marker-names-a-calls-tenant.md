---
id: R1262
title: "@tenant names a call's tenant, and $tenant in an argMapping retires"
status: Backlog
bucket: architecture
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-13
last-updated: 2026-12-13
---

# @tenant names a call's tenant, and $tenant in an argMapping retires

## Goal

A schema author names the value a call runs on as its tenant in one way: `@tenant` on the argument or input field that carries it, whatever directive makes the call. The `$tenant: <path>` entry in a `@service`'s `argMapping` retires, and the manual stops calling it the preferred form and `@tenant` due for removal (Alf, 2026-12-13: "$tenant in argMapping was a bad idea"). The marker stays on the value itself, so one value has one name for its role however many calls take it.

## What it starts from

`tenant.adoc`, `service.adoc` § argMapping and `tenant-scoping.adoc` state today that `$tenant` is preferred and `@tenant` is due for removal; `TENANT_NAMED_TWICE` refuses the two naming different values for one call. R1228's node "A Query-root routine read in a tenant graph is routed" extends `@tenant` to a Query-root `@routine`, so the marker is the form that node lands, whichever this item decides for `$tenant`'s uses.

## Open for Spec

* What happens to a schema that writes `$tenant` today: refused with a code naming the marker as the fix, or read as the marker for a deprecation window.
* Which store relations and rules read the `$tenant` pair, and whether `TENANT_NAMED_TWICE` goes with it.
* The manual pages above, rewritten to state the marker alone.
