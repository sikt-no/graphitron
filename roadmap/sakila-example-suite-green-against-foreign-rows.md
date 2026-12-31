---
id: R790
title: "Nothing fails a sakila test that commits a row"
status: Backlog
bucket: cleanup
priority: 3
theme: tooling
depends-on: []
created: 2026-08-21
last-updated: 2026-08-21
---

# Nothing fails a sakila test that commits a row

## Goal

A test in `graphitron-sakila-example` that commits a row to the shared database fails the build. The module's classes run four at a time against one PostgreSQL database, and what keeps one class from reading another's rows is a rule: every writer runs in a transaction that is never committed (Alf, 2026-12-16, `3f1586e`), through `SakilaDatabase.rolledBackDsl()` or a database the test seeds for itself. Nothing holds that rule today, so the next test written with a plain connection brings back the failures it ended, one run in five and on a class that did nothing wrong.

Re-specified on 2026-12-31 (Alf). The item was filed to seed adversarial rows during the run, so that a reader asserting what a table holds would fail every time instead of now and then. That detector answered rows other classes committed, and none does any more: the readers were made robust as well (`4193bf1`). What is left of its subject is the rule itself.

## What to settle at Spec

* **How a commit is seen.** Either a guard over the sources (a test opens a writing connection only through `SakilaDatabase.rolledBackDsl()` or a database of its own, in the mould of the module's other source guards), or a check on the database (the seeded tables hold what the seed holds when the suite ends). The first names the offending test and the second catches a write no scan foresaw; say which, or both.
* **The three classes that write `secure_note`.** They commit, and row-level security hides their rows from every other class. State them as the exception with its reason, or move them to a transaction that is not committed.
* **`testing.adoc`.** Whether it states the rule, and that a test asserts only what it controls; if not, the sentence goes in with the guard.
