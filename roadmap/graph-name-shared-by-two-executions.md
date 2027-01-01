---
id: R1198
title: "Two executions of one module claiming one graph name are refused at <graphName>, instead of replacing each other in a shared store"
status: Spec
bucket: bug
priority: 5
theme: tooling
depends-on: [capture-modules-with-the-running-version]
created: 2026-11-17
last-updated: 2027-01-01
---

# Two executions of one module claiming one graph name are refused at <graphName>, instead of replacing each other in a shared store

## Goal

A module that configures `graphitron-maven-plugin` in several executions gives each of them a graph of its own, or is told which executions claim one name. Today two configured executions whose `<graphName>` comes out equal, as it does when neither sets it and both take the artifactId, write one graph: wherever a store is shared, the `capture` goal's, `graphitron:dev`'s, R1310's server's or R1284's tool's, the second capture replaces the first without a word, and a reader answers about whichever ran last. `generate` and `validate` never notice, since each run keeps a private store.

When this item lands, two configured executions of one pom claiming one graph name are a configuration defect at `<graphName>`, naming the executions, raised by every goal in every store: `validate` and `generate` stop on it as on any error, and a shared store holds the verdict whichever execution captured last. One execution may keep the default name; every other one names its graph. A goal run from the command line (`mvn graphitron:capture`, execution `default-cli`) is not a configured execution, and keeps taking its module's graph over as today.

The author sees, for a pom with two executions that set no `<graphName>`:

    graphitron-sakila-example: <graphName> "graphitron-sakila-example" is claimed by two executions,
    rewrite-generate and rewrite-generate-federated. Give each execution but one its own <graphName>.

## Decided

Alf, 2027-01-01, on the fork at take-up:

- A shared name within one module is a stored configuration defect: "yes, extra executions must specify graphname".
- The order with R1284 turns around: "sounds good". Seeing the other executions' evaluated `<graphName>` is what R1284's one decoder gives; reading them any other way would be the second decoding ruled out there. R1284 takes the one thing it needed from this item, a `<graphName>` on each of the sakila example's executions but one, and this item depends on R1284.

## What the tree already has

- `<graphName>` defaults to `${project.artifactId}` (`AbstractRewriteMojo.graphName`); it is the partition every graph-partitioned key leads with (`docs/architecture/explanation/fact-model.adoc`, "The key discipline") and the subgraph name federation addresses (`docs/manual/reference/mojo-configuration.adoc`).
- `generate` and `validate` capture into a private in-memory store per run (`AbstractRewriteMojo.resolveStoreDirectory` answers `null`); `capture`, `dev`, R1310's server and R1284's tool write a store several captures share.
- `ModelCapture.writeGraph` upserts `store_graph` by `graph_name` with the base directory; `HeldGraphName.REFUSE` refuses a name another base directory holds, `TAKE_OVER` takes it. Two executions of one module share the base directory, so one takes the other's graph over under either policy.
- `graphitron_configuration_defect` places a defect at a parameter (`docs/architecture/explanation/defects-as-facts.adoc`, "Why a defect is a fact"), and `validate` and `generate` stop on an error the store states.
- `graphitron-sakila-example` configures thirteen `generate` executions, twelve of them without `<graphName>`; the 2026-11 symptom this item was filed under, a duplicate-key failure, no longer reproduces as such: the captures upsert and sweep, so the symptom is the silent replacement above.
- fs-plattform's subgraph modules configure one graphitron execution each, so no consumer build known here changes.

## Implementation

**Judged from the pom, through R1284's decoder.** When the decoder reads a module, it reads every configured execution of the plugin, the plugin-level block merged into each as Maven merges it, and their evaluated `<graphName>`. An execution whose graph name another configured execution of the same pom also claims draws a `graphitron_configuration_defect` at `<graphName>` under a new code, its detail naming every execution that claims the name. The plugin reads the other executions from the module's effective model, as the tool reads all of them, through the same decoder; the executing mojo's own name is the one its evaluated configuration gives. The plugin-level block on its own is not an execution, and neither is a command-line run.

**Every goal raises it, into whatever store it writes.** Each claiming execution writes the same row, at the same key (the graph, `<graphName>`, the code), so a shared store holds the one verdict whichever captured last, and a private store holds it for that run. `validate` and `generate` stop on it as on any configuration error.

**Nothing else moves.** `HeldGraphName` stays keyed by base directory: the same module under the same name takes its graph over, which is what a command-line run and a moved checkout rely on. No default is derived, so no published subgraph name changes by a rule the author did not write, and no relation gains a key column.

**Author-facing.** The code enters `docs/manual/reference/diagnostics-glossary.adoc`, and `docs/manual/reference/mojo-configuration.adoc`'s `graphName` entry says that every execution of a module but one names its graph. `docs/architecture/explanation/defects-as-facts.adoc`'s examples of a configuration defect gain this one. The text for both pages is put to Alf and Filip before it is written. A commit that lands this is `feat!`, with a `BREAKING-CHANGE` footer: a module with two graphitron executions sharing a name fails `generate` until all but one name their graph.

## Tests

- **The decoder's outcome,** a defect document under `facts/defects/`: a pom whose two executions set no `<graphName>` draws the defect at `<graphName>` naming both; its near misses, one execution keeping the default beside one that names its graph, and a plugin-level block with a single execution, draw none; a plugin-level `<graphName>` inherited by two executions draws it.
- **Every goal,** in `graphitron-maven-plugin`'s invoker tier: a module with two executions sharing a name fails `generate` with the message naming both, and builds once one of them names its graph; a command-line `graphitron:capture` of a module configured at plugin level with one bound execution is not refused.
- **The sakila example builds,** its executions named in R1284.

## Out of scope

- Executions in two different modules claiming one name: a store with both holds them under `HeldGraphName`'s rule, and R1284 rules on it.
- Deriving a graph name from the execution id.

## Other solutions we've considered

- **Refusing in the store,** with `HeldGraphName` keyed by base directory and execution id. A verdict that depends on what the store already holds: a fresh store says nothing, the first execution wins, `generate` never sees it, and a command-line capture and a configured execution of one configuration would be two claimants, which needs a rule no page states.
- **A default derived from the execution id** where a module has several. It changes published subgraph names when an execution is added, by a rule the author never wrote.
- **The execution in every key,** beside `graph_name`. A second partition dimension against the key discipline, leaving two graphs published under one subgraph name.

## Architect consult

At take-up, 2027-01-01, on three candidates (refusing in the store, deriving a default, keying by execution). It found all three weaker than judging the clash from the pom: the first is a verdict that depends on the store's contents and brings an execution id into the store's identity, the second renames a published name silently, the third breaks the key discipline. It answered the command-line wrinkle (a command-line run is no configured execution), recommended that `generate` refuse too (free once it is a configuration defect), named the stored-defect question as Alf's (ruled, under *Decided*), found the order with R1284 circular as first drawn and proposed the turn Alf accepted, and found the Goal's duplicate-key symptom stale. All taken.
