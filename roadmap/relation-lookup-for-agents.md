---
id: R1308
title: "A session asks who writes and reads a relation or a column, and what follows from it, instead of grepping for its name"
status: Backlog
bucket: dx
priority: 6
theme: tooling
depends-on: []
created: 2026-12-29
last-updated: 2026-12-29
---

# A session asks who writes and reads a relation or a column, and what follows from it, instead of grepping for its name

## Goal

An agent or a contributor about to change a relation of the fact store, or one column of it, gets an exact answer to who writes it, who reads it and what is derived from it, in seconds and from the tree as it stands. Today the answer comes from searching for the name. A column named `kind` matches 552 files where 10 rules and 13 Java files are the answer, and what a change reaches three stages on is found by hand or not at all.

## What a spike showed

The branch `spike/rule-graph-lookup` (`41e016a24`, not for trunk) holds a lookup in `.claude/skills/rule-graph/` that needs no build and answers in 2 to 4 seconds.

- What a rule reads, by relation and by column, is exact against H2's own reading of all 515 rule files.
- What a rule writes is only in the Java that runs it. Of the 498 rules checked, 10 targets were guessed wrong, all marked as guesses.
- What Java derives is the weak part: 83 of the 2,592 links seen in test runs were not reached at all.
- H2 parses the rules itself in 2 seconds over the store's own DDL, but only through its internal classes. sqlglot gave the same columns in 17 seconds. jOOQ's parser with column lookup gave them for 396 of the rules and refused the rest.

## Open questions

- What it adds over what the store states about itself, `meta_relation`, `meta_stage_write`, `meta_stage_dependency`, and over `ViewReferences`, the one statement of what a reference is. A second reading of the same thing is not wanted.
- Whether a rule should state the relation it writes, as `meta_stage_write` does for a stage. That would end the guessing.
- Who asks: a skill in this repository, or a tool the MCP server gives its own developers.
