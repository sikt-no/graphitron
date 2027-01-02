---
id: R1314
title: "The gates read the store's SQL one way, and not through H2's spelling of it"
status: Backlog
bucket: cleanup
priority: 6
theme: testing
depends-on: []
created: 2027-01-02
last-updated: 2027-01-02
---

# The gates read the store's SQL one way, and not through H2's spelling of it

## Goal

The code that reads the fact store's own SQL, its rules and views, exists once for each question it answers, sits beside its only users, the tests, and does not depend on how H2 spells a stored view. Somebody changing a gate then has one place to change, and the gates keep their meaning whichever engine the store runs on (R1313).

Nothing changes for a consumer: no fact, no generated file, no message.

## What was found, 2027-01-02

The trial of SQLite (R1313) showed what the gates take from H2 itself, and looking through the code around them showed the rest:

- **`ViewReferences` is production code that only tests call.** It is 594 lines in `graphitron-model`'s main source. Half of its question, *where* in a query a relation is read (`readBy`, `Enclosure`, `Position`), is asked by `ViewReferencesTest` alone. The gates use the names of the relations.
- **It knows a relation by H2's spelling.** H2 stores a view's text with `"PUBLIC".` before each relation, and that prefix is what tells a relation from an alias. So `StageRuleFiles.withViews` creates a view of each rule in a store only to read it back in that spelling, with the parameters cut out by three regular expressions. `ViewCensusReport` scans for names besides, since a statement built in Java has no prefix.
- **jOOQ's parser does not need that.** Over the 20 views and 566 rules, read from our own files, all 586 parse. Taking a name for a relation where the store holds one by that name, and no common table expression in the query takes it, gives the same relations as today for all 586. On SQLite the same change took `ViewReferencesTest` from 19 failing tests to one.
- **SQL is scanned by hand in several places.** Skipping strings and comments is written out in `RuleText.cut`, `RuleText.templated` and `RuleText.replanning` beside the helper in the same class that does it, and again in `RuleArms`, `RuleCteGateTest` and `ViewComplexityTest`.

## Parts

Each part stands alone and can land alone, in this order:

1. **A relation is told by its name, not by H2's prefix.** `ViewReferences` asks the store which relations it holds.
2. **What only tests use moves to the tests,** and the positions go, with the tests of them, unless the spec finds a reader that is coming.
3. **The gates read the rule files themselves,** and `withViews` goes where a gate wants only names. Not yet tried: whether jOOQ's parser takes a rule's `?1` as it stands. A gate that wants a plan or a view's columns still needs the view.
4. **One way to skip strings and comments in our own SQL.** `ReaderSql` stays apart: it refuses SQL written by others, and must not loosen because a test needed something.

Tests that assert H2's wording are R1304's.
