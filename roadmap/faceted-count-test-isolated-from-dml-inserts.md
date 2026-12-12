---
id: R1261
title: "The faceted content count holds when the DML reprojection test runs beside it"
status: Backlog
bucket: bug
priority: 6
theme: testing
depends-on: []
created: 2026-12-12
last-updated: 2026-12-12
---

# The faceted content count holds when the DML reprojection test runs beside it

## Goal

The verification build passes whatever order the test classes run in. Today `GraphQLQueryTest.allContentFaceted_countsOnlyRowsOfAKnownDiscriminatorValue` can fail when test classes run in parallel, which CI does with `-T 1C`: `DmlReprojectionExecutionTest` inserts two `content` rows and deletes them only in `@AfterEach`, so a faceted count over `content` taken in between sees them. It passes alone. Either the write test keeps its rows inside a transaction it rolls back, or the count reads rows the write test cannot reach; `docs/architecture/how-to/testing.adoc` § the state the JVM shares holds the rule a fix follows.
