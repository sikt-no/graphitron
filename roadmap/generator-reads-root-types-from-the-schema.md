---
id: R1293
title: "The generator identifies root operation types by name, not by what the schema binds"
status: Backlog
bucket: bug
priority: 3
theme: model-cleanup
depends-on: []
created: 2026-12-22
last-updated: 2026-12-22
---

# The generator identifies root operation types by name, not by what the schema binds

## Goal

A schema whose `schema { ... }` block binds its roots to types of other names generates the same code as one using the conventional names: the generator asks which types the schema binds to its query, mutation and subscription operations, never whether a type is called `Query`, `Mutation` or `Subscription`. Today several generator sites decide by name (`TypeBuilder.ROOT_TYPE_NAMES`, the `Query`/`Mutation` checks in `FieldBuilder` and `RecordBindingResolver`, the `switch` in `GraphitronSchemaClassGenerator`), so a renamed root is treated as an ordinary type and an ordinary type named `Mutation` as a root. The ruling is already on a page (`docs/manual/reference/directives/table.adoc` § Constraints, Alf, 2026-12-01: "We can't check on the type names here. We must check on what the schema says are the root types."), restated 2026-12-22: "We do not identify root types by name, we identify them by captured facts." `facts/defects/root-operation-type-table-bound-renamed.graphqls` is the shape that shows it. The model side, `TableTypes`, is corrected by R1285.

## Roadmap entries

- R1285 "A capture without a resolving catalog expands every @table type as nested, and the occurrences grow exponentially" (In Progress): corrects the same name list in `TableTypes`.
