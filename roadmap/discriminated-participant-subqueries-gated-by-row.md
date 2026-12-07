---
id: R1237
title: "Discriminated-interface participant subqueries run only for rows of that participant"
status: Backlog
bucket: bug
priority: 3
theme: interface-union
depends-on: []
created: 2026-12-07
last-updated: 2026-12-07
---

# Discriminated-interface participant subqueries run only for rows of that participant

## Goal

A query over a single-table discriminated interface (an interface whose `@table` holds rows of every implementing type, told apart by an `@discriminate(on:)` column) computes each participant type's correlated subqueries only for rows whose discriminator value is that participant's. Today every participant's subqueries run for every row and the results for the other types are thrown away in Java, so the cost grows with the number of participants rather than with the data a row actually needs. Reported in [issue 595](https://github.com/sikt-no/graphitron/issues/595): an interface with 19 participants, each with two object fields read through a `@reference` condition hop, ran 38 subqueries per row and discarded 36. Answers stay as they are; only which subqueries execute changes.

## What happens today

Every query over such an interface (the root launcher, the child twin, the service single-table-interface fetcher, the DML discriminated follow-ups) builds its select list in `DiscriminatedTableFragments.fieldsList`, which adds each participant's `$project(...)` output (the participant type's projection unit, the generated method that turns a selection into select terms) to one shared field list. The gates there are Java-side selection checks ("was this field selected under `... on T`"), not SQL predicates, so once two inline fragments are selected both participants' subqueries land in the statement unconditioned. The lift path does the same through its own per-participant `$project` call in `LiftEmitter`.

One case is already right: a participant scalar read one `@reference` hop off the base is lowered in `LauncherCommands.crossTableTerms` to a `SelectTerm.ScalarSubselect` whose `gate` (`ParentColumnEquals`) ANDs `<base>.<discriminator> = <value>` into the subselect's WHERE. Everything that reaches the select through the participant's projection unit carries no such conjunct: object-typed `@reference` children (the issue's case), condition-hop and multi-hop references, nested objects reading another table, and `@externalField` helper calls. The projection unit is the type's shared one and does not know it is being called as one participant of a discriminated fold.

## Sketch for Spec

Thread a parent-row gate into the projection unit, `$project(selection, table, env, rowGate)`: the discriminated fold passes the branch's discriminator equality (typed through the column's data type, the existing `DiscriminatedTableFragments.discriminatorValue` idiom), every other caller passes `DSL.noCondition()`, and the unit ANDs the gate into the WHERE of each correlated term it emits. That generalises `ScalarSubselect.gate` from one lowered case to every correlated term, and may let the dedicated cross-table lowering dissolve into the unit. A WHERE conjunct that reads only the outer row is what Postgres plans as a `One-Time Filter`, which is the plan the reporter's workaround produced. For a list-valued child a non-matching row then yields an empty collection rather than NULL; no fetcher reads it, since the row resolves to another type.

Questions for Spec: whether `@externalField` helper terms can be gated at all (the helper owns its expression, so the option is wrapping in `CASE WHEN`); whether plain base-column terms should stay ungated (they cost nothing, and shared columns dedupe across participants only while they are the same `Field`); and the tests, at least a rendered-SQL pin that a participant child subquery carries the conjunct and an execution test on a sakila discriminated interface with an object `@reference` per participant.

Related: [issue 593](https://github.com/sikt-no/graphitron/issues/593), from the same consumer, rejects an object-typed `@reference` on a participant when a base-table column shares its name.
