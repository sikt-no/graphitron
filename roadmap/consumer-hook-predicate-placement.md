---
id: R1254
title: "A ruling says where a predicate a consumer hook asks is stated: on the class that owns the fact, or on the hook interface"
status: Backlog
bucket: architecture
priority: 6
theme: error-channel
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# A ruling says where a predicate a consumer hook asks is stated: on the class that owns the fact, or on the hook interface

## Goal

A page under `docs/manual/reference/` states where graphitron puts a predicate that a consumer's hook (a `FetcherErrorResponse` or `FetcherErrorLog`, say) is told to call, so the next such predicate lands in the right place without the question being argued again. The question came up with `OwnedConnections.isServiceControlled(env)`, which the hooks now call to tell whether a failure rolled nothing back. It is a public static on the `OwnedConnections` carrier, the class that owns the fact, and `runtime-api.adoc` § "Consumer hooks on `GraphitronRuntime`" (anchor `is-service-controlled`) documents it there, beside `ErrorRouter.describe`, the earlier public helper a hook calls on the class that owns its fact. The alternative is a static on the hook interface, generated beside it (`FetcherErrorResponse.isServiceControlled(env)`). The item that shipped the predicate recommended the carrier, since a static on the interface would be a second spelling of the same predicate. That recommendation was left open for Alf or Filip, and this item carries it until they rule. If they rule for the carrier, the ruling is written on `runtime-api.adoc` and nothing else changes. If they rule for the hook interface, the predicate moves and the `runtime-api.adoc` and `error-channel.adoc` passages that name `OwnedConnections.isServiceControlled` move with it.
