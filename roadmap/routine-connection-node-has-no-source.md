---
id: R1299
title: "A connection node over a routine's rows has no occurrence source"
status: Backlog
bucket: bug
priority: 5
theme: classification-model
depends-on: []
created: 2026-12-23
last-updated: 2026-12-23
---

# A connection node over a routine's rows has no occurrence source

## Goal

Every occurrence of a type reading a table-valued routine's rows states the routine's result as its source, whether the type is reached as a plain list or as a connection's node. Today the store states `graphitron_occurrence_source` for `ActorFilm` at `Actor.films` (`films_for_actor`, SELECTED) but none at `Actor.filmsConnection.edges.node` or `.nodes`, and the same holds for sakila's `Tilgang` under `Query.tilgangerConnection` and the fact documents' `RatedFilm` under `scenarios/root-routine-read`'s connections. A reader that joins the node's source (the need chain, the lift, the read admission) sees nothing there, so the connection's node fields are judged and emitted off a different footing than the same type's list.

Found 2026-12-23 while counting, for R1228's UPDATE node, which types with no table of their own reach several sources: a query of `graphitron_occurrence_source_table` and `_object` per occurrence over the sakila capture and the fact-document population. Reproduce with sakila's `Actor.filmsConnection` against `Actor.films`.
