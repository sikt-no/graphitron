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

To be researched before the plan is written, not answered here. A throwaway spike (2026-12-19: a JBang script reading poms with Maven's libraries through MIMA, capturing with the trunk snapshot on its own classpath) ran against `graphitron-sakila-example` and against fs-plattform's ten reactors (fs-plattform pins 10.0.0-RC66); where it found something, the question carries it. The spike is evidence, not a design.

- **Reading a module without running its build.** How the tool gets each module's effective graphitron configuration and its compile classpath through Maven's libraries, including inheritance, `pluginManagement`, profiles and reactor siblings, and how that relates to how the plugin's mojos read the same configuration. *Spike:* the effective model of every fs-plattform reactor read in under 0.2 s each with no Maven process, and a module's compile classpath resolved in 1 to 2 s through a workspace reader mapping siblings to their output. Reading the poms is the cheap part.
- **Configuration written for another version.** A module may configure an older (or newer) plugin whose parameters the running graphitron names differently, has removed, or does not know yet. What the tool does with each case, and how it reports it. *Spike:* decoding a `<configuration>` block into a `SubjectConfig` is not small. The decoding lives in the plugin's binding classes (`LintBinding`, `SessionStateBinding`, `OutboxBinding` and the rest), which a reader outside a mojo cannot use. The spike decoded only the scalar parameters, and the blocks it skipped produced defects of their own: 1,159 lint findings on the sakila example's main graph, and outbox and session-state defects on several graphs. Whatever reads another module's configuration needs that decoding somewhere it can reach.
- **What a graph is when one module configures several.** One store partitions by `graph_name`, which defaults to the artifactId. The sakila example has thirteen executions and only one sets `<graphName>`, so eleven others default to the same name the first holds. A build holds each execution's store apart; one store for the reactor cannot, so the tool needs a graph identity per execution and a rule for naming it. R1283 meets the same question.
- **Comparing with the pinned version.** Whether "how that differs from what the pinned version says" is in this item (capturing twice, or reading a store the pinned build left) or a follow-up.
- **Where the store goes and who reads it.** In memory for the run, a file the developer keeps, or something else; and how it is read afterwards (R776's SQL, the MCP tools, the store console). *Spike:* a file store; one graph's capture drove one to 38 GB (see Cost), so where it lives and what bounds it matters.
- **What a sibling's output means.** A module's classpath points at siblings' `target/classes`, which may be stale or absent; whether the tool requires a prior build of the consumer, and how it reports what it found. *Spike:* on a fresh fs-plattform checkout no sibling had output, the jOOQ modules included, so every graph was captured without its catalog. The commercial `org.jooq.pro` artifacts cannot be had from Maven Central, and fs-plattform resolves everything through a GitLab virtual registry that needs a token with `Package: Read`; one reactor (`sis`) names a GitLab repository in its pom and could not be read at all without it. A useful capture of fs-plattform needs the consumer built first, by the developer or by the tool, and the registry credentials the consumer's own build uses.
- **One graph that fails, and the rest.** *Spike:* a capture that failed closed the store, so every graph after it in the same run failed with "Database is already closed". With the heap exhausted, H2 spun for minutes in the rollback (`MVStore.registerVersionUsage`) and the original exception never surfaced. A tool capturing a reactor needs a graph's failure contained and reported, not carried into the next graph.
- **Surface and launch.** A command-line program (JBang is a candidate), a tool on R1283's server, or both; and what it prints at the end of a run. *Spike:* JBang worked as the launcher, with `//DEPS` on the `10-SNAPSHOT` resolved from the local repository, so pointing it at a local build is a dependency line.
- **Cost.** What a capture of the whole fs-plattform reactor costs with the running graphitron. *Spike, without catalogs:* hendelseslogg-app (258 types) 14 s, fskode-subgraph 8.7 s, kompetanse-subgraph 5.5 s, kreg-graphql 2.7 s, and the sakila example's thirteen executions 41 s together. Three graphs did not finish, all in the merge into `graphitron_occurrence_chain` (`Occurrences.derive`): tilgangsstyring-app (239 types) drove the store to 38 GB and a 10 GB heap to its limit in 13 minutes and filled the disk; opptak-subgraph (1,324 types) failed on a statement timeout after 6 minutes; utdanningsregisteret-graphql-spec (304 types) passed 15 GB before it was stopped. Size does not explain it, since hendelseslogg is as large as tilgangsstyring; the schema's shape does. Until that relation is bounded, this tool cannot capture fs-plattform whole, and whether a build on trunk meets the same wall is unchecked.

## Related items

- R1283 "An agent's own MCP server holds the whole supergraph its reactor builds" (Spec): builds on this capture.
- R1228's "The generator writes nothing to the store" (In Progress item, node blocked): until it lands, refusals reach the store only through the dev loop, so a capture-only store does not show them.
- R876's "A graph's `code_` and `sql_` answers are a function of its own sources, whatever else the store holds" (In Progress item, node open): a store holding many graphs can give a graph a wrong backing depending on capture order until it lands.
- R973 "A first capture into an empty store writes no classpath facts" (Backlog).
- R776 "An agent cannot run SQL against the fact store" (Spec): one way to read the result.
