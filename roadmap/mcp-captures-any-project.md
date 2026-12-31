---
id: R1310
title: "An agent can capture any Maven project's graph and ask about it, from any directory"
status: In Progress
bucket: architecture
priority: 2
theme: tooling
depends-on: [store-query-mcp-tool]
created: 2026-12-30
last-updated: 2026-12-31
---

# An agent can capture any Maven project's graph and ask about it, from any directory

## Goal

An agent working anywhere, in the graphitron repository above all, can name a Maven project by its path, have the graphitron it is running capture that project's graph, and ask about it: which types and fields it has, what each binds to, which tables and services stand behind them, and which defects this graphitron raises. It can do so for one subgraph after another, such as all of fs-plattform's, and ask across them. This is what lets graphitron be developed with knowledge of the graphs it is really used for, where today that knowledge arrives second-hand from sessions in the consumer's repository.

A *graph* here is one schema with the configuration, database catalog and Java classes it was written against. A *capture* reads those into the *fact store*, an H2 database that graphitron's tools answer from. An *MCP server* is a program an agent's client starts and calls tools on.

When this item lands:

- **The agent starts the server.** One command, registered with the client, runs it as a plain Java program over stdio. No dev server, port or earlier build of the consumer's is needed to start it.
- **Any project, from any directory.** A `capture` tool takes the path of a Maven module. Where the server was started plays no part, and the project need not share a parent, a reactor or a directory with anything else captured.
- **The running graphitron captures.** The version the project's pom pins is neither used nor changed.
- **Many graphs, one store.** Each captured graph joins the server's own store; every tool can be asked about any of them, and SQL can be asked across them.
- **The project is read, never changed.** No file is written in it.

It is the first landing of R1283 "An agent's own MCP server holds the whole supergraph its reactor builds": it proves the concept and gives the real use that R1283's open questions wait for. Finding subgraphs by itself, noticing that a file changed, generating, and search by meaning stay with R1283.

## Decided

Alf, 2026-12-30:

- "I believe a lot of the details can be worked out over time and that a first mvp version can prove the concept quite simply and be a tremendous help for us wrt understanding the fs-plattform subgraphs etc."
- "Notice that the MCP must be able to capture a graph in a given maven project independently of the current working directory. This flexibility will allow us to make use of the MCP to drive graphitron development with knowledge of our actual graphs."
- Accepted when asked: `capture` starts a Maven process for now. R1283 records "The MCP also runs the model capture" and "The plugin should not have to run maven to bootstrap itself"; here the server starts without Maven and decides what to capture, and a Maven process does the reading until R1284 lands.

## User documentation (first-client check)

> **Let an agent explore a project's graph.** Register the server once:
>
> `claude mcp add graphitron -- jbang --main no.sikt.graphitron.mcp.Main no.sikt:graphitron-mcp:10-SNAPSHOT`
>
> Then ask for what you want to know. The agent captures the project first, by path:
>
> `capture {"project": "/work/fs-plattform/sis/sis-graphql-spec"}`
>
> and asks about it afterwards: `graphs` lists what has been captured, `schema {"graph": "sis", "type": "Student"}` describes a type, and `store.query` answers in SQL, across every graph. Build the project once before capturing it, since its jOOQ classes and services are read from compiled output. After changing a project, capture it again.

## What was tried

A throwaway run, 2026-12-30, on this sandbox: `CaptureMojo` given a store directory, and `mvn -f <project>/pom.xml no.sikt:graphitron-maven-plugin:10-SNAPSHOT:capture` started from an unrelated directory.

- **It works against a project pinning another version.** Two standalone projects whose poms pin `10.0.0-RC66`, a version not present on the machine, were captured by `10-SNAPSHOT` into one store. The pinned plugin was never resolved, and nothing was written in either project.
- **It costs 13 to 32 s a capture**, Maven's start included, for the sakila example's main schema and a small one.
- **A JVM outside Maven, on the same build, opens the store the plugin wrote.** The store's directory is stamped with the build that wrote it, and the stamps agreed. Reopening took 0.2 to 0.3 s in a warm JVM (3.3 s the first time) and closing about 1 s.
- **R973 did not reproduce.** A first capture into an empty store and a second into the same store left every relation at the same row count, apart from the capture's own timing records.
- **An execution's `<configuration>` is silently missed.** Maven gives a goal run from the command line the plugin-level block only. A project configured in its `<execution>` was reported captured, with none of its own schema or tables in the store. `capture@<execution id>` reads it correctly.
- **What a command-line run can tell about executions.** A goal that only reported, run with trunk's plugin eleven times over nine pom shapes, 2026-12-31. Comparing blocks on the merged model named no execution for a project configured at plugin level with a bare or a restating execution, the same inherited from a parent's `pluginManagement`, or one pinning `<storeDirectory>`; and named the right one where an execution alone carried the configuration, added to it, or stood beside a plain one, inherited or not. Asking only whether an execution has a block said yes for all of them. The store named by user property arrived in every shape, and won where `.mvn/maven.config` or `MAVEN_ARGS` named another. A module without the plugin ran without complaint.
- **Two projects with the same graph name overwrite each other.** The second capture replaced the first without a word. `ModelCapture.writeGraph` takes the name over on purpose, which suits a store one workspace owns and not one that holds projects from anywhere.
- **A real reactor module captures whole.** `graphitron-sakila-example` by its own path gave 980 service methods, 187 condition methods and 5 defects, 4 of them saying a sibling module had not been built. A service that comes from an ordinary dependency rather than the project's own reactor is not offered as one, so a schema naming such services draws defects.

Not tried: fs-plattform itself, which the sandbox cannot reach.

## Implementation

**The server captures by running the project's own Maven.** The `capture` tool starts Maven on the named module with `graphitron-maven-plugin:<the server's own version>:capture`, not recursing into child modules, and names the server's store with `-Dgraphitron.capture.store=<directory>`. The version is read from the `pom.properties` Maven puts in the server's own jar, which `GraphitronMcpServer.version()` reads too, the manifest it asks today naming none. `mvn` from the path is used, or the command `GRAPHITRON_MVN` names; the process runs in the project's directory, so its `.mvn` settings, private registries and the developer's credentials apply as in any build of theirs. This reads the configuration through the one decoding that exists, the plugin's. `graphitron-mcp` gains no dependency on the plugin: it names it by coordinates.

`capture` takes `project` (absolute path of a module directory or its pom) and an optional `execution` id. A capture that passes a fixed time limit is stopped and reported. It answers with the graph's name, module, time taken and defect counts, read from the store; a failed build answers with Maven's error lines.

**`CaptureMojo` captures into a store the command line names,** by the property `graphitron.capture.store`, and into the build directory as today without it. The property is read from the session's user properties, which no pom sets, and is no mojo parameter: a value a pom gives a parameter wins over `-D`, so a parameter could be pinned by the project. A project's `.mvn/maven.config` and `MAVEN_ARGS` feed user properties too, and the server's own `-D`, coming after them, wins. `<storeDirectory>` stays `dev`'s alone. A project that writes it in the plugin-level block pins its dev store and nothing about `capture`, with or without a store named.

Naming a store says the run shares it with other projects, and such a run refuses what would otherwise fail in silence; a run into the build directory, and a dev session, behave as they do now.

- *A configuration it cannot see.* A run without an execution id, in a module where an execution's `<configuration>` differs from the plugin's own, fails and names those executions. Both are compared as whole blocks on the model Maven hands the mojo, where the plugin-level block is already merged into each execution, so an execution that adds nothing is equal to it and a parent pom's part is counted. No parameter is read, so no second reading of the configuration arises. Naming the execution is always right. What the plugin-level block says beside executions that all differ from it is no graph the project's build makes, and is not reachable without naming one.
- *A module that does not use graphitron.* One whose model has no `graphitron-maven-plugin` fails and says so, where it would be captured as a graph with no schema.
- *A name another project holds.* A graph name the store records against another base directory fails and names both directories, before any row is written. The caller states this policy to the capture in `graphitron-model`, where taking the name over stays the default: a moved checkout, or worktrees sharing a pinned dev store, rely on it.

`docs/manual/reference/mojo-configuration.adoc` gains the property and the refusals in the same change, and the javadoc of `CaptureMojo.resolveStoreDirectory` ("one store per module") changes with it.

**One server, one store.** The server makes a store directory of its own at start and removes it at exit, so servers side by side never meet. A file store admits one process, so the server gives its store up while a capture's Maven process writes. One class owns that: it is either open, with the store and every reader minted from it, or capturing a named project since a stated time. To capture, it lets the reads in progress finish, closes the readers and then the store, runs Maven, and opens the store and mints the readers again, whether the capture succeeded or not. Tools ask it for a reader at each call where today they are handed one at construction. A tool called during a capture answers which project is being captured and since when, rather than waiting; a second capture is answered the same way. Its file is temporary and closed often, so neither the server nor a capture into a named store compacts it on close. The one `StoreUse` that does not compact today is the test population's; the uses these two need are added beside it, and the plugin's open of a named store states its own.

**A stdio `main` in `graphitron-mcp`.** Building the tool list is separated from the Jetty transport in `GraphitronMcpServer`'s constructor, so `graphitron:dev` and the new `Main` share it. The pinned SDK ships `StdioServerTransportProvider`. Only the protocol may reach standard output; logging goes to standard error. The embedder is not started, so `catalog.search` and `docs.search` are not offered, though their jars still download. `execute` and the store console are not offered either, nor the `directives` resource, which reads one graph and cannot be told which; `store.query` reaches the same rows. The server has an instructions text of its own, since today's speaks of `graphitron:dev`.

**Every tool is asked about a graph.** `status`, `schema`, `code`, `catalog.tables`, `catalog.describe`, `diagnostics` and `diagnostics.aggregate` take a `graph` argument, resolved per call where `Handles.reading` fixes one name for the server's life. With one graph in the store it may be left out, and the answer names the graph used. With several, leaving it out is refused with their names. `graphitron:dev` keeps answering for its session's graph when it is left out.

A new `graphs` tool lists each graph with its supergraph, directory, when it was last captured, and whether that capture finished.

**Questions across graphs are SQL.** R776's `store.query` answers them, and names any graph whose capture is unfinished or failed beside its rows.

**Where this departs from the plan as approved, and what it left open.**

- *A capture writes a copy of the store.* It was to write the server's store itself. Killing the Maven process while it wrote left a file H2 never opens again (`Unable to read the page at position ...`), and with it every graph captured before. The server now lends a copy and takes it up when the process ends by itself, failed or not; after a stopped capture, or one whose store will not open, the store from before is kept. This also answers the open question about `mvnd`, whose daemon goes on writing after its client is killed: it writes to the discarded copy.
- *A relative path in `graphitron.capture.store`* is resolved against the module. The server passes an absolute one.
- *An execution id the pom does not have* is treated as no id, so it is refused exactly where an execution would be missed. Maven itself says nothing about an unknown id.
- *Maven runs on the Java the server runs on,* set as its `JAVA_HOME`, since the plugin needs that version and a shell's may be older.
- *The stdio round trip* is `AgentServerIT` in `graphitron-maven-plugin`, run by failsafe after the invoker tests, whose projects and installed plugin it captures.

**When a capture no longer needs a process of its own,** with R1284 called in the server's own JVM and not as a program with a store of its own, `MavenCapturer`, the lending and copying in `ServedStore`, and `graphitron.capture.store` with its refusal of unseen configuration all go. The refusal of a name another project holds stays.

## Tests

- `graphitron-model`: under the refusing policy, a graph name recorded against another directory is refused and the first graph's rows are untouched, and the same directory again is a recapture; under the default the name is taken over.
- `graphitron-maven-plugin`, invoker tier: a project configured in its execution, captured into a named store, is refused without the id and captured with it, and without a named store runs as today; a project configured at plugin level with a bound execution is captured into a named store without an id; one that pins `<storeDirectory>` there is captured into the named store, its own store directory untouched, and into its build directory without one; one whose `.mvn/maven.config` names another store is captured into the one the command names; a second project of a graph name the store holds is refused, which shows the plugin asks for the refusing policy; a module without the plugin is refused; a project pinning a version that does not exist is captured into a named store.
- `graphitron-mcp`, handler tier: `graph` left out with none, one and several graphs, and an unknown name; `graphs`; the answer given while a capture runs, and reads that work again after one that succeeded, failed or was stopped, with a stand-in for the Maven process.
- One stdio round trip: start `Main` in an unrelated directory, capture two projects, ask about each and across both, and assert that standard output carried only the protocol.

**Acceptance on fs-plattform,** by a developer who can reach it: a graphitron session captures all ten subgraphs by path and answers questions about them. The time and the defects per subgraph are recorded in R1283.

## Known limits

- The project must have been built, and its dependencies resolvable, as for its own build. An unbuilt sibling is reported as a module defect.
- The plugin and the server must be the same build. Rebuilding graphitron locally means restarting the server; a capture that then writes to a store of another stamp is reported as such, never answered from as an empty graph.
- Defects are shown, and the refusals only the generator raises are not (R1228's "The generator writes nothing to the store").
- What a graph's types bind to can depend on which graphs were captured before it (R876's node "A graph's `code_` and `sql_` answers are a function of its own sources, whatever else the store holds"). The instructions say so.
- The store lasts as long as the agent's session; each session captures what it needs again, at 13 to 32 s a graph as measured here.
- Two checkouts of one project cannot be held by one server, their graphs having one name.
- `capture` finds the graph it read by the time the store dates it, so a clock set back during a capture has it answer that another build wrote the graph.
- Two executions of one module that share a graph name still replace each other (R1198).

## Other solutions we've considered

- **Land R1284 first.** It captures without a Maven process, through a configuration decoder shared with the plugin, and is the better end state. It is a larger change still in review. When it lands it replaces what `capture` does inside; the tool, its arguments and everything that reads the store stay.
- **Read poms in the server now, as R1284's spike did.** A second decoding of the configuration, which Alf ruled out there.
- **Serve only the module the server was started in,** R1283's earlier recommendation. It answers nothing about graphs elsewhere, which is what this is for.
- **Have a person fill the store and the server only read it.** Smaller, but the agent could not capture what it needs when it needs it.

## Open questions

To try with the acceptance on fs-plattform:

- The time to capture, and the store's size, open and close on both sides, with all ten fs-plattform subgraphs.

## Architect consult

Consulted 2026-12-30 at the design fork and again on the draft. It recommended composing `CaptureMojo`, a stdio `main`, a per-call `graph` argument and R776 over waiting for R1284, as an item of its own: taken, with the server running the capture where it had a person do so, after Alf's second ruling. On the draft it found the name refusal would break moved checkouts and shared dev stores, that a refusal reading other executions' content is a second decoding, and that readers minted once would outlive the store: all three reshaped the plan. Its cuts (a store kept between sessions, wrapper detection, a caller-set time limit, defect counts in `graphs`) are taken.

Consulted again 2026-12-31 on the revision after review round 1: it found both findings settled, that a pom is not the only thing beside the command line that feeds user properties, that the only store use that does not compact is the tests', and that no test showed the plugin choosing the refusing policy: all taken.

Consulted 2026-12-31 on the implementation, before handover. Taken: the defect counts of a capture are read through the door that guards one graph's rows, where a wrapper had hidden them from the census test; `graphs` says a capture was interrupted, and where it stopped, as the other tools do; whether a capture finished is read from the column R1303 gave it, and worked out nowhere; the manual says which Java Maven runs on and what the dev server shows of a store with several graphs. Left for later: resolving a call's graph is written twice, in `ToolStore` and `ServedStore`, and `Handles` carries two store-level questions for it, to be settled when R1283 retires the dev server's half; and whether the copied file should be compacted, to be decided from the file sizes and copy times of the fs-plattform acceptance run.

**Acceptance on fs-plattform is not done.** The implementing session cannot reach it.

## Reviewer findings

Round 1, Spec → Ready review (session_01WkW2JErmufMqqybPxtLDkm), 2026-12-30: request revisions, on both questions.

The goal is clear: an agent starts one server itself, names Maven modules by path, and asks about their graphs one at a time or together, captured by the server's graphitron and with the projects untouched. The shape fits, composing `CaptureMojo`, `Handles` and the store as they are. Two mechanisms the plan rests on do not work in Maven as described, each reproduced with `help:effective-pom` on a throwaway pom.

1. **A project that pins `<storeDirectory>` is not captured into the server's store (question 1).** A value in the pom wins over `-D` for the same parameter. `storeDirectory` is a documented `dev` parameter, and written in the plugin-level block it would reach `capture` too once `CaptureMojo` has a parameter of that name. The server's `-Dgraphitron.store.directory` is then ignored without a word: the capture writes into, or is locked out of, the project's own dev store, and the server reopens a store without the graph. That breaks "the project is read, never changed" and is a third silent failure. The same pom also moves a plain `mvn graphitron:capture` out of the build directory and under the refusing policy, which the plan says does not change. Satisfied when the plan says how the server's directory wins whatever the pom holds, what a plugin-level `<storeDirectory>` means to `capture`, and has an invoker test with one pinned.

   > *Author, 2026-12-31:* taken. The store is named by the user property `graphitron.capture.store`, which no pom can set, and `CaptureMojo` gets no parameter; `<storeDirectory>` keeps meaning nothing to `capture`. The invoker tier has a project that pins it, with and without a named store.
2. **The unseen-configuration refusal fires on projects where nothing is unseen (question 2).** Maven merges the plugin-level block into every execution when it builds the model, so in the project a mojo is given, an execution with no `<configuration>` of its own carries one whenever the plugin has one. "Whether the block is there" therefore refuses the ordinary project, configured at plugin level with a `generate` execution bound, whose command-line run reads everything; the `capture {"project": ...}` in the user documentation would fail there. The pom as written tells the two apart but leaves out what a parent pom contributes. Satisfied when the plan names a test that holds on the merged model (whether an execution's block differs from the plugin's is one, and reads no parameter), and the invoker tier has a project configured at plugin level with a bound execution, captured into a named store without an id.

   > *Author, 2026-12-31:* taken, with the test you name: the blocks are compared whole on the merged model. Tried over nine pom shapes, listed under *What was tried*, and both kinds of project are in the invoker tier. The trial also showed that a module without the plugin is captured as an empty graph, now refused.

Non-blocking:

- `GraphitronMcpServer.version()` cannot supply "the server's own version": the installed jar's manifest has no implementation version, so it answers `dev`.
- The `directives` resource reads one graph through `Handles` and takes no argument; the plan does not say what it answers with several graphs in the store.

> *Author, 2026-12-31:* both taken. The version comes from the jar's `pom.properties`; the `directives` resource is not offered by this server.

Ready once 1 and 2 are settled in the plan.

Round 2 (session_01WkW2JErmufMqqybPxtLDkm), 2026-12-31: sign off. The store is named by a user property that no pom can set, so a pinned `<storeDirectory>` means nothing to `capture`; the refusal compares whole blocks on the merged model, so a project configured at plugin level is captured without an id. Each has its invoker tests, and both non-blocking points are answered.
