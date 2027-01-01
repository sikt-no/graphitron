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

A graphitron developer can point the graphitron they are running (a trunk snapshot, a local build, a release) at a set of Maven modules, such as all of fs-plattform or a few of its subgraphs, and get every one of their graphs captured by that graphitron, regardless of the graphitron version each module's pom configures. The result is a store holding all of those graphs that can be queried for what the store states about them, which is the defects this graphitron raises (configuration, schema, lint and module defects; the walk's refusals join them when R1228's "The generator writes nothing to the store" lands), and what each capture cost. Comparing that with what the pinned version says is R1286's.

Today a graphitron change meets a real consumer only second-hand. A separate session in the consumer's repository bumps the plugin to a trunk snapshot, builds, and reports back; the changelog records such results as "reported by the fs-plattform session and not verified from here". Nothing has captured a whole consumer reactor, so its capture cost is unknown, and a capture only ever runs with the version the module pins, inside that module's Maven build.

When this item lands:

- **The running graphitron captures, not the pinned one.** Which graphitron captures is chosen by whoever runs the tool; each module's configured plugin version is read and reported, never used to pick the capture.
- **Both shapes a consumer comes in.** Several Maven projects with one subgraph each, as fs-plattform is (ten reactors side by side and no root pom), and a single reactor with several subgraphs, whether spread over modules or configured as several executions of one module, as the sakila example is. The tool takes any mix of the two: one or more project roots, or modules named within them.
- **One store for the set.** Every graphitron-configured graph found goes into one store, each in its own partition, including the several graphs one module configures.
- **One reading of a graph's configuration.** The tool and the Maven plugin turn a `<configuration>` block into a graph's configuration through the same code, so a graph captured by the tool is configured exactly as its own build configures it.
- **The consumer is read, never changed.** No pom is edited, no plugin version bumped, nothing in the consumer's build output written.
- **Capture only.** The generator does not run, and the module holding the tool cannot reach it: it depends on `graphitron-model` and never on `graphitron`.
- **Every graph accounted for.** A graph whose capture fails is reported and the graphs after it are captured. The store records where its capture stopped and why, as it does for any capture that fails, and readers refuse that graph as unfinished rather than answering from a half-written reading; so a graph whose capture started and did not finish says why in the store, not only in the tool's output.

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

Alf, 2027-01-01, on R1198: the order turns around. The sakila example's executions are named apart here, R1198 refuses a shared name through this item's decoder, and depends on it.

Alf, 2027-01-01, on the three questions the revision after review round 2 left open:

- A graph refused before capture, for a name another directory holds, is reported in the tool's output and not stored: "No, that's fine."
- Whether a schema rule stays silent behind the configuration defect that explains it: "Not a priority." The rule is left as it is.
- That a graph's classpath is its module's compile classpath, and `<plugin><dependencies>` graphitron's runtime and never the graph's input, in the plugin as in the tool: "Sounds smart."

## What the tree already has

Facts the plan can lean on, not choices:

- Capture runs from values, without a mojo (`GraphitronStore.capture` over a `GraphIdentity`, a `SubjectConfig`, a classpath and a class loader), and runs no generator.
- One store holds many graphs, partitioned by `graph_name`; a source two graphs share is read once.
- Workspace discovery (outermost aggregator, its modules, a sibling read from its own output) exists in `AbstractRewriteMojo`.
- A module's graphitron configuration reaches capture today only through the plugin's mojo parameters, injected by Maven inside that module's build; nothing reads another module's configuration.
- What a failed capture leaves is decided. `Progress` (`graphitron-model`, `sink`) records how far each graph's reading got in `store_graph_progress`, whose `finished` column says whether it completed, and where it is in `store_graph_capture_position`; `Progress.failed` writes `store_graph_capture_failure`, the gatherer it stopped in and the error, until the graph's next capture starts; `Progress.interrupted`, when a store file is opened, records a capture that started and neither finished nor failed, as a process that died leaves it. A reading that stops partway leaves the gatherers it finished committed and the rest as the previous reading left them, which mark and sweep makes safe. `StoreReader` refuses a read of a graph whose capture is unfinished or failed as `StoreAnswer.Unfinished`, naming where it stopped and why.
- `GraphitronStore.captured(...)`, which opens a store, closes it when the capture throws: the spike's "Database is already closed" cascade. `GraphitronStore.capture(GraphitronModelStore, ...)`, over a store the caller holds open, does not close it, and takes the name another graph holds over (`HeldGraphName.TAKE_OVER`). `HeldGraphName.REFUSE` refuses a name another base directory holds, before any row is written; the plugin asks for it only through `capturedAmongOthers(RunContext)`, which needs a mojo's context.
- R1310 gave an agent a server that captures a module by path (`graphitron-mcp`'s `CaptureTool`, `MavenCapturer`, `ServedStore`, `Main`), by running the module's own Maven with `graphitron-maven-plugin:<its version>:capture` into a copy of the server's store named by the user property `graphitron.capture.store`; `CaptureMojo` then refuses an execution's configuration the run would not see, a module without the plugin, and a graph name another directory holds. R776's `store.query` answers SQL across the graphs of a store.
- The plugin's codegen class loader has the plugin's realm as its parent (`AbstractRewriteMojo.buildCodegenLoader`), so a class its `<plugin><dependencies>` bring is visible to a capture in the plugin's build; `checkPluginRealm` and `checkDependencyFloor` read the plugin descriptor's artifacts and refuse a realm holding a second jOOQ or a dependency below graphitron's floor.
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

## Implementation

**A new module, `graphitron-capture`.** It holds reading Maven projects, resolving each module's classpath, the run that captures a set of graphs into one store, and a command-line entry point. It depends on `graphitron-model` and on Maven's resolver libraries (MIMA's context, its standalone runtime and its model-reader extension, as the spike used), and on nothing else of graphitron's, so "capture only" is stated by its pom; Maven's resolver is a dependency of this module alone, the way `graphitron-mcp` quarantines its own. It is published like the other modules and listed in `graphitron-bom`, so JBang launches it by coordinates (`jbang no.sikt:graphitron-capture:<version>`, or the local `10-SNAPSHOT`); `docs/architecture/reference/modules.adoc` and `CLAUDE.md` gain its row in the same change (`check-module-enumeration` fails the build otherwise). R1283's server depends on it later; the Maven plugin does not.

**The configuration decoding moves to `graphitron-model`.** One decoder turns a graph's `<configuration>` tree (an `Xpp3Dom`; `plexus-utils` is already a dependency of `graphitron-model`) and the module's facts (artifactId, base directory, pom) into its `SubjectConfig` and graph name. It owns what the plugin holds today: the parameter defaults now in `@Parameter(defaultValue = ...)` (`graphName` from the artifactId), an execution's block over the plugin's, the trimming, and the nested blocks the binding classes carry, building them through the model's existing factories (`LintConfig`, `SessionStateConfig.from`, `OutboxConfig.from`, `SchemaRecipe`). It takes a tree whose values are already evaluated: the tool hands it the effective model's interpolated configuration, read with the developer's `-D` properties as user properties; the plugin hands it its own `MojoExecution` configuration after Maven's expression evaluator has evaluated it, so `-D` overrides and relative paths mean what they mean in a build. The plugin then builds its `SubjectConfig` through the decoder; `SubjectConfig.of(RunContext)` folds into it, and `LintBinding`, `SessionStateBinding`, `OutboxBinding`, `OutboxBeginBinding`, `SchemaInputBinding` and the `build*Config` helpers in `AbstractRewriteMojo` go. The `@Parameter` fields stay declared, so Maven accepts, validates and documents the parameters, and lose the defaults the decoder now owns.

**A parameter the running graphitron does not know is a configuration defect.** A pom written for another graphitron can carry a parameter the running one has renamed, removed or not yet added; the decoder states it as a `graphitron_configuration_defect` at that parameter (with the current name where it was renamed), never as wording the tool invents. A `<schemaInputs>` that states nothing or matches no document is a configuration defect at `<schemaInputs>`, an absence at the parameter that states nothing (`docs/architecture/explanation/defects-as-facts.adoc`, "Why a defect is a fact"), and the graph is still captured whole; no gatherer is skipped. A pom written for the generator before the rewrite, as fs-plattform's `sis` is (graphitron 9.4.4, `<transform><schemaRootDirectories>`), then draws that defect beside the unknown-parameter defects at its old parameters, where R1310's capture gives a graph with none of its schema and only an error that the schema has no query type. Through the one decoder this is a refusal in the plugin's own build too, and enters the configuration reference page with the rest. The new codes enter `docs/manual/reference/diagnostics-glossary.adoc` in the same change.

**One discovery, one sibling-output rule.** The walk over `<modules>` moves out of `AbstractRewriteMojo.workspaceModules` into `graphitron-model`, over a function giving a pom's module list: the plugin's raw reading as today, the tool's from each root's effective model, so a module a profile adds is seen by the tool. The rule saying where a sibling's output is (its `target/classes`, else its jar in `target`, else the installed copy) moves onto `WorkspaceModule`, which carries the output it resolved to; the plugin's classpath and the tool's resolver workspace reader both read it there rather than each stating the rule. Each root the developer names is a workspace of its own as far as "outermost aggregator" goes; across the roots of one run, every module found is a sibling, so fs-plattform's reactors resolve each other from their own output.

**Siblings must be built.** The tool reads the consumer and builds nothing: a developer builds the consumer first, as they would to run its build. A sibling with no output is resolved from the local repository like any dependency and reported as such. A `<jooqPackage>` whose catalog does not load from the classpath is a configuration defect at `<jooqPackage>` (a new code), stored by the capture, and the graph is captured whole: R1285 bounded a capture without a resolving catalog. Registry credentials are the consumer's own: the tool reads the developer's Maven settings (`~/.m2/settings.xml`, or a settings file named on the command line, as fs-plattform's `.mvn/settings.xml`), and holds none of its own.

**A failing graph is contained by the mechanism the store has.** The tool opens the store once and captures each graph into it through `GraphitronStore.capture` over the open store, which does not close it on a throw, with `HeldGraphName.REFUSE`, since a store holding projects from several roots is the case that policy exists for; `GraphitronStore` gains that overload, the open store and a stated policy, beside the one fixed to `TAKE_OVER`. A capture that throws is recorded by `Progress.failed` as any failed capture is; the tool catches it, captures the next graph, and reports each failure from `store_graph_capture_failure`. No partition is swept: rows a previous reading left that are still true stay, and readers refuse the graph as unfinished until a capture of it finishes. A name another directory holds is refused before a row is written, so that refusal is in the tool's output only, as ruled under *Decided*. H2 shutting the database down on an `OutOfMemoryError` is not contained here; R1287 owns that, and `Progress.interrupted` already records such a capture when the file is opened again.

**A graph's classpath is its module's, in the plugin as in the tool.** A graph's classes are read from its module's compile classpath, siblings mapped to their output, over the running graphitron; `<plugin><dependencies>` are graphitron's runtime and never the graph's input. The tool does not read them. The plugin stops offering them to capture and generation: its codegen class loader, whose parent is the plugin's realm today (`AbstractRewriteMojo.buildCodegenLoader`), no longer reaches a class only a plugin dependency brings, and what `PluginRealm` stands for narrows to graphitron's own runtime. So the plugin and the tool agree on a graph's classpath as on its configuration. This is a breaking change for a consumer whose schema names a class it lists only under the plugin's dependencies: it moves that entry to the module's own `<dependencies>`, where the class is then seen as before. In fs-plattform only `sis`, on graphitron 9.4.4, has plugin dependencies, and all three are module dependencies too. `docs/architecture/explanation/modeling-discipline.adoc` states the rule in the same change, in text proposed to Alf and Filip before it is written, and the migration note enters the changelog with the commit's `BREAKING-CHANGE` footer. The tool's version of `checkPluginRealm` is to refuse a run whose own class path holds a second jOOQ, which only the launcher can cause; a module's compile classpath carrying another jOOQ is shadowed parent-first, as it is in the plugin today, and `checkDependencyFloor` has no counterpart, since the running graphitron brings its own dependencies.

**R1310's server is not switched here.** Its `capture` tool keeps running Maven, and the plugin it runs decodes through the one decoder, so it reads a graph's configuration exactly as the tool does. Calling `graphitron-capture` in the server's own JVM is R1283's, with what it retires (`MavenCapturer`, the lending and copying in `ServedStore`, `graphitron.capture.store` and `CaptureMojo`'s refusal of unseen configuration): the copy guards the agent's store against a killed process and a daemon that goes on writing, and giving that up is a decision about the server's store, not about capture.

**The sakila example names its graphs.** Each of `graphitron-sakila-example`'s thirteen executions but `rewrite-generate` gets a `<graphName>` of its own, so the thirteen graphs are thirteen partitions in one store rather than one replacing the next. No test found on 2027-01-01 reads those names, and the generated code does not carry them. R1198 then refuses a module whose executions claim one name, through this item's decoder.

**Naming the set.** The command takes one or more project roots, each a directory with a `pom.xml`, and optionally modules named within them; it captures every graphitron-configured execution it finds. It does not search a directory for projects.

**The store and the report.** The store is a file under a directory the command names (default `./graphitron-capture-store`), so it outlives the run and is read with `store.query`, the MCP tools or the store console. The run prints one line per graph (its name, the module and execution, the pinned plugin version, what was captured, the time) and, at the end, defect counts per graph and code, read from the store.

## Tests

- **The decoder against the plugin.** For every parameter the plugin descriptor declares, the decoder reads it, and a test fails when the two lists differ; the same test pins `-D` overrides and relative paths through the plugin's evaluated configuration. This is the enforcer that keeps "one reading of a graph's configuration" true.
- **The decoder's outcomes,** in `graphitron-model`, from configuration trees: defaults, an execution over the plugin's block, each nested block, and an unknown, renamed and removed parameter each drawing its configuration defect, stated as fact documents under `facts/defects/` where the defect is stored.
- **The `<jooqPackage>` that loads no catalog,** and **the `<schemaInputs>` that matches nothing,** each a defect document with its near miss, the graph captured whole in both.
- **Containment,** in `graphitron-model`: a run capturing three graphs into one open store whose second throws leaves the store open, the second's failure row present and naming its gatherer, the first and third read normally, and a read of the second refused as unfinished; and under `REFUSE`, a graph whose name another directory holds is refused with no row written and the run goes on.
- **A graph's classpath,** in `graphitron-maven-plugin`'s invoker tier: a class listed only under the plugin's dependencies is not resolved by the graph (its reference draws the ordinary unresolved-reference defect), and resolves once the entry is a module dependency.
- **The tool end to end,** in `graphitron-capture`, over the in-tree reactor: the sakila example's graphs (one reactor, several graphs, each execution but one naming its graph) plus a second root, captured into one store, each graph's configuration equal to what the plugin's own build decodes.

## Open questions

- **Siblings that are stale.** A sibling's output older than its sources is read as it is; whether the tool says so, as the dev loop's stale-module defect does, or leaves it to R1283, which builds.

## Architect consult

At the design fork (2026-12-20), the `principles-architect` read the five leanings this plan now states:

- **New module.** Clean if its dependencies stay narrow (`modules.adoc`'s dependency-quarantine precedent): taken, `graphitron-model` only, never `graphitron`; it also named the `modules.adoc`, `CLAUDE.md` and `graphitron-bom` rows, taken.
- **Decoding in the model.** The right home ("Boundaries decode and encode; the interior is typed"; configuration is a corpus `graphitron-model`'s capture transcribes); it asked whether the decoder takes an evaluated tree or an evaluator, answered as an evaluated tree, and for the descriptor-against-decoder test with `-D` and relative paths as the enforcer: taken.
- **Discovery.** One module list, and the sibling-output rule shared too, carried on `WorkspaceModule`; profile-added modules and a per-root aggregator to be stated: all taken.
- **Containment.** Split: a per-graph failure is in scope, surviving H2's shutdown on `OutOfMemoryError` is not, since an in-memory store would come back empty: taken, filed as R1287.
- **The skip.** A skip only the tool's output states is a verdict nothing else can read (`defects-as-facts.adoc`, "every tool should read the same verdict"); it asked for a configuration defect at `<jooqPackage>` and the unknown parameter as a configuration defect too: both taken.

Taken over 2027-01-01 by another session, which consulted the `principles-architect` on its revision plan. Taken: containment on the store's own mechanism, with `store_graph_capture_position` and `Progress.interrupted` named and two gaps closed (the store a throw closes, and the open-store overload with `REFUSE`); a refusal before capture stated as output-only, its storage an open question; the interim mode dropped and R776 freshened; R1310's server left for R1283 to switch, since retiring the Maven process's pieces belongs to whoever removes their last caller and its store copy is a server decision; a `<schemaInputs>` that matches nothing as a configuration defect with the graph captured whole, not skipped gatherers, and a refusal in the plugin too; the classpath as the module's, plugin dependencies unread and the divergence accepted, with a ruling left to Alf or Filip; the realm checks stated. R1198 stays a `depends-on`.

## Related items

- R1283 "An agent's own MCP server holds the whole supergraph its reactor builds" (Spec): builds on this capture, and switches R1310's server onto it, retiring what the Maven process needed.
- R1228's "The generator writes nothing to the store" (In Progress item, node blocked): until it lands, the walk's refusals reach the store only through the dev loop, so this item's store shows defects and not refusals; not a prerequisite.
- R876's "A graph's `code_` and `sql_` answers are a function of its own sources, whatever else the store holds" (In Progress item, node open): a store holding many graphs can give a graph a wrong backing depending on capture order until it lands.
- R973 "A first capture into an empty store writes no classpath facts" (Backlog).
- R1198 "Two executions of one module claiming one graph name are refused at <graphName>, instead of replacing each other in a shared store" (Spec): builds on this item's decoder and `depends-on` it. What this item needed from it, the sakila example's executions named apart, is done here (Alf, 2027-01-01).
- R1285 "A capture without a resolving catalog expands every @table type as nested, and the occurrences grow exponentially" (Done): the bug behind the spike's three unfinished fs-plattform graphs; a graph whose catalog does not load is captured whole.
- R1286 "Compare what the running graphitron captures for a consumer with what its pinned version said" (Backlog): the comparison this item leaves out.
- R1287 "A capture that runs out of memory leaves its store open for the graphs after it" (Backlog): what containment here does not cover; `Progress.interrupted` already records such a capture when the store is opened again.
- R776 "An agent cannot run SQL against the fact store" (Done): `store.query`, one way to read the result.
- R1310 "An agent can capture any Maven project's graph and ask about it, from any directory" (Done): the server's capture by a Maven process, which this item's library lets R1283 replace.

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

> *Author, 2026-12-20:* answered in a new `## Implementation`, after an architect consult at the fork (recorded under `## Architect consult`). Surface and home: a new module `graphitron-capture` depending on `graphitron-model` only, holding MIMA, with a command-line entry point JBang launches by coordinates. Decoding: moves to `graphitron-model`, from an evaluated `Xpp3Dom` tree plus the module's facts, owning the defaults; the plugin decodes its evaluated `MojoExecution` configuration through it, and the binding classes and `build*Config` helpers go. Discovery: the `<modules>` walk moves to `graphitron-model` and the sibling-output rule onto `WorkspaceModule`, both read by plugin and tool. Containment: per graph in `GraphitronStore`; surviving H2's shutdown on an `OutOfMemoryError` filed as R1287. The store's place and the report have stated defaults; one open question (stale siblings) remains.

**2. The goal promises more than the plan may deliver (question 1).** Two parts of the Goal are hedged elsewhere in the body:

- "how that differs from what the pinned version says" is in the Goal's first paragraph, but "Comparing with the pinned version" is an open question that may move it to a follow-up. Either keep it in scope with a plan, or drop it from the Goal and name the follow-up.
- "which defects and refusals this graphitron raises" is promised, but Related items says a capture-only store does not show refusals until R1228's "the generator writes nothing to the store" lands, and "Capture only" rules out running the generator. Either `depends-on` R1228 (and say so), or narrow the Goal to defects. Likewise R1285 makes a capture over unbuilt siblings unbounded and R1198 collides the sakila example's graphs in one store; the plan should say whether those are prerequisites (`depends-on` is empty) or whether the tool lands with them as known limits and how it reports them.

What would satisfy it: a Goal that states only what this item delivers, with `depends-on` matching what it cannot deliver without.

> *Author, 2026-12-20:* the Goal now promises what the store states (defects, with the walk's refusals arriving when R1228's node lands, which is not a prerequisite) and the capture cost; the pinned-version comparison is R1286, filed. `depends-on` names R1198, since the sakila example's executions collide in one store without it. R1285 is not a prerequisite: until it lands, a graph whose `<jooqPackage>` loads no catalog draws a configuration defect and the tool captures its configuration and not its schema.

### Round 2 (2026-12-21)

**Verdict: request revisions. Question 1 now holds; question 2 fails on one point, with a second that follows from it.**

Round 1 is answered. The Goal now states what this item delivers: defects but not refusals until R1228, the comparison filed as R1286, and R1198 a `depends-on`. The plan's five decisions are stated and checked against the tree. `plexus-utils` is a dependency of `graphitron-model`; `LintConfig`, `SessionStateConfig.from`, `OutboxConfig.from`, `SchemaRecipe`, `WorkspaceModule` and `RunContext` live there; `SubjectConfig.of(RunContext)` exists; `buildLintConfig`, `buildSessionStateConfig` and `buildOutboxConfig` are in `AbstractRewriteMojo`; `graphitron_configuration_defect` and the diagnostics glossary exist; the dev loop's stale-module defect is `StaleModuleDefects`. The decoder, the discovery and the new module all extend shapes already in the tree. One correction made in passing: R1285 is In Progress, not Spec.

**1. Containment stands a second mechanism beside the one the store has (question 2).** The plan says a failed capture "leaves no partial partition (its graph's rows are swept as a re-capture sweeps them)", and the Goal says "its partition left clean"; the containment test asserts "the second's partition empty". The tree already decides what a failed capture leaves, and decides the opposite:

- `Progress` (`graphitron-model`, `sink`): "a reading that stops partway leaves the gatherers it finished committed and the rest as the previous reading left them. Mark and sweep is what makes that safe: a row still true is never deleted." `store_graph_progress` records how far the reading got.
- `ModelCapture.capture` already calls `Progress.failed` on a throw, writing `store_graph_capture_failure`: the gatherer it stopped in and the error, one row per graph, until the graph's next capture starts.
- `StoreReader` refuses a read of a graph whose capture is unfinished or failed, as `StoreAnswer.Unfinished`, naming where it stopped and why.

So "a graph the tool does not capture says why in the store" is already true for a capture that throws, and readers already refuse its half-written partition. Sweeping that partition clean would delete rows from the previous reading that are still true, and it would erase the record `store_graph_progress` keeps of how far the reading got. What is left for this item is smaller: the run catches a graph's failure, goes on to the next graph, and reports from `store_graph_capture_failure`. The out-of-memory case that closes the store is R1287's, as the plan already says.

What would satisfy it: add `store_graph_progress`, `store_graph_capture_failure` and `StoreAnswer.Unfinished` to "What the tree already has"; restate the containment bullet, the Goal's "partition left clean" and the containment test in terms of that mechanism (the failed graph's failure row is present and names its gatherer; the first and third graphs read normally; a read of the second is refused as unfinished). If the author does want a failed partition emptied, that is a change to `Progress`'s rule, with the dev loop affected too, and the plan has to argue it.

**2. "Captures that graph's configuration and not its schema" names a capture mode that does not exist (question 2).** Until R1285 lands, the plan has the tool capture only the configuration of a graph whose `<jooqPackage>` loads no catalog. `GraphitronStore.capture` and `ModelCapture.capture` have no such mode: one call runs every gatherer. The plan doesn't say where a configuration-only capture would live, what it writes to `store_graph_progress`, or how readers tell it from a full capture. It would also be thrown away once R1285 lands. R1285 has reached In Progress since this plan was written.

What would satisfy it: either make R1285 a `depends-on` and drop the interim mode (the `<jooqPackage>` configuration defect stays, and the graph is captured whole), or state the mode: where it lives, what the store records about the graph, and that it is removed when R1285 lands.

> *Author (new session), 2027-01-01:* both taken. 1: containment now rests on `Progress`, `store_graph_progress`, `store_graph_capture_failure` and `StoreAnswer.Unfinished`, all named under *What the tree already has*; nothing is swept, the Goal's bullet and the containment test say what the store records and what a read of the failed graph answers. The tool holds one store open through an overload that takes a policy, since `captured(...)` closes the store on a throw. 2: R1285 is Done, so the interim mode is gone and a graph whose catalog does not load is captured whole beside its `<jooqPackage>` defect. Also revised for R1310, which landed meanwhile, and for R1310's run on fs-plattform: a `<schemaInputs>` that matches nothing is a configuration defect, the classpath is the module's with plugin dependencies unread, and R1310's server is switched by R1283, not here.
