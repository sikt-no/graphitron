---
id: R1283
title: "The agent launches and owns its MCP server; graphitron:dev stops hosting it"
status: Spec
bucket: architecture
priority: 2
theme: tooling
depends-on: []
created: 2026-12-19
last-updated: 2026-12-19
---

# The agent launches and owns its MCP server; graphitron:dev stops hosting it

## Goal

An agent working on a graphitron project starts its own MCP server in its own worktree, and gets from it an understanding of the project's graphs and the ability to act on them, without anyone starting a dev session by hand first.

Today the MCP server lives inside the `mvn graphitron:dev` JVM, beside the language server, two file watchers, a continuously regenerating dispatch and a fact store they share, on a loopback port fixed at `8488`. That shape assumed one warm session per checkout, fed by watchers. It no longer matches how we work: several agents in several worktrees at once, each knowing when it changed something.

When this item lands:

- **The agent owns the server.** The agent's client launches it as a regular Java program and talks to it over stdio; the server's life is the agent's session. There is no port, so any number of worktrees run side by side, and a crash in one agent's server takes nothing else down.
- **One server, one store, the whole reactor.** The server discovers every graphitron-configured subgraph of the multi-module build it was started in and captures all of them into the one store it owns.
- **The store is how the server understands the project.** It runs the model capture itself, without running the generator, and answers from what the store holds. It decides what needs doing (what to recapture, what to build) from the store.
- **Current on need, not continuously.** The server brings the store up to date when something it is asked depends on has changed, not on a watcher's schedule.
- **Building is a developer's build.** Tools that build run Maven as a developer would, `mvnd` included.
- **`graphitron:dev` stops hosting the MCP server.** The language server is out of scope and stays where it is.

## Decided

Rulings from Alf, 2026-12-19, which the plan must hold to:

- "We leave the lsp behind and focus on the MCP."
- "Each lsp and MCP instance own their own stores." / "One MCP instance, one store. Multiple subgraphs in a reactor go to the same store."
- "Re-scanning can be done on a need basis rather than continuously. Especially in the agentic flow where the agent knows when changes were made."
- "I don't think the MCP should run as a maven goal. It should run as a regular Java program." JBang is a candidate for launching it.
- "The plugin should not have to run maven to bootstrap itself." / "I would have thought that we could leverage maven libraries."
- "The MCP has tools, some fire off builds and that should use maven like developers." / "The mcp should be able to leverage mvnd."
- "The MCP also runs the model capture etc and uses the store to understand and decide what should be done etc."
- "The generator is not allowed to write to the store." Recorded as R1228's "The generator writes nothing to the store"; until it is done the dev loop loads the walk's refusals into the store, so a server that only captures would not see them.

## What the tree already has

Facts the plan can lean on, not choices:

- Capture runs from values, without a mojo (`GraphitronStore.capture` over a `GraphIdentity`, a `SubjectConfig`, a classpath and a class loader), and runs no generator.
- One store holds many graphs, partitioned by `graph_name`; a source two graphs share is read once.
- Workspace discovery (outermost aggregator, its modules, a sibling read from its own output) exists in `AbstractRewriteMojo`.
- A recapture into a held store re-reads only what its stamps say changed.
- Every MCP tool except `execute` answers from the store alone; the transport is a small part of `GraphitronMcpServer`, and the pinned MCP SDK ships a stdio transport.
- The audit `roadmap/audits/2026-11-11-what-a-capture-costs-by-store.md` measured one graph's capture into an empty and a populated store; nothing has measured a whole multi-module consumer.

## Open questions

To be researched before the plan is written, not answered here:

- **Where the store lives.** In memory, on disk in a location the server owns, or something else, and what follows for start-up cost, recapture and cleanup.
- **Reading the workspace without running Maven.** How the server gets each subgraph's configuration and compile classpath through Maven's libraries, and how that relates to how the plugin's mojos read the same configuration.
- **What "changed" means.** How the server knows the store is out of date when asked (what it checks, what counts as moved, including new and removed files and poms), given that the agent's word alone cannot vouch for files it did not touch.
- **Deciding from the store.** Which facts decide what to recapture and what to build, and how that choice is reported to the agent.
- **Build tools.** Which builds the server runs, how it runs Maven (`mvnd`, the wrapper, plain `mvn`), and how a build's outcome reaches the store and the agent. Whether `execute` and the `javac_` compile diagnostics belong here.
- **Versions.** The server captures with its own graphitron version; what happens when the pom pins a different one.
- **Graphs at the tool surface.** How tools address one subgraph among several, and how answers across subgraphs and supergraphs are shaped.
- **Leaving `graphitron:dev`.** What `dev` keeps, and the order of the move relative to R1228's node.

## Touches

- R1228's "The generator writes nothing to the store".
- The mcp-diagnostics-delta-and-capture-notification item (Backlog), whose capture-finished notification assumed the shared dev JVM.
- The lsp-compile-diagnostics-publish item (Backlog), the other planned reader of `javac_`.
- `docs/architecture/how-to/dev-loop-internals.adoc`, `explanation/fact-model.adoc`, and the manual's `how-to/dev-loop.adoc` and `how-to/mcp-agent-context.adoc`, which describe the MCP server inside the dev JVM.

## Architect consult

Consulted at filing and on an earlier, more detailed draft. Points that shape the open questions: the walk-loaded `rejection_` arm (now R1228's node); a recapture baseline belongs in the store rather than in server state; a check standing in for a watcher has to say so in `Observation`'s terms; reads across subgraphs go through the per-graph guard while recapture can run; subgraph enumeration has a stated axis in `store_graph` / `store_graph_supergraph`; `javac_` keeps a writer and loses its reader when the server leaves `dev`. Not yet consulted on the goal as now stated.
