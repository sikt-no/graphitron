---
id: R1285
title: "A capture without a resolving catalog expands every @table type as nested, and the occurrences grow exponentially"
status: Backlog
bucket: bug
priority: 2
theme: model-cleanup
depends-on: []
created: 2026-12-20
last-updated: 2026-12-20
---

# A capture without a resolving catalog expands every @table type as nested, and the occurrences grow exponentially

## Goal

A capture's occurrences are a function of the schema the author wrote, so a graph captured with no jOOQ catalog, or with `@table` spellings the catalog does not answer, writes the same bounded set of occurrences it writes with one, and no schema can drive the `occurrences` stage into exponential growth: where the expansion would still exceed a budget, the capture stops at once with a refusal that names the types, rather than filling the disk and heap and leaving the store closed.

## What happens today

The `occurrences` stage (`Occurrences.derive`) writes `graphitron_occurrence`, one row per path from a chain start, and `graphitron_occurrence_chain`, every type on that path. A step grows a field occurrence into the fields of its target only when the target is an object type with no row in `graphitron_tabletype`, the catalog-resolved `@table` binding. With no catalog, or none that resolves, that relation is empty, so every `@table` type counts as a nested type, and in a schema whose `@table` types reference each other densely the occurrences are every simple path through the whole graph. The first-visit guard bounds cycles, not the number of simple paths.

Reproducer: fs-plattform's `tilgangsstyring/tilgangsstyring-app` (239 types, 23 `@table` types), captured without a catalog. Occurrences per depth are 146, 397, 1,316, 3,392, 7,238, 16,265, 38,755, 80,928, growing about 2.2 times per level, and chain rows are roughly depth times occurrences (413,465 by depth 7, past a 2 GB store); the fs-plattform spike filled 38 GB of store and a 10 GB heap in 13 minutes. The cycle runs through `@table` types that reference each other: `Personbruker.feideBrukere` to `FeideBruker`, `FeideBruker.tilganger` through its connection to `FeideBrukerTilgang`, whose `personbruker`, `tildeltAv` and `organisasjonssamlinger` lead back, and `Organisasjonssamling.opprettetAvBruker` and `Tilgangsrolle.parents`/`children` on top. Reading the 23 `@table` claims as table-bound instead, the same schema has 1,271 occurrences, 2,228 chain rows and depth 3. `opptak/opptak-subgraph` goes 763, 1,615, 8,544, 26,950 by depth 3 (6,358 occurrences in all when its 156 claims end the chain) and `utdanningsregisteret/utdanningsregisteret-graphql-spec` reaches 239,241 at depth 9 (1,692 with its 75 claims). `hendelseslogg-app` finishes without a catalog because its `@table` types barely reference each other (6,264 occurrences, 2,165 with claims). The in-tree sakila example shows the same thing and is the cheapest reproducer: with its catalog it writes 3,294 occurrences and 5,500 chain rows, and without one 7,192, 33,682, 105,900, 206,519 by depth 4, passing 2 GB.

Two consequences make it worse than slow. H2 answers an `OutOfMemoryError` inside a statement by shutting the database down, so every later graph captured into the same store fails with "Database is already closed"; and a failed statement rolls back by walking its undo log, which after a statement that wrote hundreds of millions of rows on a nearly full heap spins for minutes and hides the original error.

## Direction

- **Decide "ends the chain" from the written `@table` claim** (`graphitron_claim` kind `TABLE_TYPE`, written by `type-claims`, which runs before `occurrences`) rather than the resolved `graphitron_tabletype`, in the start rule's object and interface arms and in the step rule's output arm together, so an unresolved `@table` type's fields start their own occurrences instead of becoming nobody's start. On sakila the claims and the resolved bindings differ by one input type, and the occurrence counts with the claims equal the stored ones row for row. The reference page's "a field whose type is table-bound ends the chain" says "a type with `@table`" in the same change, and the source and binding stages are checked to raise only the existing unresolved-`@table` defect for such an occurrence.
- **Keep the per-path grain.** The chain is a linear factor over the occurrences (their depth), never the exponential term, and every reader asks a membership question it answers in one join; a per-type grain or a global first-visit guard would undo the nested coordinate.
- **An invariant abort, not a refusal**, for what is left: table-less object or input types that are themselves densely cyclic. A per-depth budget checked in `Occurrences.derive` before the next step's statements run fails the capture fast, before a statement writes rows it then has to roll back. Whether a size refusal should ever be a defect code is a question for Alf and Filip, not part of this item.
- **The store survives a failed graph.** H2 answers an `OutOfMemoryError` inside a statement with `Database.shutdownImmediately`, so any capture driver that puts several graphs into one store has to reopen it after a failure; that belongs to whoever drives several captures (R1284 for the capture tool).
