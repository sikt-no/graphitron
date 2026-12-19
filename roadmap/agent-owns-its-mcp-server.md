---
id: R1283
title: "The agent launches and owns its MCP server; graphitron:dev stops hosting it"
status: Backlog
bucket: architecture
priority: 2
theme: tooling
depends-on: []
created: 2026-12-19
last-updated: 2026-12-19
---

# The agent launches and owns its MCP server; graphitron:dev stops hosting it

## Goal

Today the MCP server lives inside the `mvn graphitron:dev` JVM, beside the language server, two file watchers, a continuously regenerating dispatch and one fact store they share, on a loopback port fixed at `8488`. It was built on a premise that no longer holds: that one warm session per checkout, fed by watchers, is what makes the tooling useful. When this item lands, the agent launches the MCP server itself, over stdio, in its own worktree. The server discovers every configured graphitron subgraph in the multi-module build it was started in, captures them into a store of its own, and rescans on need, when a tool call finds its inputs stale, instead of continuously. For a consumer: any number of worktrees, each with its own agents, run side by side with no port to collide on; the agent gets context from captured facts without generating, compiling or running anything; nothing has to be started by hand in a side terminal first; and a crash in one agent's server takes nothing else down.

The language server is out of scope (Alf, 2026-12-19: "We leave the lsp behind and focus on the MCP"). It stays in `graphitron:dev` as it is.

## Why the bundle stopped fitting the agent

- **Ports.** The MCP port is fixed at `8488` so a committed `.mcp.json` stays valid, which allows one dev session per machine. Parallel worktrees, which is how agent sessions work now, cannot each run one.
- **Lifetimes.** The MCP server lives and dies with the dev JVM, a process the agent neither starts nor controls.
- **Watchers.** Continuous detection made sense when nothing else knew a file changed. The agent knows when it edited, and rescan-on-need, backed by the store's own stamps, serves it without a watcher.

## The pieces already in the tree

- **Workspace discovery.** `AbstractRewriteMojo` already finds the workspace by walking to the outermost aggregator and enumerating modules in declared order; every graphitron goal reads siblings from their own output.
- **The build recipe is in the store.** The configuration family (`store_graph_output`, `store_graph_dependency`, `store_graph_module`, ...) transcribes every parameter the build supplied, explicitly for "the reader with no build to run at all". A capture outside Maven can rerun against the recorded classpath; `store_graph.build_file_stamp` says when a pom changed and Maven must resolve again.
- **One file, one process.** `GraphitronModelStore` already refuses H2's `AUTO_SERVER`, so the store is process-private by design. A store per server is that decision taken at face value; cheap population (ongoing work) removes the cost that might have argued for sharing. With cheap population the server's store is in memory (`GraphitronModelStore.open()`).
- **Subgraph discovery is a launcher concern whose result is already a fact.** Which graphs the server captures is decided by walking the reactor, the way another corpus decides which classes of a jar are read; `store_graph`, `store_graph_module` and `store_graph_supergraph` already hold the result. No new family.
- **The tools already read only the store.** Every MCP tool answers from a store handle and reader, and `graphitron-mcp` compiles against the store's schema and jOOQ alone; what changes is who hosts it and who fills the store.

## Preconditions

- **The generator writes nothing to the store.** The dev loop loads the walk's refusals and advisories through `ReportFacts`, so a server that only captures would report a schema the walk refuses as clean. This is R1228's "The generator writes nothing to the store"; the MCP server never loads the generator.
- **Population is cheap enough to do per server, cold.** Measured with `build-profile` on a real multi-module consumer, not estimated.

## Open questions for Spec

- **Launcher.** Recommended: a Maven stdio goal (`mvn -q graphitron:mcp`), so the project's pom pins the plugin version (the docs and directive vocabulary served then match the consumer's graphitron) and Maven resolves the reactor; the committed `.mcp.json` becomes a command instead of a URL. The risk is anything writing to stdout on the JSON-RPC channel, Maven's own output included; one shape is a goal that resolves the classpath and hands stdio to a child JVM. Either way a test pins the channel.
- **Pom changes.** When `build_file_stamp` moves, does the server re-resolve through a child Maven process, or report the stale configuration and ask to be restarted?
- **Rescan on need.** Without a watcher nobody can vouch for a corpus, so the agent's word cannot be the floor: a human edit, a `git checkout` or a `mvn compile` the agent never reports would read as unchanged. A rescan registers no corpus (the `rediscover=always` semantics) and leans on the store's own stamps; an agent hint may narrow the work only where a stamp confirms it. The cost lands on `JavaSourceFacts` hashing the tree, which cheap population has to absorb.
- **The `execute` tool and the `javac_` family.** `execute` runs generated resolvers in-process against a database, so it is the one MCP capability that needs generate and compile; the compile-oracle family's DDL says "only a dev session ever writes here". Decide together: a child-process compile in the MCP server that writes `javac_`, or `execute` stays with `graphitron:dev`. Not a dormant arm.
- **The `stale-modules` stage.** fact-model.adoc says a dev session's source refresh runs it again; a capture in the MCP server needs its own trigger for it.
- **What `graphitron:dev` keeps.** The LSP, the watchers and regeneration stay; the MCP server and its reader leave. Whether `dev` still offers an MCP endpoint during a transition is for Spec.

## Touches

- The mcp-diagnostics-delta-and-capture-notification item (Backlog): its capture-finished notification loses its consumer once the agent triggers the capture and the tool returns when it finishes; only the delta half survives.
- The store-query-mcp-tool item (Spec): unaffected.
- Pages that state the MCP server's place in the bundle and need a decision from Alf or Filip before they change: `docs/architecture/how-to/dev-loop-internals.adoc` (the MCP bullet, the fourth reader, "One JVM, two loopback ports"), `explanation/fact-model.adoc` (the dev session rerunning `stale-modules`; LSP and MCP sharing a store), the compile-oracle DDL comment, and the manual's `how-to/dev-loop.adoc` and `how-to/mcp-agent-context.adoc`.

## Architect consult

Consulted at filing, when the item still covered the LSP. What it raised and what the item did with it: the `rejection_` arm is walk-loaded (now R1228's "The generator writes nothing to the store", named as a precondition); per-instance stores argue for in-memory (taken as the default); discovery is a launcher concern with no new family (stated under the pieces in the tree); an agent's word cannot be an observation floor (stated under open questions); the `javac_` family loses its only writer (paired with the `execute` question); the four-reader split survives inside the LSP, only the MCP reader moves; the pages that would change are listed under Touches. Its LSP-side points (the IntelliJ bridge, `DevServer`, the watchers) left with the LSP's scope.

## Retired vocabulary

To be confirmed in Spec: `DEFAULT_MCP_PORT` / the fixed `8488`, the MCP server's Jetty / Streamable HTTP transport, the session's MCP reader, the `http://127.0.0.1:8488/mcp` registration line.
