---
id: R1284
title: "Capture a set of Maven modules with the running graphitron, whatever version they configure"
status: Spec
bucket: dx
priority: 2
theme: tooling
depends-on: []
created: 2026-12-19
last-updated: 2026-12-20
---

# Capture a set of Maven modules with the running graphitron, whatever version they configure

## Goal

A graphitron developer can point the graphitron they are running (a trunk snapshot, a local build, a release) at a set of Maven modules, such as all of fs-plattform or a few of its subgraphs, and get every one of their graphs captured by that graphitron, regardless of the graphitron version each module's pom configures. The result is a store holding all of those graphs that can be queried: which defects and refusals this graphitron raises for them, what the capture cost, and how that differs from what the pinned version says.

Today a graphitron change meets a real consumer only second-hand. A separate session in the consumer's repository bumps the plugin to a trunk snapshot, builds, and reports back; the changelog records such results as "reported by the fs-plattform session and not verified from here". Nothing has captured a whole consumer reactor, so its capture cost is unknown, and a capture only ever runs with the version the module pins, inside that module's Maven build.

When this item lands:

- **The running graphitron captures, not the pinned one.** Which graphitron captures is chosen by whoever runs the tool; each module's configured plugin version is read and reported, never used to pick the capture.
- **Both shapes a consumer comes in.** Several Maven projects with one subgraph each, as fs-plattform is (ten reactors side by side and no root pom), and a single reactor with several subgraphs, whether spread over modules or configured as several executions of one module, as the sakila example is. The tool takes any mix of the two: one or more project roots, or modules named within them.
- **One store for the set.** Every graphitron-configured graph found goes into one store, each in its own partition, including the several graphs one module configures.
- **One reading of a graph's configuration.** The tool and the Maven plugin turn a `<configuration>` block into a graph's configuration through the same code, so a graph captured by the tool is configured exactly as its own build configures it.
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

Alf, 2026-12-20, on the spike below:

- "The failures are related to missing jOOQ packages. The bug has been reported upstream." (filed as R1285) "Let's conclude that the spike has already proven worthwhile."
- "We must support both multiple maven projects with one subgraph each and a single reactor with multiple subgraphs."
- "You seem to forget that we own all parts of graphitron." Turning a plugin `<configuration>` block into a `SubjectConfig` moves out of the Maven plugin's binding classes to where the plugin and this tool both call it; no second decoding is written.

## What the tree already has

Facts the plan can lean on, not choices:

- Capture runs from values, without a mojo (`GraphitronStore.capture` over a `GraphIdentity`, a `SubjectConfig`, a classpath and a class loader), and runs no generator.
- One store holds many graphs, partitioned by `graph_name`; a source two graphs share is read once.
- Workspace discovery (outermost aggregator, its modules, a sibling read from its own output) exists in `AbstractRewriteMojo`.
- A module's graphitron configuration reaches capture today only through the plugin's mojo parameters, injected by Maven inside that module's build; nothing reads another module's configuration.
- The audit `roadmap/audits/2026-11-11-what-a-capture-costs-by-store.md` measured one graph's capture; nothing has measured a whole consumer reactor.

## What the spike showed

A throwaway spike (2026-12-19) did the whole of this goal crudely: a JBang script reading poms with Maven's libraries through MIMA and capturing with the trunk snapshot on its own classpath, run against the sakila example (one reactor, thirteen graphs in one module) and against fs-plattform (ten reactors with a subgraph each, pinning 10.0.0-RC66). What it established, as facts the plan can lean on:

- **Reading a project without running Maven is cheap.** Each fs-plattform reactor's effective model read in under 0.2 s, no Maven process involved, and a module's compile classpath resolved in 1 to 2 s through a workspace reader that maps reactor siblings to their own output.
- **JBang works as a launcher.** `//DEPS` on the `10-SNAPSHOT` resolved from the local repository, so pointing the tool at a local build is a dependency line.
- **Capture cost is seconds per subgraph.** Without catalogs: hendelseslogg-app (258 types) 14 s, fskode-subgraph 8.7 s, kompetanse-subgraph 5.5 s, kreg-graphql 2.7 s; the sakila example's thirteen graphs 41 s together. Three fs-plattform graphs did not finish, which R1285 explains: with no resolving catalog every `@table` type expands as nested.
- **A fresh checkout has no sibling output.** No jOOQ module had been built, so no graph had its catalog. fs-plattform's jOOQ is the commercial `org.jooq.pro`, which Maven Central does not serve, and all its dependencies resolve through a GitLab virtual registry needing a token with `Package: Read`; one reactor (`sis`) names a GitLab repository in its pom and could not be read without it.
- **Reading a graph's configuration is reading the pom.** The effective model already carries inheritance, `pluginManagement`, profiles and interpolation, so the graphitron `<configuration>` is XML on it. What turns that XML into a `SubjectConfig` with the meaning the plugin gives it (the parameter defaults its annotations hold, an execution's block over the plugin's, the nested `<lint>`, `<sessionState>` and `<outbox>` blocks) sits today in the plugin's binding classes, where only a mojo reaches it. The spike read the scalar parameters itself and skipped the nested blocks, which then surfaced as defects of their own (1,159 lint findings on the sakila example's main graph).
- **A graph is named by its own configuration.** Every graph carries the subgraph name `<graphName>` gives it (the artifactId when unset) and the supergraph `<supergraph>` declares, which a parent pom can set once in `pluginManagement`; the spike read both from the effective model, so the tool needs no naming rule of its own. Where two executions share a name it meets R1198: eleven of the sakila example's thirteen executions leave `<graphName>` unset and share the artifactId, which today collides in one store.
- **One failing graph ends the run.** A capture that failed closed the store, so every graph after it failed with "Database is already closed"; with the heap exhausted, H2 spun in the rollback and the first exception never surfaced.

## Open questions

To be researched before the plan is written, not answered here:

- **Naming the set.** How the developer names projects that share no root pom (fs-plattform's reactors) and modules within a reactor in one invocation, and whether the tool discovers projects under a directory or is told each root.
- **A parameter the running graphitron does not know.** A pom written for another graphitron can carry a parameter the running one has renamed or removed, or one added since; every name is graphitron's own history, so the plan says what each becomes in the report rather than guessing at it.
- **What a sibling's output means.** Whether the tool requires the consumer built first or builds it (R1283 builds with mvnd, as a developer would), how it reports a sibling that is stale or absent, and how it reaches the registry credentials the consumer's own build uses without the tool holding them.
- **One graph's failure, contained.** Each graph's capture fails alone and is reported, and the graphs after it are captured.
- **Comparing with the pinned version.** Whether "how that differs from what the pinned version says" is in this item (capturing twice, or reading a store the pinned build left) or a follow-up.
- **Where the store goes and who reads it.** A file the developer keeps or something else, and how it is read afterwards (R776's SQL, the MCP tools, the store console).
- **Surface.** A command-line program (JBang proved a workable launcher), a tool on R1283's server, or both; and what it prints at the end of a run.

## Related items

- R1283 "An agent's own MCP server holds the whole supergraph its reactor builds" (Spec): builds on this capture.
- R1228's "The generator writes nothing to the store" (In Progress item, node blocked): until it lands, refusals reach the store only through the dev loop, so a capture-only store does not show them.
- R876's "A graph's `code_` and `sql_` answers are a function of its own sources, whatever else the store holds" (In Progress item, node open): a store holding many graphs can give a graph a wrong backing depending on capture order until it lands.
- R973 "A first capture into an empty store writes no classpath facts" (Backlog).
- R1198 "Two plugin executions sharing a graph name are refused, or captured apart, instead of colliding on a duplicate key" (Backlog): a reactor configuring several graphs in one module meets it as soon as two of them leave `<graphName>` unset.
- R1285 "A capture without a resolving catalog expands every @table type as nested, and the occurrences grow exponentially" (Backlog): the bug behind the spike's three unfinished fs-plattform graphs; until it lands, a capture over unbuilt siblings is unbounded.
- R776 "An agent cannot run SQL against the fact store" (Spec): one way to read the result.

## Reviewer findings

### Round 1 (2026-12-20)

**Verdict: request revisions. Question 2 fails; question 1 holds with two tensions to settle.**

The goal reads well on its own: a graphitron developer runs the graphitron in hand against a consumer's modules, as many Maven projects or one multi-graph reactor, without touching the consumer, and gets one store holding every graph, captured by that graphitron and named as each pom names it. The tree claims under "What the tree already has" hold as stated (`GraphitronStore.capture(GraphitronModelStore, GraphIdentity, SubjectConfig, List, ClassLoader)`, `AbstractRewriteMojo.workspaceModules(Path)`, the `*Binding` classes, `graph_name` partitioning, the audit, and every related item's title and status).

**1. There is no proposed solution to judge (question 2).** The body says the open questions are "to be researched before the plan is written", and no plan follows. Several of them are exactly the forks question 2 asks about, so the gate cannot be answered until they are settled:

- *Surface and home.* A command-line program, a tool on R1283's server, or both, and which module it lives in. This decides what depends on what (a CLI beside `graphitron-mcp`, inside it, or a new module) and whether Maven's resolver libraries (the spike's MIMA) become a dependency of a shipped module; the root pom has no such dependency today.
- *Where the shared decoding goes.* "Decided" rules that the `<configuration>`-to-`SubjectConfig` decoding moves out of the plugin's binding classes (`LintBinding`, `SessionStateBinding`, `OutboxBinding`, the parameter defaults in `AbstractRewriteMojo`, and today `SubjectConfig.of(ctx)` in `DevMojo`) "to where the plugin and this tool both call it". The plan has to name that place, the input it takes (an Xpp3/`PlexusConfiguration` tree, a map, something else), and how the parameter defaults stop living only in `@Parameter` annotations. This is the item's main architectural change and is unstated.
- *Workspace discovery.* `AbstractRewriteMojo` already finds the outermost aggregator, its modules and a sibling's output; the spike wrote its own workspace reader mapping siblings to output. The plan should say whether the tool reuses the mojo's discovery (moved out, like the decoding) or stands a second one beside it, and if the latter, why.
- *Failure containment.* The spike showed one failing graph closing the store for the rest. Whether that is fixed in `GraphitronStore`/`ModelCapture` (so the dev loop benefits too) or worked around in the tool is an architecture choice.

What would satisfy it: answer the open questions that shape the code (surface and module, the decoding's new home and input, discovery reuse, failure containment), and state the plan that follows, so a reviewer can say whether it extends the plugin's shapes or parallels them. Questions that are scope rather than shape (where the store file goes, what the run prints) may stay with a stated default.

**2. The goal promises more than the plan may deliver (question 1).** Two parts of the Goal are hedged elsewhere in the body:

- "how that differs from what the pinned version says" is in the Goal's first paragraph, but "Comparing with the pinned version" is an open question that may move it to a follow-up. Either keep it in scope with a plan, or drop it from the Goal and name the follow-up.
- "which defects and refusals this graphitron raises" is promised, but Related items says a capture-only store does not show refusals until R1228's "the generator writes nothing to the store" lands, and "Capture only" rules out running the generator. Either `depends-on` R1228 (and say so), or narrow the Goal to defects. Likewise R1285 makes a capture over unbuilt siblings unbounded and R1198 collides the sakila example's graphs in one store; the plan should say whether those are prerequisites (`depends-on` is empty) or whether the tool lands with them as known limits and how it reports them.

What would satisfy it: a Goal that states only what this item delivers, with `depends-on` matching what it cannot deliver without.
