---
id: R1246
title: "@asFacet on batched child connections and table-interface connections, with the referenced row on each facet value"
status: Backlog
bucket: feature
priority: 4
theme: pagination
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# @asFacet on batched child connections and table-interface connections, with the referenced row on each facet value

## Goal

An `@asFacet` argument works on a child connection batched over its parents (an `@asConnection` field on a `@table` type reached through `@reference`) and on a connection over a single-table interface with `@discriminate`, both refused today with `FACETED_CONNECTION_UNSUPPORTED`; and a facet value can carry the row its key references, so a client gets a display name beside the count without a second round trip. Origin: [issue 597](https://github.com/sikt-no/graphitron/issues/597).
