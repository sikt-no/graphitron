---
id: R1236
title: "The docs state the prune as the one write mechanism"
status: Backlog
bucket: cleanup
priority: 4
theme: docs
depends-on: []
created: 2026-12-04
last-updated: 2026-12-04
---

# The docs state the prune as the one write mechanism

## Goal

The architecture pages and the instructions describe the one way the store deletes a fact: an owner stages its rule's rows, prunes its own slice of what the stage lacks leaf to root, and merges new or changed rows root to leaf. Today they still say a stored relation owes "a mark and a sweep", although no relation is marked any more, so a contributor reading them adds a relation the old way. When this lands the prune is stated once, on the page that says what a stored relation owes, and every other passage points there.

Split out of R1235, which gardens the pages' rulings: this corrects prose about a mechanism that is gone, needs no ruling signed off, and has its own retired vocabulary.

## Plan

### The passages that still sweep

Every relation is staged, `code_graph_class` included, and `graphql_ast_touched_coordinate` is dissolved, the anchors' scope handed over within the reading. Each owner stages its rule's rows, prunes its own slice of the rows the stage lacks (leaf to root, with `ON DELETE CASCADE` collecting what hung off them), and merges only new or changed rows (root to leaf). Deletion is the prune; there is no mark and no sweep. These passages still describe sweeping (section names as of the final staging batch):

`fact-model.adoc`:
- "Ownership: the second axis, and why intent_ dissolves": a gatherer "sweeps its own rows from a list it holds itself"; a kind-split relation's stages "writing and sweeping only its own kind", "a stage never sweeps a row of another's kind", the argument-binding case "writes and sweeps". Each owner prunes its own slice; the kind is part of the slice.
- "Every relation has a grain; derived facts are stored...": a derived relation "marked and swept like any captured row" (staged, pruned and merged); the shared-sources paragraph's "sweep forgets a source", "then sweeps the source itself" and the refused-delete case (say what the readings' own delete does now); per-source derivations "rather than recomputing and sweeping them", "never through a graph's sweep"; an H2 figure for a per-graph sweep (state what it measured, or drop); the stage-write paragraph's `MERGE ... T.TOUCHED_AT` shape and "its mark or a constant" (no mark: constants only); the staging paragraph's chronicle of families and its measurement sentence (one statement of the mechanism: stage, prune leaf to root, filtered merge root to leaf, identity columns, stepped fixpoints, per-graph, per-source and per-document slices; "owes no owner, grain or prune"); "a stage table's merge and sweep" (merge and prune).

`modeling-discipline.adoc`:
- "A missing fact is a capture question first": "marks and sweeps it with the rest of its path rows".
- "Otherwise the facts are derived": "marks and sweeps it like any other".
- "What a stored relation owes": "A sweep." as the third owed thing and its two ways (marked, or staged): one way only, "a prune" of its own slice, the root of the cascade.
- "Where it pinches": "Nothing enforces the sweep", and the decode's clear set and its guard, both now gone. Restate it about the prune: whether a gate checks every stored relation is pruned is open.

`CLAUDE.md`, "Adding a relation to the fact store": a stored relation owes "a mark and a sweep, which is what makes deletion work". It becomes a prune of its own slice.

### The one statement, and the pointers

`modeling-discipline.adoc` § "What a stored relation owes" owns the single statement: an owner stages its rule's rows, prunes its own slice of what the stage lacks leaf to root (the slice including any kind column; the root is what the cascade collects from), and merges new or changed rows root to leaf, citing `RuleText` by `{@link}`-checked name. No relation is marked any more (`code_graph_class` is staged and `graphql_ast_touched_coordinate` dissolved), so the statement names no exception. Every other passage points there and keeps only what is its own: the per-graph, per-source and per-document slices on `fact-model.adoc`, a defect's slice being its stage on `defects-as-facts.adoc`. Rewritten: the passages listed above, plus `fact-model.adoc` l.23 and l.203, `modeling-discipline.adoc` l.49 (a DDL sample with a `touched_at` the DDL no longer has), and the `meta_stage_write_kind` rationale and `meta_stage_write` grain rows in `graphitron-model.sql`. `IdempotentWriter`'s orphan sweep of generated files is another mechanism and stays.

Also `.claude/agents/principles-architect.md` l.70 ("a stored relation has an owner, a grain and a mark and sweep"), an instruction file, so its edit waits on Alf's own yes. One full verification build covers it, the DDL rows and instruction files being outside the roadmap-only scope.

## Retired vocabulary

`mark and sweep`, `marks and sweeps`, `marked and swept`, `swept like any other`, `sweeps its own rows`, said of a staged relation's deletion. Not bare "sweep": the generated-file orphan sweep and other senses stay.
