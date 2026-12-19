---
id: R643
title: "The language server navigates across a supergraph's peer subgraphs"
status: Backlog
bucket: feature
priority: 3
theme: tooling
depends-on: []
created: 2026-08-12
last-updated: 2026-08-12
---

# The language server navigates across a supergraph's peer subgraphs

## Goal

A developer editing one subgraph of a federated supergraph in an editor attached to `graphitron:dev` can navigate to its peers: go to the peer that defines an entity the subgraph extends, see a peer's `@key` fields on hover, and find references across subgraphs. Today the workspace store can hold the sibling subgraphs' SDL-derived facts, but every read the language server makes leads with its own `graph_name`, so none of that reaches the editor.

The agent-facing half of this item, MCP tools for peer enumeration and peer schema questions, moved to R1283 "An agent's own MCP server holds the whole supergraph its reactor builds", whose server holds every subgraph of the reactor in one store (Alf, 2026-12-19: narrow this item to the LSP half).

## Inherited constraints

R612 landed the two prerequisites: the declared membership fact (the `store_graph_supergraph` relation, one graph-keyed row whose presence is the declaration; standalone graphs have no row) and the read doctrine's two-axis scope rule (enumeration over `store_graph` and `store_graph_supergraph` alone; payload over SDL-derived families only, scoped to same-supergraph peers; a standalone graph has no membership row to join, so its peer set is empty, and two supergraphs in one store stay mutually invisible). Restated so they are not rediscovered:

- There is exactly one production spelling of the peer-set predicate (a view or one shared derivation, not a per-surface `WHERE` clause). Whichever of this item and R1283 lands first mints it; the other reads it.
- Enumeration is not stamp-gated, but `store_graph`'s `build_file_stamp` fitness caveat rides beside every peer answer, so staleness is rendered, not hidden.
- Peer answers never range over graph-private families (`javac_diagnostic`) or the configuration rows.
- A dev session captures only its own module as a graph; a sibling's graph is in the workspace store only when a session or capture has run in that sibling. Whether the session captures its peers itself is for this item's Spec to settle.
