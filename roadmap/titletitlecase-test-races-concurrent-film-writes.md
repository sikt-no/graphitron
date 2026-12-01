---
id: R1227
title: "GraphQLQueryTest reads every film while concurrent test classes insert and delete films, so its titleTitlecase case fails on a film gone between two queries"
status: Backlog
bucket: bug
priority: 3
theme: testing
depends-on: []
created: 2026-12-01
last-updated: 2026-12-01
---

# GraphQLQueryTest reads every film while concurrent test classes insert and delete films, so its titleTitlecase case fails on a film gone between two queries

## Goal

`GraphQLQueryTest.films_titleTitlecase_withCollidingMultisetSibling_bothResolve_noMappingException` passes in every full `mvn install -Plocal-db`, whatever other test classes write to `film` at the same time. Test classes in `graphitron-sakila-example` run four at a time (`junit-platform.properties`), and several of them insert and remove films in the shared sakila database (`DmlBulkMutationsExecutionTest`, `NestedInputDmlExecutionTest`, `SingleRecordPayloadDmlTest`, the outbox tests and others). The case selects every film, and `FilmService.titleTitlecase` then reads the titles in a second query. A film another class removes between the two queries comes back with a null `titleTitlecase`, and `List.contains(null)` on the case's `List.of(...)` throws a `NullPointerException` at `GraphQLQueryTest.java:786`.

Seen once, during R1211's Done-gate verification build (2026-12-01): 1 error in 1824 tests. The class passed when run alone, and on a resumed build from `graphitron-sakila-example`. A likely fix narrows the query to the seeded films, or has the assertion tolerate rows it did not seed. Either way the case keeps the multiset alias collision it exists to pin. Check first whether other whole-table reads in the module share this exposure.
