---
id: R1283
title: "An agent's own MCP server holds the whole supergraph its reactor builds"
status: Spec
bucket: architecture
priority: 2
theme: tooling
depends-on: []
created: 2026-12-19
last-updated: 2026-12-19
---

# An agent's own MCP server holds the whole supergraph its reactor builds

## Goal

A Claude Code instance asked to meet a user's requirement in a graphitron project is effective when it understands the graph it is changing: which types and fields exist, what each binds to in the database and the code, which subgraph owns what, how the subgraphs meet in their supergraph, and what graphitron will accept or refuse. That graph is the critical source of knowledge, and the fact store is its representation in a form the agent's MCP server can query and reason over. This item makes that knowledge the agent's own: the agent's MCP server holds the whole supergraph its reactor builds and answers from it, so the agent can find where a requirement lands, what it touches across subgraphs, and what a change would do, before it writes a line.

Today the MCP server lives inside the `mvn graphitron:dev` JVM, which someone has to start by hand, on a port fixed at `8488` that allows one per machine, and it answers about the one module the session was started in. Peer subgraphs' facts may sit in the same store, but every read leads with the session's own graph, so an agent working on one subgraph cannot see the others.

When this item lands:

- **The agent sees every graph in the reactor as one supergraph.** The server discovers every graphitron-configured subgraph of the multi-module build it was started in and captures all of them into the one store it owns, so the agent can ask about any subgraph and about how they meet.
- **The store is how the server understands the project.** It runs the model capture itself, without running the generator, answers from what the store holds, and decides what needs doing (what to recapture, what to build) from it.
- **Current when asked.** The server brings the store up to date when something it is asked depends on has changed, rather than on a watcher's schedule.
- **The agent owns the server.** The agent's client launches it as a regular Java program over stdio; its life is the agent's session. Any number of worktrees and agents run side by side, and a crash in one takes nothing else down.
- **Building is a developer's build.** Tools that build run Maven as a developer would, `mvnd` included.
- **`graphitron:dev` stops hosting the MCP server.** The language server is out of scope and stays where it is.

## Decided

Rulings from Alf, 2026-12-19, which the plan must hold to:

- "The question is what would make a claude code instance effective at using graphitron to answer requirements for the user. The current graph is a critical source of knowledge and the store is a representation of this in a form the MCP should be able to leverage. The agent must be able to see all graphs in the reactor since they're part of a single supergraph."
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

- **What an agent needs from the graph to meet a requirement.** Which questions an agent asks on the way from a user's requirement to a change (where it lands, which subgraph owns it, what it binds, what peers extend or reference it, what graphitron would refuse), which of them today's tools answer, and which the store holds but no tool asks. Worth grounding in real sessions rather than guessed.

- **Where the store lives.** In memory, on disk in a location the server owns, or something else, and what follows for start-up cost, recapture and cleanup.
- **Reading the workspace without running Maven.** How the server gets each subgraph's configuration and compile classpath through Maven's libraries, and how that relates to how the plugin's mojos read the same configuration.
- **What "changed" means.** How the server knows the store is out of date when asked (what it checks, what counts as moved, including new and removed files and poms), given that the agent's word alone cannot vouch for files it did not touch.
- **Deciding from the store.** Which facts decide what to recapture and what to build, and how that choice is reported to the agent.
- **Build tools.** Which builds the server runs, how it runs Maven (`mvnd`, the wrapper, plain `mvn`), and how a build's outcome reaches the store and the agent. Whether `execute` and the `javac_` compile diagnostics belong here.
- **Versions.** The server captures with its own graphitron version; what happens when the pom pins a different one.
- **The supergraph at the tool surface.** How tools present the supergraph and address one subgraph within it, and how answers across subgraphs are shaped; R643's peer doctrine (one peer-set predicate, payload from SDL-derived families only) is the starting point.
- **Leaving `graphitron:dev`.** What `dev` keeps, and the order of the move relative to R1228's node.

## Touches

- R1228's "The generator writes nothing to the store".
- R643 "Supergraph peer surface for the dev loop" (Backlog): plans the MCP peer tools and the one peer-set predicate this item's supergraph view needs; whether it is absorbed here, becomes a dependency, or is re-scoped is for the plan.
- The mcp-diagnostics-delta-and-capture-notification item (Backlog), whose capture-finished notification assumed the shared dev JVM.
- The lsp-compile-diagnostics-publish item (Backlog), the other planned reader of `javac_`.
- `docs/architecture/how-to/dev-loop-internals.adoc`, `explanation/fact-model.adoc`, and the manual's `how-to/dev-loop.adoc` and `how-to/mcp-agent-context.adoc`, which describe the MCP server inside the dev JVM.

## Architect consult

Consulted at filing and on an earlier, more detailed draft. Points that shape the open questions: the walk-loaded `rejection_` arm (now R1228's node); a recapture baseline belongs in the store rather than in server state; a check standing in for a watcher has to say so in `Observation`'s terms; reads across subgraphs go through the per-graph guard while recapture can run; subgraph enumeration has a stated axis in `store_graph` / `store_graph_supergraph`; `javac_` keeps a writer and loses its reader when the server leaves `dev`. Not yet consulted on the goal as now stated.
