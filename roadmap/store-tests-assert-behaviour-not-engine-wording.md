---
id: R1304
title: "Store tests assert what the store does, not how H2 words it"
status: Backlog
bucket: testing
priority: 6
theme: testing
depends-on: []
created: 2026-12-26
last-updated: 2026-12-26
---

# Store tests assert what the store does, not how H2 words it

## Goal

A test of the fact store fails when the store does something wrong, and not when H2 spells a message or names a statement another way. An H2 upgrade then shows the behaviour that changed, instead of a list of tests to reword.

## What was found, 2026-12-26

A trial ran the store on another engine with the same facts coming out: every fact document's claims held. Of the 1,493 tests in `graphitron-model`, 94 still failed, and many of those read had tested the engine's words:

- **The statement kind.** Tests of what a recapture writes count rows under keys such as `MERGE SQL_COLUMN`. What they mean is that one row changed and no other. `DocumentStateCaptureTest`, `FederationCaptureTest`, `CatalogRecaptureTest`, `GraphitronEntryStageTest`, `WarmStartRefreshTest`, `StoreEntriesTest`.
- **The text of a refusal**, where the test is about which constraint refused the row. `OccurrenceSourceConstraintTest`, and the tests that look for "Referential integrity".

## Scope

Tests whose subject is H2 stay as they are: the plan gates, the statistics and selectivity tests, the statement cache, the console. A row count that tells an insert from an update on purpose keeps that distinction, named for what happened to the row.

Take the tests in one family at a time, and only with a gain in what the test says; R1160 is rebuilding the test strategy and owns where a store test belongs.
