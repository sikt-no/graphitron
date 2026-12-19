---
id: R1283
title: "The editor owns the LSP and the agent owns the MCP; graphitron:dev stops bundling them"
status: Backlog
bucket: architecture
priority: 2
theme: tooling
depends-on: []
created: 2026-12-19
last-updated: 2026-12-19
---

# The editor owns the LSP and the agent owns the MCP; graphitron:dev stops bundling them

## Goal

Today one `mvn graphitron:dev` JVM bundles the language server, the MCP server, two file watchers, a continuously regenerating dispatch and one fact store the two servers share. It was built on a premise that no longer holds: that a single warm session per checkout, fed by watchers, is what makes the tooling fast. When this item lands, the editor launches and owns a stdio LSP, the agent launches and owns a stdio MCP server in its own worktree, and each instance captures into a store of its own. An instance discovers every configured graphitron subgraph in the multi-module build it was started in and rescans on need (the LSP on `didChange` / `didSave`, the MCP server when a tool call finds its inputs stale or the agent says it changed something) instead of continuously. For a consumer this means: any number of worktrees, each with its own editor and agents, run side by side with no port to collide on; IntelliJ, which can only launch a stdio language server, works without a bridge; the agent gets context from facts without generating, compiling or running anything; and a crash in one client's server takes nothing else down.

## Why the bundle stopped fitting

- **Ports.** The MCP port is fixed at `8488` so a committed `.mcp.json` stays valid, which allows one dev session per machine. Parallel worktrees, which is how sessions work now, cannot each run one.
- **Lifetimes.** The MCP server lives and dies with the dev JVM. Neither the editor nor the agent controls the process that serves it, so each depends on a third process being started by hand in a side terminal.
- **Transport.** IntelliJ's LSP API and LSP4IJ's usual setup spawn a subprocess over stdio. The intellij-lsp-plugin item is in Spec on the premise that the plugin must bridge to the TCP `DevServer`; that premise goes with this item.
- **Watchers.** Continuous detection made sense when nothing else knew a file changed. The editor tells the LSP; the agent knows when it edited. Rescan-on-need, backed by the observation bookkeeping (`read_at` against marks), replaces both watchers for these two clients.

## The pieces already in the tree

- **Workspace discovery.** `AbstractRewriteMojo` already finds the workspace by walking to the outermost aggregator and enumerating modules in declared order; every graphitron goal reads siblings from their own output.
- **The build recipe is in the store.** The configuration family (`store_graph_output`, `store_graph_dependency`, `store_graph_module`, ...) transcribes every parameter the build supplied, explicitly for "the reader with no build to run at all". A capture outside Maven can rerun against the recorded classpath; `store_graph.build_file_stamp` says when a pom changed and Maven must resolve again.
- **One file, one process.** `GraphitronModelStore` already refuses H2's `AUTO_SERVER`, so the store is process-private by design. A store per instance is that decision taken at face value; cheap population (ongoing work) removes the cost that might have argued for sharing. If population is cheap, the instance's store is in memory (`GraphitronModelStore.open()`), and the per-workspace home (`workspaceSegment`, the recency `MARKER`, `StoreReaper`, `RETAINED_STAMPS`) shrinks to what `graphitron:capture` needs, or goes.
- **Subgraph discovery is a launcher concern whose result is already a fact.** Which graphs an instance captures is decided by the launcher walking the reactor, the way another corpus decides which classes of a jar are read; `store_graph`, `store_graph_module` and `store_graph_supergraph` already hold the result. No new family.
- **Stdio LSP entry point.** `graphitron-lsp`'s `Launcher` already speaks stdio; it lacks a workspace and capture, which is what this item gives it.

## Preconditions

- **Every refusal an editor or agent needs is a store defect.** The diagnostics section of `graphitron-model.sql` loads the `rejection_` arm "at the dev session's cadence", beside the generator report's producer, not from capture. A capture-only instance would either have to run the classified walk (rebuilding the bundle inside each process) or ship with that arm empty and show a schema the walk refuses as clean. Neither is acceptable. Spec lists which refusals are still walk-only; draining them into `graphitron_defect` (entry defects, lint, the SDL-toolchain arm) is a precondition, and the LSP and MCP never load the generator.
- **Population is cheap enough to do per instance, cold.** Measured with `build-profile` on a real multi-module consumer, not estimated.

## Open questions for Spec

- **Launcher.** Recommended: Maven stdio goals (`mvn -q graphitron:lsp`, `mvn -q graphitron:mcp`), so the project's pom pins the plugin version (the docs and directive vocabulary served then match the consumer's graphitron) and Maven resolves the reactor. The risk is anything writing to stdout on a JSON-RPC channel, which the LSP's "never stdout" rule cannot reach when Maven itself writes; one shape is a goal that resolves the classpath and hands stdio to a child JVM. Either way a test pins the channel. Alternative: a jar launched directly, which then has to resolve the classpath itself or read it from a prior capture.
- **Pom changes.** When `build_file_stamp` moves, does the instance re-resolve through a child Maven process, or report the stale configuration and ask to be restarted?
- **In-memory or file-backed.** In memory is the default this item proposes. If a file-backed store ever persists across instances, `store_graph` needs a mark and sweep for a graph that leaves the workspace ("a graph this workspace configures"), a rule no page states yet.
- **The `execute` tool and the `javac_` family.** `execute` runs generated resolvers in-process against a database, so it is the one MCP capability that needs generate and compile; the compile-oracle family's DDL says "only a dev session ever writes here". Decide together: a child-process compile in the MCP server that writes `javac_`, or `execute` leaves the stdio server (a separate goal) and `javac_` retires. Not a dormant arm.
- **What the agent tells the server.** Without a watcher nobody can vouch for a corpus, so the agent's word cannot be the floor: a human edit, a `git checkout` or a `mvn compile` the agent never reports would read as unchanged. An on-demand rescan registers no corpus (the `rediscover=always` semantics) and leans on the store's own stamps; an agent hint may narrow the work only where a stamp confirms it. The LSP's `didChange` text is a different input, editor-owned content, not a mark. The cost lands on `JavaSourceFacts` hashing the tree, which cheap population has to absorb.
- **The `stale-modules` stage.** fact-model.adoc says a dev session's source refresh runs it again; it needs a new trigger.
- **What remains of `graphitron:dev`.** Regenerating generated sources so the IDE compiles them is the only job left; it shrinks to a thin watcher or is retired.

## Touches

- The intellij-lsp-plugin item (Spec): its bridge design is superseded; it reduces to packaging the stdio launcher.
- The mcp-diagnostics-delta-and-capture-notification item (Backlog): its capture-finished notification loses its consumer once the agent triggers the capture and the tool returns when it finishes; only the delta half survives.
- The store-query-mcp-tool item (Spec): unaffected.
- Pages that state the bundle and need a decision from Alf or Filip before they change: `docs/architecture/how-to/dev-loop-internals.adoc` (all of the dev-loop section, "One JVM, two loopback ports" included), `reference/modules.adoc` (the plugin as home of the cross-tier tests because the dev mojo wires both clients), `explanation/fact-model.adoc` (the dev session rerunning `stale-modules`; LSP and MCP sharing a store), `explanation/pipeline-overview.adoc` (the watcher, and a store "under `target/`" already out of step with the user-cache home), the diagnostics and compile-oracle DDL comments, the `GraphitronModelStore` javadoc, and the manual's `how-to/dev-loop.adoc`, `how-to/mcp-agent-context.adoc`, `reference/mojo-configuration.adoc`, `reference/lsp-requirements.adoc` and `reference/diagnostics-glossary.adoc`.

## Architect consult

Consulted at filing. What it raised and what the item did with it: the `rejection_` arm is walk-loaded (taken as a precondition); per-instance stores argue for in-memory (taken as the proposed default); discovery is a launcher concern with no new family (stated under the pieces in the tree); an agent's word cannot be an observation floor (stated under open questions); the `javac_` family loses its only writer (paired with the `execute` question); the four-reader split survives inside the LSP, only the MCP reader moves (retired vocabulary narrowed); the pages that would change are listed under Touches.

## Retired vocabulary

To be confirmed in Spec: `DevServer` and its shared `Workspace`, `DEFAULT_MCP_PORT` / the fixed `8488`, the TCP LSP port `8487`, the MCP server's Jetty / Streamable HTTP transport, "warm JVM", `watch/*` (`SchemaWatcher`, `DebounceExecutor`, `RecentChanges`, `WatchedCorpus`), `ModulePlan` and its `DevRound`, and (if the store goes in-memory) `DevMojo.workspaceSegment` and the workspace store home. The four-reader split stays inside the LSP.
