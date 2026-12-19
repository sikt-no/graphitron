---
id: R1284
title: "Capture a set of Maven modules with the running graphitron, whatever version they configure"
status: Spec
bucket: dx
priority: 2
theme: tooling
depends-on: []
created: 2026-12-19
last-updated: 2026-12-19
---

# Capture a set of Maven modules with the running graphitron, whatever version they configure

## Goal

A graphitron developer can point the graphitron they are running (a trunk snapshot, a local build, a release) at a set of Maven modules, such as the whole fs-plattform reactor or a few of its subgraphs, and get every one of their graphs captured by that graphitron, regardless of the graphitron version each module's pom configures. The result is a store holding all of those graphs that can be queried: which defects and refusals this graphitron raises for them, what the capture cost, and how that differs from what the pinned version says.

Today a graphitron change meets a real consumer only second-hand. A separate session in the consumer's repository bumps the plugin to a trunk snapshot, builds, and reports back; the changelog records such results as "reported by the fs-plattform session and not verified from here". Nothing has captured a whole consumer reactor, so its capture cost is unknown, and a capture only ever runs with the version the module pins, inside that module's Maven build.

When this item lands:

- **The running graphitron captures, not the pinned one.** Which graphitron captures is chosen by whoever runs the tool; each module's configured plugin version is read and reported, never used to pick the capture.
- **A set of modules, one store.** The tool takes a set of modules (a reactor root, or modules named within it) and captures every graphitron-configured one among them into one store, each graph in its own partition.
- **The consumer is read, never changed.** No pom is edited, no plugin version bumped, nothing in the consumer's build output written.
- **Capture only.** The generator does not run.

This is the capture R1283 "An agent's own MCP server holds the whole supergraph its reactor builds" needs, for its graphitron-developer half most directly, stated as a tool of its own so it can land and be used first.

## Decided

Rulings from Alf, 2026-12-19, carried over from R1283 where they bind this narrower goal:

- "We want a tool that allows us to capture a set of maven modules with the version we're running independent of the version the module has configured."
- "Running the newest graphitron capture against the entire fs reactor would be amazing."
- "The plugin should not have to run maven to bootstrap itself." / "I would have thought that we could leverage maven libraries."
- "One MCP instance, one store. Multiple subgraphs in a reactor go to the same store."
- "The generator is not allowed to write to the store."

## What the tree already has

Facts the plan can lean on, not choices:

- Capture runs from values, without a mojo (`GraphitronStore.capture` over a `GraphIdentity`, a `SubjectConfig`, a classpath and a class loader), and runs no generator.
- One store holds many graphs, partitioned by `graph_name`; a source two graphs share is read once.
- Workspace discovery (outermost aggregator, its modules, a sibling read from its own output) exists in `AbstractRewriteMojo`.
- A module's graphitron configuration reaches capture today only through the plugin's mojo parameters, injected by Maven inside that module's build; nothing reads another module's configuration.
- The audit `roadmap/audits/2026-11-11-what-a-capture-costs-by-store.md` measured one graph's capture; nothing has measured a whole consumer reactor.

## Open questions

To be researched before the plan is written, not answered here:

- **Reading a module without running its build.** How the tool gets each module's effective graphitron configuration and its compile classpath through Maven's libraries, including inheritance, `pluginManagement`, profiles and reactor siblings, and how that relates to how the plugin's mojos read the same configuration.
- **Configuration written for another version.** A module may configure an older (or newer) plugin whose parameters the running graphitron names differently, has removed, or does not know yet. What the tool does with each case, and how it reports it.
- **Comparing with the pinned version.** Whether "how that differs from what the pinned version says" is in this item (capturing twice, or reading a store the pinned build left) or a follow-up.
- **Where the store goes and who reads it.** In memory for the run, a file the developer keeps, or something else; and how it is read afterwards (R776's SQL, the MCP tools, the store console).
- **What a sibling's output means.** A module's classpath points at siblings' `target/classes`, which may be stale or absent; whether the tool requires a prior build of the consumer, and how it reports what it found.
- **Surface and launch.** A command-line program (JBang is a candidate), a tool on R1283's server, or both; and what it prints at the end of a run.
- **Cost.** What a capture of the whole fs-plattform reactor costs with the running graphitron; the first run answers it.

## Related items

- R1283 "An agent's own MCP server holds the whole supergraph its reactor builds" (Spec): builds on this capture.
- R1228's "The generator writes nothing to the store" (In Progress item, node blocked): until it lands, refusals reach the store only through the dev loop, so a capture-only store does not show them.
- R876's "A graph's `code_` and `sql_` answers are a function of its own sources, whatever else the store holds" (In Progress item, node open): a store holding many graphs can give a graph a wrong backing depending on capture order until it lands.
- R973 "A first capture into an empty store writes no classpath facts" (Backlog).
- R776 "An agent cannot run SQL against the fact store" (Spec): one way to read the result.
