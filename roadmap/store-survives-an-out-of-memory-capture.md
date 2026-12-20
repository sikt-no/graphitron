---
id: R1287
title: "A capture that runs out of memory leaves its store open for the graphs after it"
status: Backlog
bucket: bug
priority: 4
theme: model-cleanup
depends-on: []
created: 2026-12-20
last-updated: 2026-12-20
---

# A capture that runs out of memory leaves its store open for the graphs after it

## Goal

A capture that exhausts the heap fails that graph and leaves the store usable for whatever reads or captures next, in the dev loop and in any run capturing several graphs into one store. Today H2 answers an `OutOfMemoryError` inside a statement by shutting the database down, so every later capture into the same store fails with "Database is already closed", and a statement that wrote hundreds of millions of rows spins for minutes in its rollback and hides the first error (seen in the fs-plattform capture spike behind R1284 and R1285). Whether the store is reopened from its file, how an in-memory store loses less than everything, and what the dev loop does with its state, are this item's to settle.
