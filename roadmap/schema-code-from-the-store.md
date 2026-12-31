---
id: R1311
title: "The schema code is emitted from the store, and no schema object stands between"
status: Backlog
bucket: architecture
priority: 4
theme: model-cleanup
depends-on: []
created: 2026-12-31
last-updated: 2026-12-31
---

# The schema code is emitted from the store, and no schema object stands between

## Goal

The classes that build the served schema (types, inputs, enums, directive definitions, applied directives) are emitted from queries against the store, as every other emitter is, and the generator no longer assembles a graphql-java `GraphQLSchema` to read them from. Today that schema is the parsed registry patched from the store's rows (`EmittedRegistry.derive`), so the store already decides nearly all of it, and the parsed registry is the only carrier of a handful of facts. When this lands those facts are stated, the emitters read rows, and what a served schema holds is answerable by a query. Asked by Alf, 2026-12-31: "vi lager en egen roadmap item for dette."

## What was found

A read of the code on 2026-12-31, not run. The store holds the types, fields, arguments, input fields, enum values, union members, directive definitions and applications, in declaration order and merged across `extend`, with every value kept both as SDL text and as a value tree, so nothing is lost: the emitters already parse the text again. The minted types (connection, edge, `PageInfo`, facets) are built from rows alone today, and the rules for what is withheld or unpublished are stored.

What is missing, each small unless said:

* A federation enum's values (`link__Purpose`), which is R1228's "A federation enum's values are stated".
* The locations of the federation directives.
* The applications and the description on the schema itself, the configured `@link` among them (small to medium).
* The order among different directives at one coordinate, the order of the arguments in an application, and a settled order of an `implements` clause. Needed only for output that is stable byte for byte.
* The type, input, enum and directive emitters read rows where they read the emitted schema (medium, mechanical).
* Where `excludedTypes` is applied was not found.

Type resolvers, scalar resolution and fetcher registrations still read the walk. They are not schema shape and are R1228's.

## The printed `schema.graphqls`

Written today by graphql-java's `SchemaPrinter` over the assembled schema, with federation-jvm adding `_Service`, `_Entity` and `_Any`, none of which is in the store. A printer of our own over the rows is not worth the effort (Alf, 2026-12-31). Two ways are open, and choosing is for Spec:

* **A schema built from the rows, for printing only.** The generator keeps one graphql-java object, made from the same rows the emitters read, and prints it. Small, and the file is written where it is written today, at generation. The cost is a second reading of the rows beside the emitters', which an agreement test must hold to the first.
* **The generated schema prints itself.** The emitted classes are compiled and run, and what they build is printed, so the file is by construction what is served. Generation runs before the consumer's compile, so this needs either a compile inside the generator against the consumer's classpath (the dev loop has such a compiler; the consumer's scalars and their coercings must be on it) or a goal of its own after `compile`, which moves the file later in the build and out of the generated resources. The planner's leaning is the first, unless a goal after `compile` is wanted for other reasons.

## Roadmap entries

- R1228 "Emitters read the store" (In Progress): "`generate` renders from the store and the emitted schema" keeps the emitted schema as an input, and this item is what removes it. Not on R1228's path to dissolving the walk, and not to be started before it.
