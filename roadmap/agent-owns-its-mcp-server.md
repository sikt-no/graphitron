---
id: R1283
title: "An agent's own MCP server holds the whole supergraph its reactor builds"
status: Spec
bucket: architecture
priority: 2
theme: tooling
depends-on: []
created: 2026-12-19
last-updated: 2026-12-30
---

# An agent's own MCP server holds the whole supergraph its reactor builds

## Goal

A Claude Code instance asked to meet a user's requirement in a graphitron project is effective when it understands the graph it is changing: which types and fields exist, what each binds to in the database and the code, which subgraph owns what, how the subgraphs meet in their supergraph, and what graphitron will accept or refuse. That graph is the critical source of knowledge, and the fact store is its representation in a form the agent's MCP server can query and reason over. This item makes that knowledge the agent's own: the agent's MCP server holds the whole supergraph its reactor builds and answers from it, so the agent can find where a requirement lands, what it touches across subgraphs, and what a change would do, before it writes a line.

Today the MCP server lives inside the `mvn graphitron:dev` JVM, which someone has to start by hand, on a port fixed at `8488` that allows one per machine, and it answers about the one module the session was started in. Peer subgraphs' facts may sit in the same store, but every read leads with the session's own graph, so an agent working on one subgraph cannot see the others. The first cost is paid before any of that: very few sessions use the server at all, because it answers only while a dev server someone started is running (Alf, 2026-12-29, under *Decided*). A server the agent cannot start by itself is a server the agent does not have, whatever it could answer.

When this item lands, the agent can, across every subgraph of the reactor:

- **Locate.** Find the types, fields, tables and services a requirement stated in words is about, by name or by meaning, wherever in the supergraph they are. Today only the catalog and the manual are searchable; `schema` takes an exact type name.
- **See impact.** Given a coordinate, see what references it, inside its own subgraph and from its peers: `@key`s and entity extensions, `@reference` paths, the services and conditions that name it. The store holds these references (the reference-entry and code-reference-site families); no tool asks them today.
- **Find precedent.** Find an existing pattern to copy, such as a field that joins two tables through a `@reference`, or a mutation writing a given table.
- **Design in the style of what exists.** Asked to add to the API, the agent drafts schema the way the project already writes it, and binds it to what already exists: how this supergraph names and shapes a list, a connection, a mutation and its payload, which tables, columns, services and methods already carry the concept, and what is missing and must be written. The store holds all of it, schema, database and code alike.
- **Read a binding whole.** A type's or field's table, join path and backing class in one answer.
- **Know what graphitron will accept.** Every refusal and defect the capture raises, for any subgraph, and the supergraph-scope ones (such as typeId uniqueness) across them.
- **Do it within its context.** Every answer is bounded and leads with a summary; the agent reaches an item by search or by coordinate rather than by listing; a list says its total and pages. A dump of thousands of types or tens of thousands of fields is never the default. Today `schema` pages a hundred types at a time with every field of each, and `diagnostics` reads every row before paging in memory, which does not hold at fs-plattform's scale (thousands of types, tens of thousands of fields).
- **Know how current an answer is.** Every answer says which graphs it covers and how current they are; a recapture inside a call is reported, not silent; while the store is still being captured the agent is told so, and no call blocks without bound.

What changes structurally to make that possible:

- **One server, one store, the whole reactor.** The server discovers every graphitron-configured subgraph of the multi-module build it was started in and captures all of them into the one store it owns, so the agent sees every graph in the reactor as one supergraph.
- **The store is how the server understands the project.** It runs the model capture itself, without running the generator, answers from what the store holds, and decides what needs doing (what to recapture, what to build) from it.
- **Current when asked.** The server brings the store up to date when something it is asked depends on has changed, rather than on a watcher's schedule.
- **The agent drives the loop.** Working through the server is a development flow of its own, in which the dev server takes no part. The agent edits, asks the server to capture and to generate when it chooses, and reads the outcome in the answer; no watcher decides when a round runs. The dev server's loop stays for a person at an editor.
- **The server's version is its own.** A project upgrades the server without upgrading the graphitron its build pins. It shares no store with the dev server or with anything the build writes: what it answers from, it captured itself, so a newer server meets nothing an older graphitron wrote.
- **The agent owns the server.** The agent's client launches it as a regular Java program over stdio, from the command the project registers, with no step a person takes first: no dev server to start, no port to free, no build to have run. Its life is the agent's session. Any number of worktrees and agents run side by side, and a crash in one takes nothing else down.
- **Building is a developer's build.** Tools that build run Maven as a developer would, `mvnd` included.
- **`graphitron:dev` stops hosting the MCP server.** The language server is out of scope and stays where it is.
- **The Maven plugin is detached from the MCP server.** The server needs no part of `graphitron-maven-plugin`, and the plugin no longer depends on `graphitron-mcp` (today it does, to host the server in `DevMojo`), so the MCP module's RAG stack and its natives leave the plugin's classpath. What the two still share lives below both, in `graphitron-model`.
- **The `javac_` family is retired.** It transcribes the dev loop's in-process javac round over the generated sources into `javac_diagnostic`, wholesale, one graph's partition replaced per round. Its own writer's javadoc says the store is "a delivery channel, not a cache" for it: nothing derives from it, its one reader is the `diagnostic` view's `compile` arm, and the only consumer of that arm is the MCP `diagnostics` tool, the LSP filtering it out and the lsp-compile-diagnostics-publish item not planning to read it from the store. It is a fact about the generator's output rather than about the graph, and once the server leaves the dev JVM its channel has no recipient; compile errors reach the agent as the output of a build it ran. `CompileFacts`, `javac_diagnostic`, the `compile` arm and the `compile` value of the `diagnostics` tool's `source` go.

### Graphitron's own developers

The same server serves the people building graphitron. Pointed at a consumer reactor such as fs-plattform, with the newest graphitron (a trunk snapshot or a local build) rather than the version the consumer's poms pin, it captures every subgraph of that reactor with the newest capture, and a graphitron session can ask the store directly what it made of them: which defects and refusals the newest capture raises across sis, opptak-subgraph, utdanningsregisteret and the rest, how they differ from what the pinned version accepts, and what a whole-reactor capture costs. Today that knowledge arrives second-hand, from a separate consumer session building against a trunk snapshot and reporting back ("reported by the fs-plattform session and not verified from here"), and nothing has measured a capture of a whole consumer reactor. So the server's graphitron version is chosen by whoever launches it, independently of the consumer's pom, and a consumer's poms and build are read, never changed.

### How we will know

- **For adoption:** from a fresh checkout of a consumer project, with nothing running, an agent's first tool call is answered, and the time from launch to that answer is recorded. Before anything else this item is judged on whether sessions that have the server registered use it.
- **For an agent meeting requirements:** a small set of real requirements from fs-plattform work, replayed by an agent with and without the server; success is the agent reaching a correct change with fewer tool calls and less context spent. Qualitative to begin with, recorded either way.
- **For graphitron's developers:** a capture of the whole fs-plattform reactor with trunk completes, its cost is recorded, and the difference between its defects and refusals and what the pinned version accepts is readable from the store.

## Decided

Rulings from Alf, 2026-12-19, which the plan must hold to:

- "The question is what would make a claude code instance effective at using graphitron to answer requirements for the user. The current graph is a critical source of knowledge and the store is a representation of this in a form the MCP should be able to leverage. The agent must be able to see all graphs in the reactor since they're part of a single supergraph."
- "Running the newest graphitron capture against the entire fs reactor would be amazing."
- "Let's make sure the spec mentions that the maven plugin is detached from the MCP. It's no longer needed when this lands."
- On the `javac_` gatherer: "Seems to me that it's redundant and shouldn't need to be captured into the store?"
- "We leave the lsp behind and focus on the MCP."
- "Each lsp and MCP instance own their own stores." / "One MCP instance, one store. Multiple subgraphs in a reactor go to the same store."
- "Re-scanning can be done on a need basis rather than continuously. Especially in the agentic flow where the agent knows when changes were made."
- "I don't think the MCP should run as a maven goal. It should run as a regular Java program." JBang is a candidate for launching it.
- "The plugin should not have to run maven to bootstrap itself." / "I would have thought that we could leverage maven libraries."
- "The MCP has tools, some fire off builds and that should use maven like developers." / "The mcp should be able to leverage mvnd."
- "The MCP also runs the model capture etc and uses the store to understand and decide what should be done etc."
- "The generator is not allowed to write to the store." Recorded as R1228's "The generator writes nothing to the store"; until it is done the dev loop loads the walk's refusals into the store, so a server that only captures would not see them.

Rulings from Alf, 2026-12-29:

- "Enn så lenge er det veldig få som faktisk bruker MCP, for den krever at dev-serveren kjører, og det funker ikke så godt." Adoption is the first problem this item solves, ahead of what the tools answer.
- "Så med ny arkitektur for MCP så bør agenten kunne starte den selv, f.eks. ved hjelp av JBang." The agent starts the server itself; JBang remains the candidate, not yet the decision.
- On the embedder the server carries for search by meaning: "Den er en ganske stor og tung avhengighet, og hovedspørsmålet her er hva er det som vil gi en virkelig god MCP for Graphitron?" What the server carries is weighed against what makes it good for an agent, which the open question *What search by meaning costs and buys* takes.
- The server is upgraded apart from the project's graphitron version: a project takes a newer server without bumping the plugin its build pins, so the server can be experimented with and improved at its own pace. Confirmed by Alf when asked whether the point belongs here, with the correction that it rests on no shared store: "Ja, men ikke slik du sier. MCP-en eier sin egen store. Vi deler ikke store med DevServer." The server captures into a store of its own with its own version of the capture, so no store written by another graphitron version is ever read, and the store's layout is no contract between versions.
- "Et annet viktig poeng det er at en grafidron-utviklingsflyt med MCP blir en ny slags rotflyt. Hvor dev-serveren kan ikke bli brukt i det hele tatt." Developing with the server is a flow of its own, beside the dev server's and not on top of it: a session working through the server never starts `graphitron:dev` and needs nothing from it.
- "Dersom MCP-en har tools som lar agenten utføre en generering, når agenten vil, da setter vi plutselig agenten i sentrum. For utviklingsloopen." Stated as a condition, and taken as the direction: with a tool that generates when the agent asks, the agent drives the development loop, where today a watcher in the dev JVM does.
- "Det er en intensjon at grafidron skal fungere godt sammen med Quarkus. Quarkus har en MCP selv. Den har en overordnet MCP osv." Working well beside Quarkus is an intention for this server, and Quarkus brings an MCP server of its own that an agent in the same project also has.
- "Tanken min her Quarkus har noe som kalles kontinuerlig testingsmodus. Det er uklart om det er relevant for oss, men dersom det er relevant, så burde vi samarbeide med det. En ting vi har sett underveis her, er at vi gjerne har tester på forskjellige nivå, og mesteparten av testene våre ligger ikke i Quarkus-applikasjonen. De ligger lenger ned i stacken, på servicenivå, yoke-nivå eller DB-nivå." Whether Quarkus' continuous testing is relevant is not known; if it is, the server works with it rather than beside it. Most of a consumer's tests sit below the Quarkus application, at the service, the jOOQ ("yoke" as transcribed, read here as jOOQ) and the database level.
- "Tanken er at MCP-en bør ha full oversikt over vårt eksisterende skjema, og dermed bør ha veldig gode grunnlag for å kunne designe skjemaet i samme stil som det vi allerede har." Followed by "og det her Onyx og slike ting kommer inn i bildet" (ONNX, as transcribed): designing in the style of what exists is where search by meaning earns its place, if it does.
- "Modellen vår, Grafhydron sin modell, den er på engelsk, men det er irrelevant for det innholdet i modellen som er relevant for det kontinenten populerer den med. Så skjemaet til FS er i all hovedsak på norsk. Og dermed så vil innholdet i modellen være på norsk." What a consumer fills the store with is in the consumer's language, Norwegian for FS; the store's own relation and column names being English says nothing about it.
- "Et annet viktig poeng det er at pga. måten Grafitron fungerer, så sitter vi med en modell som er full av alt som allerede finnes av databaser, tabeller, metoder og service kode og alt. Så Grafitron sitter plutselig med all informasjonen som skal til." The store already holds what designing an API against the existing system needs; the server's work is to make it askable.

Rulings from Alf, 2026-12-30:

- "I believe a lot of the details can be worked out over time and that a first mvp version can prove the concept quite simply and be a tremendous help for us wrt understanding the fs-plattform subgraphs etc." The first landing is R1310 "An agent can capture any Maven project's graph and ask about it, from any directory".
- "Notice that the MCP must be able to capture a graph in a given maven project independently of the current working directory. This flexibility will allow us to make use of the MCP to drive graphitron development with knowledge of our actual graphs." The set of graphs a server holds is therefore not bounded by the build it was started in. Where this item says "the reactor", that is the set it finds by itself; fs-plattform is ten reactors with no root pom, so the set may also be named, project by project.

## What the tree already has

Facts the plan can lean on, not choices:

- Capture runs from values, without a mojo (`GraphitronStore.capture` over a `GraphIdentity`, a `SubjectConfig`, a classpath and a class loader), and runs no generator.
- One store holds many graphs, partitioned by `graph_name`; a source two graphs share is read once.
- Workspace discovery (outermost aggregator, its modules, a sibling read from its own output) exists in `AbstractRewriteMojo`.
- A recapture into a held store re-reads only what its stamps say changed.
- Every MCP tool except `execute` answers from the store alone; the transport is a small part of `GraphitronMcpServer`, and the pinned MCP SDK ships a stdio transport.
- Search by meaning is two tools, `catalog.search` and `docs.search`, over one embedder (`BgeEmbedder`, langchain4j's `bge-small-en-v15-q`, an English model bundled in its jar) and a Lucene HNSW store. On the classpath that is `onnxruntime` 88.6 MB, the model's jar 23.4 MB and `tokenizers` 17.8 MB, about 130 MB against `lucene-core`'s 4.3 MB, with native libraries loaded through JNI (sizes of the jars in a local repository, 2026-12-29). Everything else the server answers is jOOQ over the store.
- The audit `roadmap/audits/2026-11-11-what-a-capture-costs-by-store.md` measured one graph's capture into an empty and a populated store; nothing has measured a whole multi-module consumer.

## What R1310's server did on fs-plattform

2027-01-01, with the server built from trunk at `5ba8891040` (jOOQ 3.21.10) and started from its jar in an unrelated directory, against fs-plattform's `main` at `11058db8d5`, whose poms pin graphitron `10.0.0-RC66`. Each module was built first with its tests skipped. One server captured them by path, one after another, into one store.

[cols="3,2,1,1,1"]
|===
|Subgraph |Execution named |Seconds |Errors |Warnings

|`fskode-subgraph` |`generate` |19 |3 |15
|`opptak-subgraph` |none, then `generate` |50, then 37 |88 |719
|`utdanningsregisteret-graphql-spec` |`generate` |41 |45 |46
|`sis-graphql-spec` (graphitron 9.4.4) |none |no schema read |- |-
|===

- The store then held 75, 1360 and 324 types for the three, asked across them in one `store.query`, and `schema` without a graph was refused with their names. Standard output carried only the protocol.
- `fskode-subgraph` without an execution was refused, naming `generate`; `opptak-subgraph`, whose second execution adds nothing, was captured without one. A second capture of a graph replaced it in place.
- `sis-graphql-spec` is on graphitron 9.4.4, the generator before the rewrite, and is configured in that generator's shape (`<transform><schemaRootDirectories>`, no `<schemaInputs>`). It was refused first for a second jOOQ in its plugin block (`org.jooq.pro:jooq:3.20.11` beside the server's 3.21.10). With that block removed, its three entries being module dependencies already, it was captured in 24 s as a graph with none of its schema: graphitron's own types and one error, that the schema has no query type. A module configured for the old generator is captured as an empty graph, where a module without the plugin is refused. It becomes a subgraph to ask about when it moves to the rewrite.
- The errors are what today's graphitron says of schemas written for RC66, the breaking changes since included; they are not judged here.
- Not tried: `hendelseslogg` and `tilgangsstyring`, whose local databases on this machine are older than their changelogs; `kompetanse`, whose database needs secrets this machine does not hold; `kreg`; `node-subgraph` and `supergraph`, which carry no graphitron execution of their own.

## Open questions

To be researched before the plan is written, not answered here:

- **What an agent needs from the graph to meet a requirement.** Which questions an agent asks on the way from a user's requirement to a change (where it lands, which subgraph owns it, what it binds, what peers extend or reference it, what graphitron would refuse), which of them today's tools answer, and which the store holds but no tool asks. Worth grounding in real sessions rather than guessed.

- **What search by meaning costs and buys.** Whether *Locate* needs an embedder at all. The exact answers (a binding, what references a coordinate, what graphitron refuses) come from the store and need none; search by meaning serves the first step alone, from a requirement in words to a coordinate. Against it: about 130 MB of download for a server an agent launches on demand, natives that Java's tightening of native access may make each consumer enable by a flag, an index built per graph at warm-up, an English model over a catalog whose comments are Norwegian (R470), and a test that fails under parallel load (R538). What the store holds for FS is Norwegian (Alf, under *Decided*), so the embedder as it stands is the wrong measure of search by meaning: an English model over Norwegian names and comments. Designing in the style of what exists asks two different things of the server. Style is structural and needs no embedding: how lists, connections and payloads are shaped and named is a count over the store. Finding what already carries a concept is where meaning matters, when the requirement's words are not the schema's; Norwegian compounds make plain text search weaker there than in English. To be measured on the real requirements this item already asks for, over fs-plattform's content: text search with a Norwegian analyzer, a multilingual embedder (R470), and the embedder as it stands, each on whether it finds the existing table, service or type a requirement is about; and how far an agent that rephrases its own query closes the gap for text search. The candidates are to keep the embedder, to make it an optional module the registered command adds, or to drop it. Recommended, pending Alf: decide from the measurement, and until then let no part of the plan depend on the embedder being there.
- **Launching without a person.** What the registered command is, and what it needs on the machine. With JBang: whether the server is resolved from its Maven coordinates or from a script the project commits, where the artifact comes from for a consumer behind a private repository and for one offline, what a cold launch costs (resolving, downloading and starting, against a tool call's patience) and a warm one, which Java it runs on when the project builds on another, and what the agent is told when JBang itself is not installed. The alternative that needs nothing installed beyond Maven is a command the plugin prints or writes; it is weighed against the ruling that the server is no Maven goal.
- **Where the store lives.** In memory, on disk in a location the server owns, or something else, and what follows for start-up cost, recapture and cleanup.
- **Reading the workspace without running Maven.** How the server gets each subgraph's configuration and compile classpath through Maven's libraries, and how that relates to how the plugin's mojos read the same configuration. The way R1310 reads it today is the baseline to beat: a Maven process per capture, 19 to 50 s a subgraph on fs-plattform with Maven's start included, and a copy of the store lent to it each time. Running the plugin has a consequence of its own: Maven puts the pom's `<plugin><dependencies>`, chosen for the pinned version, in the classloader of the server's graphitron. In `sis` they brought `org.jooq.pro:jooq:3.20.11` beside 3.21.10 and the capture was refused, though all three entries were on the module's compile classpath already. Read through Maven's libraries, as R1284 plans, there is no plugin classloader, and whether those dependencies are read at all becomes part of R1284's one reading of a graph's configuration.
- **What "changed" means.** How the server knows the store is out of date when asked (what it checks, what counts as moved, including new and removed files and poms), given that the agent's word alone cannot vouch for files it did not touch.
- **Deciding from the store.** Which facts decide what to recapture and what to build, and how that choice is reported to the agent. Two inputs from R1310's run: a module configured in an execution is captured only with that execution named (`fskode-subgraph` needs `generate`, and the refusal names it, so an agent can retry), and, read from the poms rather than the run, a reactor's modules are not all subgraphs (`node-subgraph` and `supergraph` in fs-plattform carry no graphitron execution).
- **Generating when the agent asks.** What the tool is that runs a generation: whether the server runs the generator itself, which then is the server's version of it, or runs the project's build, which is the pinned one; the two can differ now that the server's version is its own, and the agent must be told which wrote the files. What it returns (the files written, the refusals, what a compile of them says), and what it does while a build the developer started is writing the same output.
- **Beside Quarkus.** A consumer's application is a Quarkus one, and Quarkus gives the agent an MCP server of its own. To be read from Quarkus' documentation and tried in fs-plattform before the plan is written, none of it verified here: what that server offers and how it is started, whether it lives only while Quarkus' dev mode runs (the limit this item removes for graphitron's own), and how two servers divide an agent's attention, so that one question has one place to ask it. The candidates are two servers registered side by side with tool names and instructions that tell them apart, or graphitron's answers reached through Quarkus' server where a project runs it; the second must not bring back a process a person has to start.
- **Running the tests an edit reaches.** Whether Quarkus' continuous testing has a part here is open (Alf, under *Decided*). It re-runs the tests of the Quarkus application as code changes; most of a consumer's tests are in modules below it, at the service, jOOQ and database level, which a test mode of the application module may not reach at all. To be found out: which modules it covers in a reactor such as fs-plattform, and whether its results can be read by an agent. If it covers too little, the question becomes what the server offers for the levels below: from the store, which generated code and which tables an edit touched, and so which modules' tests are worth running through the build tools.
- **What has to be built first, and by what.** A capture reads the project's compiled output: its jOOQ classes, services and conditions. In fs-plattform the jOOQ classes are generated from a running local database, so a subgraph can be captured only where its database is up and current. On 2027-01-01 four of eight could be built on one machine: two databases were older than their changelogs, one needed secrets the machine did not hold, one did not answer. What the server can answer is bounded by what can be built. The candidates, a fork for Alf and Filip: the capture stores what is missing as a defect and the server reports it, as R1284 has a graph it does not capture say why in the store; the capture reads the last build output it finds and says how old it is, which the dev loop's `StaleModuleDefects` and R1284's open question on stale siblings already do in part; the server runs the build itself, as *Build tools* asks, which fails the same way where the database is down; the graph is captured without its catalog and the missing catalog recorded as a defect, R1284's interim shape; or the catalog is taken from somewhere other than the compiled classes. The last pulls against the store's direction: the classes jOOQ generates are code facts (`docs/architecture/explanation/modeling-discipline.adoc`), a catalog read elsewhere gives `sql_` rows with no `code_` under them and describes something other than what `generate` sees, and the one precedent for reading the live database, R1184, reads it beside the generated model rather than in its place. It would need a ruling on a new corpus.
- **Build tools.** Which builds the server runs, how it runs Maven (`mvnd`, the wrapper, plain `mvn`), and how a build's outcome reaches the agent. Whether `execute` belongs here.
- **Versions.** The server captures with whichever graphitron it was launched as, newest included, against poms that may pin an older plugin: how it reads an older plugin's configuration, how it reports what an older version would have said differently, and what a consumer who wants the pinned version launches. R1310's run on fs-plattform gives three facts to start from. Poms pinning RC60 and RC66 are read as they are. A pom on 9.x (`sis`, 9.4.4) is configured in the old generator's shape, which today's plugin does not read, and is captured as a graph without its schema, with one error, that the schema has no query type: a defect raised on a schema the capture never read, valid for the version it was written for, and so a false one. R1284's rule that a parameter the running graphitron does not know is a configuration defect at that parameter covers this case without a version floor: `<transform>` and `<schemaRootDirectories>` would be stated as such, with the pinned version named beside them. Recommended: rely on that rule, in the store as every verdict is; a version floor on top would be a second rule for the same case, and is Alf's or Filip's to ask for. The third fact, plugin `<dependencies>` colliding with the server's graphitron, is under *Reading the workspace without running Maven*.
- **The supergraph at the tool surface.** How tools present the supergraph and address one subgraph within it, and how answers across subgraphs are shaped; R643's peer doctrine (one peer-set predicate, payload from SDL-derived families only) is the starting point.
- **Where "real sessions" come from.** fs-plattform session transcripts, a list of requirements Alf supplies, or both; otherwise the first question gets guessed.
- **Addressing in a multi-graph store.** Whether a coordinate carries its subgraph (`sis:Type.field`), what the scope is when none is given, and how a type several subgraphs declare (an entity) answers: once, or once per subgraph. Every tool today is built around one graph name.
- **Ranking and summarising.** What orders hits from a search across all subgraphs, and what summary leads. Today's instruction that an answer's first line summarises the whole set is a base to carry forward.
- **Shared database catalogs.** Whether the subgraphs share one database, so `catalog.*` answers once for the supergraph; an input to what a whole-reactor capture costs. `catalog.search` builds an embedding index per graph at warm-up today, a start-up cost multiplied by the number of subgraphs.
- **Registration.** How a consumer registers the server (a JBang command in a committed `.mcp.json`) and where it is launched (the reactor root), which the manual will need to say; and how the registered command names the server's version, which is chosen apart from the plugin's on purpose: whether it is pinned in the committed command, or follows the newest release, and how a session learns which one answered. *Versions* takes what the server says where its capture and the pinned plugin's would differ.
- **Teaching the agent.** The ambient instructions and the `about` prompt are written for the dev JVM; how the server teaches an agent to work a supergraph (search, then coordinate, then drill down).
- **Peer doctrine for a server with no home graph.** R643's inherited rules (peer answers from SDL-derived families only, never graph-private families or configuration rows) were written for a session that belongs to one graph and looks at its peers. This server has no home graph and promises every subgraph's database and code bindings. Recommended, pending Alf: every graph is first-class here, and the peer set only scopes supergraph-wide questions; R643's inherited constraints would then need the same restatement.
- **Composition.** Whether full supergraph composition errors are in scope. No composer was found in the tree; recommended, pending Alf: out of scope, graphitron does not compose.
- **Trying an edit before writing it.** The goal says "what a change would do, before it writes a line", which implies a dry run (hand the server proposed SDL, get the capture's verdict, touch no file); writing the file and recapturing may be enough if recapture is fast. Recommended: keep open until recapture cost is known.
- **The SQL escape hatch.** Whether R776's read-only SQL becomes the agent's fallback for questions no tool covers, here or after.
- **Leaving `graphitron:dev`.** What `dev` keeps, and the order of the move relative to R1228's node. With the agent's flow a root flow of its own, also what the manual tells a project that has both: which one a session uses, and that they share nothing.

## Retired vocabulary

When the server captures through `graphitron-capture` in its own JVM (R1284) rather than a Maven process: `MavenCapturer`, `GRAPHITRON_MVN`, the lending and copying of a store copy in `ServedStore`, the user property `graphitron.capture.store`, and `CaptureMojo`'s refusal of an execution's configuration the run would not see. The refusal of a graph name another directory holds stays.

## Related items

No active item is absorbed wholesale: every MCP and dev-loop item keeps a goal of its own. Whether to absorb the halves below, or re-scope their items, is to be decided with Alf.

**Partly absorbed, or their premise changes**

- R643 "The language server navigates across a supergraph's peer subgraphs" (Backlog): its MCP half, peer enumeration and peer schema questions, moved here (Alf, 2026-12-19), and R643 now covers only the LSP's cross-subgraph navigation. Its inherited peer doctrine (one peer-set predicate, minted by whichever item lands first; peer payload from SDL-derived families only; never graph-private families or configuration rows) binds this item too.
- R913 "An agent re-reads every diagnostic to learn what one edit changed" (Backlog): the capture-finished notification assumes a dev JVM capturing on a watcher's schedule and dissolves when the server recaptures inside the call that needs it; the delta half survives.
- R594 "Snapshot axis keys are consistent across the snapshot-reporting MCP tools" (Backlog): the freshness axis is the dev snapshot's; whether its spelling still matters depends on how this item reports currency.

**First landing**

- R1310 "An agent can capture any Maven project's graph and ask about it, from any directory" (Spec): the stdio server, one store of many graphs, a `capture` tool by project path and a `graph` argument on the tools. The open questions here on launching, addressing, registration and what an agent needs are answered from its use; none of them holds it up.

**Prerequisites**

- R1284 "Capture a set of Maven modules with the running graphitron, whatever version they configure" (Spec): the capture this server needs, stated as a tool of its own; the graphitron-developer half of this item rests on it most directly.
- R1228's "The generator writes nothing to the store" (In Progress item, node blocked): until it lands, refusals reach the store only through the dev loop.
- R876's "A graph's `code_` and `sql_` answers are a function of its own sources, whatever else the store holds" (In Progress item, node open): a whole-reactor store can give a graph a wrong backing depending on capture order until it lands.
- R973 "A first capture into an empty store writes no classpath facts" (Backlog): a server starting from an empty store answers short until it lands. It did not reproduce on 2026-12-30 over the sakila schema (R1310, *What was tried*); to be measured again on `sis`.
- R857 "A dev round refreshes what the edit touched" (Spec): what makes recapture on need cheap across many subgraphs; framed as a dev round, the mechanism carries over.

**Inputs to the open questions**

- R924 "What must re-run is a walk of the keys the schema already declares" and R872 "The keys say what a source owns, and the gatherer decides how to refresh it": what "changed" means, and refreshing sources several graphs share.
- R917, R937 and R938 (store size, compaction on close, view count paid at every open), and R757, R868 and R918 (the store home's lifecycle): where the store lives and what start-up costs.
- R897 "typeId uniqueness is enforced per graph and claimed at supergraph scope": a supergraph-scope check a whole-reactor store could serve.

**Move with the server**

- R1184 "Graphitron reads the database over a live connection" (Ready): its `DevMojo`-to-`GraphitronMcpServer` wiring of `database.definition` moves.
- R470 "Multilingual embedding for catalog.search" and R538 "BgeEmbedderOnnxTest fails nondeterministically under full-reactor parallel load" (both Backlog): both dissolve if the embedder goes, and both are evidence for the open question on it.
- R776 (SQL against the store), R786 (`issue.report`), R598 and R716 (MCP features and polish): goals unchanged; they would query a whole-supergraph store, and tests pinned in `graphitron-maven-plugin` move.
- R684 "consumers share relations, not queries" (Ready): names `DevMojo` as the composition root; the server is a second one.

**Touched only**

- R430 "LSP publishes graphitron:dev compile diagnostics against generated-file URIs": publishes the dev loop's compile rounds to the editor; it does not read them from the store, so retiring `javac_` leaves it untouched.
- R212 "IntelliJ plugin wrapping graphitron:dev LSP": its description of one JVM with the MCP server goes stale.
- `docs/architecture/how-to/dev-loop-internals.adoc`, `explanation/fact-model.adoc`, and the manual's `how-to/dev-loop.adoc` and `how-to/mcp-agent-context.adoc`, which describe the MCP server inside the dev JVM.

## Architect consult

Consulted at filing and on an earlier, more detailed draft. Points that shape the open questions: the walk-loaded `rejection_` arm (now R1228's node); a recapture baseline belongs in the store rather than in server state; a check standing in for a watcher has to say so in `Observation`'s terms; reads across subgraphs go through the per-graph guard while recapture can run; subgraph enumeration has a stated axis in `store_graph` / `store_graph_supergraph`; `javac_` keeps a writer and loses its reader when the server leaves `dev` (now retired outright). Not yet consulted on the goal as now stated, nor on the additions of 2026-12-29 (adoption as the first measure, the embedder's cost, launching without a person); what lands first was consulted 2026-12-30 and is recorded in R1310.

Consulted 2027-01-01 on the findings from R1310's run on fs-plattform. Taken: a verdict about what is missing or too old belongs in the store as a defect rather than in the server's output; a 9.x pom is caught by R1284's unknown-parameter defect rather than a version floor, and today's "no query type" on it is a false defect; the plugin `<dependencies>` question belongs under reading the workspace, being a consequence of running the plugin; the build-first fork gains the server running the build and capturing without a catalog, and names what its last option pulls against; a fact read from the poms is told apart from one the run observed.
