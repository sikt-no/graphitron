---
id: R1226
title: "The emitted frame's routed connection arms run at the unit tier"
status: Backlog
bucket: testing
priority: 3
theme: runtime-connection
depends-on: []
created: 2026-12-01
last-updated: 2026-12-01
---

# The emitted frame's routed connection arms run at the unit tier

## Goal

A root frame rendered with `Connection.Routed` (the frame `FrameEmitter.render` emits for a tenant-routed root field, `@service` and DML alike) is compiled and called in `FrameEmitterTest`, so the order of its routed arms is pinned at the unit tier rather than only through sakila-example requests. `docs/architecture/how-to/testing.adoc` § "Unit tier" rules that every emitted unit runs at the unit tier. Today `FrameEmitterTest` has no `Connection.Routed` case. The tenant slot reads (`FrameEmitter.routedKey`) run before the `NoTenant` arms, before a connection is acquired and before the body is called. A read that throws reaches `FrameEmitter.failure`, which claims it under an outcome and surfaces it without one. The `Unreachable`, `Empty` and `Refuse` arms are reachable only through `TenantDivinedRoutingExecutionTest`. The cases: a throwing read under `NoTenant.Empty` reaches `failure` (claimed with an outcome, surfaced without one), with the Empty answer not returned and the body not called; and each `NoTenant` arm on a read that names no tenant. This probably needs a stub of the owned-connections class in `no.sikt.graphitron.emit.stub`. Raised by the principles-architect consult on the tenant-slot execution cases, which pin the same order end to end.
