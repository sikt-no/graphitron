---
id: R1306
title: "A child list or connection whose participants each sit on a table of their own is loaded by the store"
status: Backlog
bucket: backlog
priority: 5
depends-on: []
created: 2026-12-26
last-updated: 2026-12-26
---

# A child list or connection whose participants each sit on a table of their own is loaded by the store

## Goal

A child list or connection under an interface or union whose participants each sit on a table of their own (`AddressOccupantsRecordPayload.occupant` and `.occupantsConnection` in sakila) is loaded by the store, the same keyed load per occurrence every other child read gets, instead of being excluded as `TABLE_PARTICIPANTS` and left to the walk. Today the store's child load reads participants only where a discriminator tells them apart on one table (`graphitron_occurrence_read_kind_exclusion_rule.sql`); the exclusion holds alike for a child under a table-bound row and a child under a record a producer handed. Split out of R1228's merged lift step, where handed children are generated per field and so leave such a field to the walk like any other excluded read.
