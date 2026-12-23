---
id: R1285
title: "A capture without a resolving catalog expands every @table type as nested, and the occurrences grow exponentially"
status: In Review
bucket: bug
priority: 2
theme: model-cleanup
depends-on: []
created: 2026-12-20
last-updated: 2026-12-23
---

# A capture without a resolving catalog expands every @table type as nested, and the occurrences grow exponentially

## Goal

Capturing a graph costs the same whether or not its jOOQ catalog resolves the `@table` spellings it names, because what a capture writes about the schema's shape is decided by the schema the author wrote. A graph captured with no catalog, an unbuilt one or a misspelled `@table`, writes the same bounded set of occurrences it writes with a catalog, gets the `TABLE_UNRESOLVED` defect it already gets for an unresolved `@table`, and is never driven into exponential growth. Today four real schemas, among them the in-tree sakila example, fill gigabytes of store and heap and leave the store closed when captured without a catalog, which is exactly the state an agent's first capture of a fresh checkout is in (R1284, R1283).

An *occurrence* is one place a field, argument or input field is reached from where a fetch starts: `Query.films` and `Query.films.title` are two occurrences, and a nested type's fields occur once per path that reaches it. A path *ends* at a field whose type stands for rows of a table, whose own fields then start paths of their own. The relations are `graphitron_occurrence` (one row per occurrence) and `graphitron_occurrence_chain` (the types on its path, which is what stops a cycle).

For example, three types from the sakila example (`graphitron-sakila-example`, `schema.graphqls`, directives other than `@table` elided):

```graphql
type Film @table(name: "film") {
  actors(actor_id: [Int!] @lookupKey): [Actor]!
  languageByService: Language
}
type Actor @table(name: "actor") {
  recentFilmsInferred(minLength: Int!): [Film!]
}
type Language @table(name: "language") {
  filmsInlineByOriginalLanguage: [Film!]!
}
```

With its catalog, `Film.actors` ends at `Actor`, whose fields start paths of their own, and the schema writes 3,294 occurrences. Captured with no catalog, today none of the three counts as a table, so every path through them is spelled out (`Film.actors.recentFilmsInferred.languageByService.filmsInlineByOriginalLanguage...` and every sibling), and the schema writes occurrences growing 7,192, 33,682, 105,900, 206,519 over its first depths, past 2 GB of store by depth 4. After this item the `@table` written on each type ends the path whether or not it resolves, and the bare capture writes the same occurrences as the catalog one.

## What happens today

The `occurrences` stage (`Occurrences.derive`, its rules under `graphitron-model/src/main/resources/no/sikt/graphitron/model/graphitron/occurrences/`) decides whether a field's target ends the path from `graphitron_tabletype`, the type's catalog-resolved table: the start rule's object and interface arms (`graphitron_occurrence_start_rule.sql`) start a type's fields when it has a row there, and the step rule's first arm (`graphitron_occurrence_step_rule.sql`) grows into a target's fields only when it has none. With no catalog, or a spelling the catalog does not answer, that relation has no row for the type, so every `@table` type counts as nested and, where `@table` types reference each other, the occurrences are every simple path through them. The first-visit guard, the chain, bounds cycles, not the number of simple paths.

Measured without a catalog (2026-12-20), occurrences per depth:

- `tilgangsstyring-app` (239 types, 23 `@table` claims): 146, 397, 1,316, 3,392, 7,238, 16,265, 38,755, 80,928; 413,465 chain rows by depth 7, past a 2 GB store. The fs-plattform capture spike filled 38 GB of store and a 10 GB heap in 13 minutes. With the claims ending the path: 1,271 occurrences, 2,228 chain rows, depth 3.
- `opptak-subgraph`: 763, 1,615, 8,544, 26,950 by depth 3; 6,358 in all with its 156 claims ending the path.
- `utdanningsregisteret-graphql-spec`: 239,241 at depth 9; 1,692 with its 75 claims.
- `hendelseslogg-app` finishes, its `@table` types barely referencing each other: 6,264, against 2,165 with claims.
- The sakila example, the cheapest reproducer: 3,294 occurrences and 5,500 chain rows with its catalog; without one 7,192, 33,682, 105,900, 206,519 by depth 4, past 2 GB.

A failure in the middle of it is worse than slow. H2 answers an `OutOfMemoryError` inside a statement by shutting the database down, so every later graph captured into the same store fails with "Database is already closed"; a failed statement rolls back by walking its undo log, which after a statement that wrote hundreds of millions of rows spins for minutes and hides the original error.

## Implementation

- **One stored relation for "this type stands for rows of a table", written by `table-types`.** A type is *table-shaped* when an `OBJECT` or `INTERFACE` type carries a written `@table` (the `graphql_directive_application` at ordinal 0 that `TableTypes` already reads) and the schema does not bind it to a root operation: what was written, whether or not the catalog resolves it. It is stored, not a view (Alf, 2026-12-22, "Why a view? Our discipline doesn't really use views much anymore"; `modeling-discipline.adoc` § "Otherwise the facts are derived"): a relation keyed by graph and type, with a cascading foreign key to `graphitron_type`, declared in `meta_relation` with `table-types` as owner, marked and swept like any derived relation, filled from a rule file so the ownership gate sees what it reads. `table-types` owns it because it is the first stage holding every input (the written `@table`, the expanded kind, the roots), and it runs before every assembly stage, so every shape reader can join it, the ones running before `type-claims` included. The `TABLE_TYPE` claim reads the same directive at a constant priority, so the claim adds nothing the directive lacks; the census commit records that the two give the same set of types, checked by running it.
- **`graphitron_tabletype` is its subtype.** The catalog-resolved binding gets a cascading foreign key on `(graph_name, type_name)` to the new relation (`fact-model.adoc`, columns a row leaves null for what kind of row it is belong in a subtype at the same key), and `TableTypes` joins the new relation instead of repeating the directive, kind and root filters, adding only the resolution. A binding for a type that is not table-shaped is then unwritable.
- **Roots are the schema's, read off captured facts.** `TableTypes` leaves out the types `graphql_root_operation` binds, not the names `Query`, `Mutation` and `Subscription` (Alf, 2026-12-22, "We do not identify root types by name, we identify them by captured facts"; already stated in `docs/manual/reference/directives/table.adoc` § Constraints and applied by `graphitron_anchor_entry_defect_rule.sql`). A root carrying `@table` is refused as `ROOT_OPERATION_TYPE_TABLE_BOUND`, and a root is where occurrences start, not where they end, so it is not table-shaped. `defects/root-operation-type-table-bound-renamed`, where `Writes` is the mutation root and the types merely named `Mutation` and `Subscription` are ordinary, is where the name list goes wrong: it drops those two from the binding though they are ordinary types whose `@table` resolves, and once their `@table` ends a path they would read columns from no table, with no defect. `NodeDeclaration`'s name set changes here only if `NodeTypeShadowTest` diverges once `graphitron_node` follows the corrected binding, and then it asks the schema's own roots. The name lists in the generator module are R1293's.
- **Every reader of `graphitron_tabletype` sorted by the question it asks.** The census covers every rule file that reads it (about ninety-five, in `occurrences`, `occurrence-bindings`, `occurrence-depths`, `occurrence-depth-defects`, `fetchers`, `entity-key-alternatives` and others) and puts each under one of two questions. *Is this type table-shaped*, deciding a shape (where a path ends, where a fetch or a reach starts, which of a pair of `_table_bound` / `_unbound` rules applies), moves to the predicate in this change: the occurrence start rule's object and interface arms and step rule's first arm, and among the rest at least `fetchers/graphitron_result_start_rule.sql`, `graphitron_result_step_rule.sql` and `graphitron_type_schema_reach_start_rule.sql` and the `occurrence-depths` `graphitron_path_need_claim_*_table_bound` / `_unbound` pairs (`occurrence-bindings/graphitron_tabletype_session_start_rule.sql` reads no `graphitron_tabletype` and stays). An author who writes an `@table` spelling two schemas answer qualifies it (Alf, 2026-12-22, "If it matches tables in two schemas then we must schema qualify it"): `TABLE_AMBIGUOUS` is the author's defect, and no fact document leans on an ambiguous `@table` to reach a later rule. *Which table*, reading the resolved table's columns, keys or name, stays on `graphitron_tabletype`, where no row means unresolved. Moving only the occurrences would leave two answers to "does the path end here", which disagree exactly where a claim does not resolve; the census is what keeps them one. The census is recorded in the implementation commit, one line per rule.
- **An unresolved claim draws `TABLE_UNRESOLVED` and nothing that echoes it.** The defect the `spelled-tables` stage already raises (`graphitron_spelled_table_entry_defect_rule.sql`) is the only one; the "which table" readers write no row for a subject whose table they cannot state, so a defect downstream finds nothing to blame. No rule gains a skip list for unresolved claims; if several would need the same filter, the condition belongs with the predicate.
- **A per-depth stop in `Occurrences.derive`.** Beside the existing non-convergence guard, the loop checks the rows each step wrote against a budget before the next step's statements run, so a capture that would blow up stops before a statement writes rows it then has to roll back (which is what spares H2's undo log). It covers what is left once the claim ends the path: table-less object or input types that are themselves densely cyclic. A schema like that is legal GraphQL, so the stop is a refusal in effect and an interim one: it fails the capture with a message naming the graph, the depth and the types on the cycle, until Alf and Filip settle whether a size limit is a defect code (see Open questions).
- **The per-path grain stays.** The chain is a linear factor over the occurrences, never the exponential term, and every reader asks it a membership question answered in one join. A per-type grain or a global first-visit guard would lose the nested coordinate (`Type.field.x`) the readers key on.
- **The reference page.** `docs/architecture/reference/code-generation-triggers.adoc` says "A field whose type is table-bound ends the chain"; it says "a type with `@table`" in the same change, and so does any other page whose wording a moved reader changes.

A store that survives a failed graph is not this item's: any driver capturing several graphs into one store has to reopen it after a failure, which R1284 owns for the capture tool.

## Tests

- **A minimal pair under `facts/defects/`,** pulling in `defects/entry-defect-table-spelling`'s style: two `@table` types referencing each other through a list and back, one pair whose spellings resolve and one whose spellings name no table. The document claims the occurrences of both pairs end at the `@table` type, the same rows for each, and `TABLE_UNRESOLVED` for the unresolved pair and no other defect.
- **The occurrences do not depend on the catalog.** A document pair in the manner of `defects/catalog-isolation` and `defects/catalog-isolation-bare`, the same shape read with and without a catalog, claims identical `graphitron_occurrence` and `graphitron_occurrence_chain` rows, over a shape whose `@table` types reference each other densely enough to grow exponentially today. That is the goal's "a function of the schema alone" stated as rows; `graphitron_field_target`, the other input the start and step rules read, reads no catalog (`graphitron_field_target_rule.sql`).
- The existing occurrence claims across `facts/` hold unchanged, which is the evidence the claim-based start and step equal the resolved ones wherever the catalog resolves.
- Each moved "is it table-shaped" reader's own claims across `facts/` hold unchanged where the catalog resolves, which is the evidence the predicate equals the resolved binding there.
- The per-depth stop is tested on a small table-less cycle with the budget lowered, so the test does not have to write the rows it guards against.

## Open questions

- **A size limit as a defect (Alf and Filip).** Whether a schema too densely connected to capture is refused as a defect code the editor can underline, or stays an interim stop; and the budget's number, which no page states today.

## Architect consult

At take-up (2026-12-20), the `principles-architect` raised four points, all taken:

- The split (the written claim decides the shape, resolution decides the binding) fits `fact-model.adoc`'s provenance section and `modeling-discipline.adoc`'s "a corpus that does not build still has anchors". It asked for the winner rule over `graphitron_claim`, including a conflicting claim, and a catalog/no-catalog pair of identical occurrence rows as the goal's test: both in the plan above.
- Moving only `occurrences` would make "table-bound" mean two things; it asked for a census of every `graphitron_tabletype` reader sorted into "is it table-shaped" and "which table": taken as the second Implementation bullet.
- Downstream silence on an unresolved claim comes from rules writing no row for what they cannot state, not from skip lists (`defects-as-facts.adoc` § Ownership): taken.
- The Backlog body called the size stop both a refusal and an invariant abort. A dense table-less cycle is legal, so the stop is an interim refusal in effect, with the defect-code question and the budget's number left open for Alf and Filip: taken.

At the design fork over where the predicate lives (2026-12-22), after the first implementation shipped it as a view over `graphitron_claim`, it endorsed a stored relation with `graphitron_tabletype` as its subtype and `table-types` as owner, the stage order being the evidence (three readers running before `type-claims` could not join the view); the directive as source, the claim's priority being constant; and the root fix in `TableTypes` as in scope, since the foreign key makes it required. All taken, as the first three Implementation bullets.

## Roadmap entries

- R1284 "Capture a set of Maven modules with the running graphitron, whatever version they configure" (Spec): its fs-plattform capture is what found this; a capture over unbuilt siblings is unbounded until this lands, and reopening the store after a failed graph is R1284's.
- R1293 "The generator identifies root operation types by name, not by what the schema binds" (Backlog): the generator's own root-name lists, the same ruling.
- R1283 "An agent's own MCP server holds the whole supergraph its reactor builds" (Spec): an agent's first capture of a fresh checkout has no catalog.

## Reviewer findings

### Round 1 (2026-12-20)

**Verdict: signed off, Spec -> Ready.** The goal and the plan both hold; the claims the spec makes about the tree were checked and are listed in the sign-off commit's message. Three non-blocking notes for the implementer, none of which changes what is built:

- **Root types.** `TableTypes` leaves `Query`, `Mutation` and `Subscription` out of `graphitron_tabletype`; the predicate as written ("the claim at priority 0 on an `OBJECT` or `INTERFACE` type") does not. A root type carrying `@table` would end paths under the predicate and not today. Either the predicate states the same exclusion, or the census records why it does not matter; the existing occurrence claims catch the difference only if some fact document has such a type.
- **The budget needs a provisional number.** The open question leaves the per-depth stop's budget to Alf and Filip, but the stop cannot be built without one. A named constant chosen from the measurements above (at most 6,358 occurrences once claims end the path, against hundreds of thousands without) serves until they settle it.
- **One step of overshoot.** The stop checks the rows a step wrote before the next step runs, so a capture can exceed the budget by one depth's growth before it stops. That still spares H2's undo log in the sense the plan intends; the budget's number should allow for it.

### Round 2 (2026-12-23), In Review -> Done

**Verdict: rework, In Review -> Ready. The implementation is correct and is the change the plan describes, as amended on 2026-12-22. One gate check fails: the reference check.**

What holds, checked against the tree at `e14e6035b` with CI's full build green on `e3786e684`:

- **Correct, and the change approved.** `graphitron_table_shaped_type` is stored, written by `table-types` from `graphitron_table_shaped_type_rule.sql`, keyed and cascading into `graphitron_type` by kind, and registered in `meta_relation`. `graphitron_tabletype` is its subtype, with a cascading foreign key. `TableTypes` joins the new relation instead of repeating the directive, kind and root-name filters. Roots come from `graphql_root_operation`, whose convention arm also covers an implicit `Query` when no `schema` block is written, so dropping the name list loses no root. The census in the commit messages sorts all 93 readers, 48 moved and 45 staying, each with a reason. Spot checks hold: `graphitron_result_start_rule.sql` swaps its ad hoc read of the `@table` directive for the predicate and still writes a row of no table for an unresolved `@table`, and `DISCRIMINATE_WITHOUT_TABLE` now turns on whether `@table` is written, which matches its own reference wording ("an interface or union with no @table").
- **Complete.** Every test the plan names exists and claims what the goal needs. `defects/table-claim-ends-occurrence-path` is the minimal pair: the same occurrences for both pairs, and `TABLE_UNRESOLVED` as the only defect, pinned by `@expectEquals` over `graphitron_entry_defect_site`. `scenarios/occurrence-table-claims-dense` and its `-bare` twin claim identical `graphitron_occurrence` and `graphitron_occurrence_chain` rows with and without a catalog. `OccurrenceBudgetTest` drives the stop over `shapes/occurrence-table-less-cycle` with the budget lowered, and pins the depth, the count and the types.
- **The code is better.** The root-name list is gone from the model in favour of captured facts, and `root-operation-type-table-bound-renamed` exposed the bug it hid. Two fetcher rules lose their own reads of the `@table` directive. A binding for a type that is not table-shaped can no longer be written. An unresolved `@table` no longer draws defects saying the type has none.
- **The amendment.** The plan changed while In Progress (a stored relation instead of a view, roots from the schema, ambiguous `@table` as the author's defect). It carries Alf's rulings and the architect's endorsement in the body, and it tightens rather than widens what the approved plan built, so it needs no fresh `Spec -> Ready` pass.

**Finding: the occurrence budget is a new refusal no reference page states (reference check, `roadmap/workflow.adoc`).** A capture now fails a graph that writes more than `Occurrences.OCCURRENCE_BUDGET` (50,000) occurrences, with an `IllegalStateException`. That is a change to what is refused, and a legal schema can meet it: the javadoc itself calls a dense table-less cycle legal GraphQL. Nothing under `docs/manual/` says so; the only budgets the manual mentions are the language server's read budgets in `how-to/dev-loop.adoc`. The open question about whether it becomes a defect code does not change this: until Alf and Filip settle it, the interim stop is the rule an author meets, and "a rule only in code or tests is not delivered".

What would satisfy it: a reference page, the author's choice where (the diagnostics glossary or the mojo-configuration page are the natural homes), that states the bound, what the failure says, what kind of schema meets it, and what an author can do. The last part is today's answer: restructure the cycle, or report it, since the bound is not configurable. The page may call the bound interim without citing the open question.

Non-blocking, for the author to weigh:

- The failure message names the store relation (`graphitron_occurrence for ... passed ...`), and the type list runs straight into the explanation ("run through B, C, D, types with no @table ..."). Leading with the graph and the types, with the explanation as a separate sentence, would read better to an author who has never heard of the store. The page above is a good moment to settle the wording, since it will quote the message.
- The commit messages are the only record of the census. That is what the plan asked for, and it is the right durable home, but `8c5a90d5c` and `e3786e684` each carry a full copy and the earlier one is superseded. Whoever reads it later should read `e3786e684`'s.

*Author notes (2026-12-23).* The finding is answered by `docs/manual/reference/diagnostics-glossary.adoc` § "A schema too densely connected to capture" (anchor `capture-occurrence-limit`), linked from the page's opening paragraph: the bound, the message an author sees, the kind of schema that meets it, the one-depth overshoot, and what to do (break the cycle, give `@table` to a type in it that does stand for a table, or report the schema). The page calls the limit interim and not configurable. The glossary was chosen over the mojo-configuration page because the limit holds for every capture, not only the plugin's. The message is reworded as suggested: it leads with the graph and the types, the explanation follows as its own sentence, and it names no store relation; `OccurrenceBudgetTest` follows. On the census: `e3786e684`'s copy is the current one, superseding `8c5a90d5c`'s.
