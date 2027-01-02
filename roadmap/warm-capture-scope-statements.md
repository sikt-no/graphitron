---
id: R1315
title: "A large schema is captured again in a third of the time, by mending two statements"
status: Backlog
bucket: dx
priority: 3
theme: tooling
depends-on: []
created: 2027-01-02
last-updated: 2027-01-02
---

# A large schema is captured again in a third of the time, by mending two statements

## Goal

A `graphitron:dev` round on a large schema takes a fraction of the time it does today: on H2, reading a made-up schema of 200 units again took 35 s and takes 10 with two statements mended. Nothing else changes: the same facts come out.

## What was found, 2027-01-02

A *round* here is a schema captured again into the store that holds it, its documents read anew, as `ScaledSchemaFixture` makes them and `CapturedStore.recapture` reads them. Two statements look through far more rows than they need, and their cost grows faster than the schema. Both were mended in a throwaway copy, on trunk's code with H2 2.6.260:

| A round, H2 | As today | Mended |
|---|---|---|
| 80 units, in all | 8.1 s | 4.8 s, the first alone |
| 80 units, the document reader (`graphql-ast`) | 4.0 s | 0.5 s |
| 200 units, in all | 35 and 37 s | 9.8 s, both |
| 200 units, `graphitron_fetcher` | 385 ms | 27 ms |

1. **The interfaces in scope.** `GraphQLAstCapture.scope` finds the interfaces a touched type implements by `TYPE_NAME IN (types)`, and `types` is a union of two queries over the whole graph. H2 seems to run it again for each row. The mend fills the anchoring's scope table with the types and directives first, then reads the interfaces by a join on it.
2. **The fetchers that change side.** `Fetchers.producers` prunes with an `EXISTS` on the staged fetchers that names the type and the field but not the graph, the first column of the stage's key, so each fetcher looks through every staged row. Naming the graph is the mend. `Paths` has an `EXISTS` of the same shape on its staged join paths, 0 to 22 ms at 200 units, and is to name it too.

After a round of 40 units read three times the store held the same rows either way, timings aside. On SQLite (R1313) the second costs as much, 0.14 of a round's 4 s at 200 units and 0.5 at 400; the first does not show.

Not known: what a round costs on a consumer's own schema, where an edit touches one document and not all. Measure that before and after.

## Parts

Each lands alone: the interfaces, the fetchers with the join paths. Worth a third: whether a check can find the next such statement, one that reads a stage table by less than the front of its key. `RulePlanGateTest` looks for rows of another graph, and these read only their own.
