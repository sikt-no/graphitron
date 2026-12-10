---
id: R1250
title: "On owned connections the consumer can enrich the DSLContext Graphitron creates with data and jOOQ listeners"
status: Backlog
bucket: feature
priority: 3
theme: runtime-connection
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# On owned connections the consumer can enrich the DSLContext Graphitron creates with data and jOOQ listeners

## Goal

On owned connections, where Graphitron creates the `DSLContext` itself and takes only `Settings`, a consumer can still put request data on the context and attach jOOQ listeners to it, through a hook that sees each `DSLContext` Graphitron creates; services that read the authenticated user from `ctx.data()` and listeners a consumer relies on keep working when the consumer moves off the escape hatch. Origin: [issue 586](https://github.com/sikt-no/graphitron/issues/586).
