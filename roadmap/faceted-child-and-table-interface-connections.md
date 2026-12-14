---
id: R1246
title: "@asFacet on batched child connections and table-interface connections"
status: In Progress
bucket: feature
priority: 4
theme: pagination
depends-on: []
created: 2026-12-10
last-updated: 2026-12-14
---

# @asFacet on batched child connections and table-interface connections

## Goal

A filter field marked `@asFacet` (a facet: the connection gains a `facets` field listing, per value of that field's column, how many rows the rest of the filter matches) builds and returns per-parent counts on a child connection, one under a non-root type that graphitron fetches in one batch for all its parents, and counts on a connection whose element is a `@table` interface (one table, its implementing types told apart by a `@discriminate` column), at the root or as a child. Both are refused today with `FACETED_CONNECTION_UNSUPPORTED`. Unions, interfaces over several tables and connections read through a `@routine` (a root routine read, or a child whose join path steps through one) stay refused. Origin: [issue 597](https://github.com/sikt-no/graphitron/issues/597); the issue's other ask, a display name on each facet value, is R1251.

The reporter's schema has both shapes at once (`Sakshendelse` is a `@table` interface over `SAKSHENDELSE`, discriminated on `HENDELSESTYPE`):

```graphql
extend type Sak {
  hendelser(filter: SakshendelserFilterInput, orderBy: SakshendelserOrderByInput @orderBy): [Sakshendelse!]
    @asConnection(defaultFirstValue: 10)
    @reference(path: [{key: "sakshendelse__sakshendelse_sakslogg_fk"}])
}

input SakshendelserFilterInput {
  hendelsestyper: [String!] @field(name: "HENDELSESTYPE") @asFacet
  fraTidspunkt: DateTime
  tilTidspunkt: DateTime
}
```

When this lands, `{ saker { hendelser(filter: {fraTidspunkt: "..."}) { facets { hendelsestyper { value count } } } } }` returns, for each `Sak` separately, the event types occurring on it with their counts under the date filter, computed for every `Sak` of a batch in one statement; a row whose `HENDELSESTYPE` no implementing type declares is in no bucket, as it is in no page.

## Current state

- The refusal is the second arm of `graphitron_occurrence_facet_entry_defect_rule.sql` (graphitron-model, occurrence-producers stage): a faceted producer is refused unless it is a root `Query` field, over a `graphitron_tabletype` whose kind is `OBJECT`, not read by a `@routine`. The legacy walk repeats the gate in `GraphitronSchemaBuilder.unsupportedFacetCarrierReason`, whose own javadoc says the store's defect stops the build first, and checks reference facets in `unsupportedReferenceFacetReason` (no primary key; `@condition(override: true)` replacing the facet's own filter).
- A routine reaches a connection two ways, and only one is a `ROUTINE` producer. A root `@routine` read is `graphitron_occurrence_producer.kind = 'ROUTINE'`. A child `@routine` is a step of the split's join path, never a producer of its own: the producer is `SELECT`/`CHILD` and the routine is a row of `graphitron_join_path_step_routine`, at position 0 (`Actor.films`, `Actor.recentFilms`) or later (`FilmCast.castFilms`, which steps through `film_actor` first); `facts/scenarios/routine-child-connection.graphqls` pins both. `graphitron_join_path_step_routine` is written by the occurrence-depths stage and `graphitron_occurrence_condition` by occurrence-bindings, both after occurrence-producers, where the facet rule file sits; occurrence-depth-defects runs after both and already reads the routine step (`NO_KEY_FROM_PARENT` in `graphitron_occurrence_depth_entry_defect_rule.sql`).
- The root faceted connection binds a `FacetPlan` (`ResultShape.Connection.facets`) and `RootLauncherRenderer.connectionBody` renders `facetBindings` plus `ConnectionConstruction.facetsOf`, whose closure calls the generated `ConnectionHelper.facetBuckets`: one `UNION ALL` of per-facet `GROUP BY` arms, each under `facetBase` and every other facet's own condition. `RootLauncherRenderer.discriminatedConnectionBody` binds none, and `LauncherCommands.interfaceResultOf`, `interfaceChildResultOf` and `batchedResultOf` pass a null plan.
- The store reads each faceted root's facets in `RootQuery.facets` (with `RootQuery.facetSteps`), restricted to producers with `start = 'ROOT'`, and `LauncherCommands.storeFacetPlanOf` / `rootCatalogRow` read it.
- The facet condition fragments exist for child coordinates already: `ConditionUnitRenderer` renders `<field>FacetBaseCondition` and one `<field>Facet_<g>Condition` per facet for every condition row with facet terms (`ConditionQuery.Row.facetBase` / `facetOwn`), root or not.
- Both of the issue's shapes go through one renderer. A child connection is always batched (`asConnection.adoc`: `@splitQuery` is inferred), and the plain arm (`BatchedRowsFragments.connectionTail`) and the discriminated arm (`discriminatedConnectionTail`) share `windowedPageTail`, which pages per parent with `ROW_NUMBER() OVER (PARTITION BY __idx__)` and builds `totalCount` from a `countSource` grouped by `__idx__` once per batch, through the generated `ConnectionHelper.BatchCounts` (`ConnectionHelperClassGenerator.batchCountsClass`) and `scatterConnectionByIdx` (`SplitRowsMethodEmitter.buildScatterConnectionByIdxHelper`). Per-parent facets are the same move, grouping by `(__idx__, value)`.
- Two predicates sit outside the glue the facet base reuses, and without them the counts disagree with the page: the batched path's per-hop `@reference` filters (`BatchedRowsFragments.whereCondition` ANDs them before the glue), and a discriminated connection's known-value restriction (`DiscriminatedTableFragments.projection` ANDs `discriminator IN (...)` into `condition` only).

## Where this lands: a bridge on the walk's launchers

Every symbol phase 1 widens is on R1228's delete list: `RootQuery.facets`, `LauncherCommands.storeFacetPlanOf` / `hopOf`, `FacetPlan` and `ResultShape.Connection`, `BatchedRowsFragments.windowedPageTail`, `RootLauncherRenderer.discriminatedConnectionBody`, and the walk's facet checks. That is deliberate: the reporter needs this before the store-rendered launchers land, and the shapes it extends are the ones serving facets today. What keeps it from being lost at the flip is that the same change amends the nodes that retire those symbols, so their scope names what this item adds. The implementing commit adds, in `roadmap/emitters-read-the-store.md`:

- to "A faceted root connection is rendered from its own query": "Its query is the facets query keyed by producing occurrence that already serves batched and discriminated producers; the flip renders a child's per-parent facets and a discriminated connection's, whose base carries the known-value restriction, from it as well."
- to "A discriminated root is rendered from its own query": "Its facets come with it, the facet base carrying the same known-value restriction as the page."
- to "A batched child's fetcher is emitted from the store, on its stated connection": "A faceted child connection's facets are per parent, one statement per batch grouped on the parent's index, the `BatchFacets` shape; L4's load keeps it. A faceted child connection whose path steps through a `@routine` stays `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` until this node renders it."
- to "The runtime connection vocabulary goes": "The facet plans the batched and discriminated arms bind go with it."

and, in `roadmap/derived-read-cost-is-a-shape-problem.md`, to R876's "A connection's facets are a producer of their own": "Its start is root or child, a child's facets per parent, and its element a table-bound object or `@table` interface."

`BatchFacets` (below) is the runtime shape L4 keeps, so it is not throwaway.

## Implementation

Shipped at `c5ae1a8`, as described below. No work remains in this item; R1267 stores the shared sets the two rule files spell out.

Store:

- **Two rule files, in occurrence-depth-defects.** The carrier refusals and the two reference checks below read `graphitron_join_path_step_routine` and `graphitron_occurrence_condition`, which stages after occurrence-producers write. So they move out of `graphitron_occurrence_facet_entry_defect_rule.sql` into `occurrence-depth-defects/`, a defect stage that runs after both writers. They go in two rule files, one per family, each registered in `EntryDefects`: `graphitron_occurrence_facet_carrier_entry_defect_rule.sql` (`FACET_CARRIERS`) holds the two carrier refusals, and `graphitron_occurrence_facet_reference_entry_defect_rule.sql` (`FACET_REFERENCES`) the two reference checks. They are two files because every rule is divided until it is at most one `UNION` deep, preferably into its natural families. The arms read two sets, and every arm that reads one states it with the same `EXISTS` conditions, because a rule uses no common table expression. Both rulings are in `docs/architecture/explanation/fact-model.adoc`. That page's remedy for a set several rules re-spell is to store it, which R1267 takes up. The sets:
  - *routine-read*: a faceted connection producer whose `kind` is `ROUTINE`, or which has a `graphitron_join_path_step_routine` row for its coordinate at any position. Any position, because the count and facet sources read through every step of the path.
  - *admitted*: a faceted connection producer, not routine-read, whose `kind` is `SELECT`, whose `start` is `ROOT` or `CHILD`, and whose element is a `graphitron_tabletype` of kind `OBJECT` or `INTERFACE`. These are the producers that now build a facet plan. As implemented the set is one shape narrower than this sentence: a producer whose participants are told apart by their tables (a `graphitron_occurrence_participant` row with `recognized_by = 'TABLE'`) is not admitted, since an interface that carries a `@table` of its own while its implementers name other tables is a multi-table interface, which no facet arm renders. The kind test is implied by the relation's own check, so the rule does not restate it.

  `FACET_REFERENCE_OVER_ROUTINE_UNSUPPORTED` stays in the occurrence-producers file, unchanged: it reads only producer-stage facts, and its reason, a routine result having no primary key, is about the root routine's result.
- **Refusal, stated positively.** `FACETED_CONNECTION_UNSUPPORTED` is raised at a faceted producer that is neither admitted nor routine-read. Every emitter consuming the admitted shape is audited in the same commit: a shape the predicate admits that no arm renders facets for (a connection under a nesting type, which reaches the batched arm through its table-bound ancestor) is either served or kept out of the predicate, and each answer is pinned by a fact row. A tenant fan-out connection cannot arise: `@tenantFanOut` is rejected on `@asConnection` fields (`tenantFanOut.adoc`).
- **Routine.** `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` is raised at every routine-read faceted producer, root or child, and only there, so each refused producer draws one carrier code: `Actor.films`, whose element no table binds, draws the routine code rather than the general one. Routine-read child connections are refused, not served: issue 597 does not need them, and serving them would grow a routine-step facet arm on `windowedPageTail`, which R1228 deletes.
- **Reference-facet checks move to the store.** The two checks in `unsupportedReferenceFacetReason` become the two arms of the reference rule file, at the producing field, over admitted producers only, so a routine-read connection draws the routine code alone: a `@reference` facet on a producer whose element table has no `sql_primary_key` row, and one under `@condition(override: true)` on the field or its filter argument (`graphitron_occurrence_condition.override_written`). New codes `FACET_REFERENCE_WITHOUT_PRIMARY_KEY` and `FACET_REFERENCE_UNDER_CONDITION_OVERRIDE`, catalogue rows in `graphitron-model.sql`, guidance fragments under `graphitron-model/src/main/resources/no/sikt/graphitron/model/defects/`. The interface element's table is checked like an object's.
- **Messages.** Rewrite the catalogue rows and the fragments `FACETED_CONNECTION_UNSUPPORTED.adoc` and `FACETED_ROUTINE_CONNECTION_UNSUPPORTED.adoc` to say what is generated now. The routine reason covers both shapes: a root routine read groups over its call, and a child read through a routine step (`Actor.recentFilms`, whose rows are `film` rows reached through `films_for_actor`) is paged per parent through that call, which the batched facet arm does not render. The fragment's example gains the child shape.

Walk: delete `unsupportedFacetCarrierReason` and `unsupportedReferenceFacetReason`, with their call in `rejectFacetMisuse`. The store refuses first, so the walk keeps no copy.

Emit reader: move `RootQuery.facets` and `RootQuery.facetSteps` (and the `Facet` / `FacetStep` records) out of `RootQuery` into a facets query of their own, `FacetsQuery`, keyed by producing occurrence and reading every faceted connection producer, unfiltered. The admitted predicate lives only in the defect rule files: a refused producer stops `generate` before any reader looks at it, so the reader does not decide it again. `LauncherCommands.storeFacetPlanOf`, `rootCatalogRow` and the batched and interface result shapes read it; `RootQuery` no longer carries facets. The launchers are minted per field, so `FieldFacets` collapses the per-occurrence read to one entry per `Type.field`: every occurrence of a field states the same facets, since they are the field's own filter arguments'. R1228's faceted-root node records that this collapse goes with the launcher rows. This is the first half of R1228's faceted-root node, done early so no reader widens the shared root verdict that node deletes.

Plan: `batchedResultOf`, `interfaceChildResultOf` and `interfaceResultOf` build the `FacetPlan` from `FacetsQuery` through `facetPlanOf`, as the root does, with the element table's primary key as `distinctKey`. `FacetPlan` carries everything the arms read; no new plan type.

Render:

- **One facet base per arm, beside the arm's own WHERE.** In `BatchedRowsFragments`, split `whereCondition` into its hop-filter part and its glue part; `where` is their conjunction and the facet base is the hop-filter part AND the base glue. In both discriminated arms (root and batched), emit the known-value restriction into a local of its own, ANDed into `condition` and into the facet base.
- **Root interface.** `discriminatedConnectionBody` binds `facetBindings` over the base table local and passes `facetsOf`, as `connectionBody` does.
- **Batched.** `windowedPageTail` binds the facet base, the per-facet conditions and the specs, each arm's source being the bridge-and-parent-join topology the count source reads (a `@reference` facet joining its reach onto the terminal alias, as `RootLauncherRenderer.reachedSource` does), and hands the scatter a per-batch facets object beside `countSource`. `scatterConnectionByIdx` passes each parent its slot, and the connection's facets closure reads it.
- **Runtime** (`ConnectionHelperClassGenerator`): a `BatchFacets` beside `BatchCounts`, with its contract: one statement the first time any parent's `facets` resolves, then answered from memory, a failure kept and rethrown per slot. Its statement is `facetBuckets`'s `UNION ALL`, each arm also selecting and grouping on `__idx__`; `facetBuckets` is refactored so the root and the batch build arms, decode and sort through one method, the batch adding the idx column. One DataLoader serves one response path, so a batch has one selection; the memo records the facet labels it computed so a slot asking for another set recomputes rather than misreads.
- **`ConnectionConstruction`:** factor the record-building half of `facetsOf` out so the batched closure reuses it; `tail` then stops throwing for a faceted batched producer.

Docs: `asFacet.adoc` § Constraints, the bullet "Facets are generated only on root `Query` connections ..." becomes "Facets are generated on connections over a `@table`-bound object or interface, at the root or under another type; a child connection's counts are per parent, computed for every parent of a batch in one statement. A connection over a union or an interface spanning several tables is `FACETED_CONNECTION_UNSUPPORTED`." The bullets on the primary key and `@condition(override: true)` link the two new codes. The routine bullet, "A root `Query` connection whose rows a `@routine` reads ...", becomes "A connection read through a `@routine`, a root routine read or a child whose path steps through one, surfaces no facets yet ...", and `routine.adoc`'s sentence on `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` drops "root" the same way. One sentence under the canonical example says a child connection's `facets` count that parent's rows only, and a `@table` interface's only rows of a known `@discriminator` value.

## Tests

- **Pipeline**, graphitron-model fact documents:
  - `facts/defects/faceted-connection-unsupported.graphqls` rewritten: `Store.customers` and a `@table` interface connection (root and child) become near misses; a union connection, a multi-table interface connection, and each shape the emitter audit keeps out are refused rows.
  - Faceted twins of the three child routine shapes in `routine-child-connection.graphqls` each claim `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` and no `FACETED_CONNECTION_UNSUPPORTED`: `Actor.films` (routine at position 0, element no table binds), `Actor.recentFilms` (routine at position 0, then on to `film`) and `FilmCast.castFilms` (routine at position 1). A `@reference` facet on the `Actor.recentFilms` twin claims neither new reference code. `defects/root-routine-read`'s rows stay as they are.
  - One defect document each for `FACET_REFERENCE_WITHOUT_PRIMARY_KEY` and `FACET_REFERENCE_UNDER_CONDITION_OVERRIDE`, with near misses, replacing the walk's coverage of those checks.
  - A scenario stating a faceted child connection and a faceted `@table` interface connection, claiming the rows `FacetsQuery` reads for each producing occurrence.
- **Compilation**, graphitron-sakila-example: faceted twins of `Film.actorsConnection` (plain batched child, one column facet and one `@reference` facet), of `Film.filmContentsConnection` (batched over `Content`, a facet on `CONTENT_TYPE`) and of `Query.allContentConnection` (root interface).
- **Execution**, `GraphQLQueryTest`: per-parent counts for two films in one request equal what filtering on each value returns for each film, and the batch issues one facet statement; a second filter is applied filter-minus-self per parent; a `@reference` facet on the child counts distinct rows per parent; on `Content`, a row whose `content_type` names no participant (`PODCAST`, inserted under a key the test chose) is in no bucket and no page; the facet base honours a child path's hop filter.
- **Unit**, graphitron: `BatchFacetsTest` beside `ConnectionHelperClassGenerator`'s tests compiles the emitted helper through `EmittedCodeHarness.compileFilesStrictly` and calls `BatchFacets` and the idx arm of the refactored `facetBuckets` against the database (`@ExecutionTier`): an index with no rows gets empty lists, one statement serves every slot, a failure is rethrown by later slots without re-running.

## Open forks

None. The tenant fan-out fork of the first draft is closed: `@tenantFanOut` is rejected on `@asConnection` fields, so no faceted connection fans out. Routine-read child connections are settled as refused (§ Implementation, "Routine").

## Architect consultation

`principles-architect` was run by the coordinating session on the first draft (which also held what is now R1251). Points concerning this item:

1. *Phase 1 lands on the legacy walk, every widened symbol on R1228's delete list; say so and amend R1228's four nodes and R876's facets node.* Adopted: § "Where this lands" states it and gives the sentence the implementing change adds to each node. I am not editing those items now; the implementing change does.
2. *Do not widen `RootQuery.facets` by dropping the `ROOT` filter; move facets out of the shared root verdict into a query keyed by producing occurrence.* Adopted: `FacetsQuery`, read by both launchers.
3. *Delete the walk's carrier gate rather than copy the store predicate into it; move the reference-facet checks into the store as defects in a rule file of their own, then delete the Java.* Adopted: two new codes, their own rule file, both Java methods deleted.
4. *State the narrowed refusal positively, from store facts, pin admitted and refused shapes, audit consuming emitters in the same commit.* Adopted, with the tenant fan-out case left as open fork 1 because I could not confirm from the tree whether the store states such a producer.
9. *Defect fragments change with the messages; unit tests compile through `EmittedCodeHarness.compileFilesStrictly`; name the class.* Adopted: both fragments named, two new fragments, `BatchFacetsTest`.

Run again after review round 1, on the routine fork (serve or refuse a child read through a routine step):

1. *Refuse; serving grows a routine-step arm on `windowedPageTail`, which R1228 deletes.* Adopted.
2. *The predicate reads relations later stages write (`graphitron_join_path_step_routine` from occurrence-depths), so the arms reading it belong in occurrence-depth-defects, not occurrence-producers (`defects-as-facts.adoc` § "Ownership").* Adopted, and it applies to `graphitron_occurrence_condition` (occurrence-bindings) too, which the first draft's override check read from occurrence-producers: the rules go under `occurrence-depth-defects/`, two files as § Implementation says; `FACET_REFERENCE_OVER_ROUTINE_UNSUPPORTED` stays put.
3. *`graphitron_join_path_step_routine` at any position is the right fact; do not key on `graphitron_routine_result`, a declaration-keyed relation that states only a path ending on a routine and would miss `Actor.recentFilms`.* Adopted.
4. *Evaluate the admitted predicate once: `FacetsQuery` reads every faceted producer unfiltered and the defect stops `generate` on the refused ones; state the shared sets in a `WITH` clause, not a view.* `FacetsQuery` reading every faceted producer unfiltered is adopted. The `WITH` clause is overruled by `fact-model.adoc`, which says a rule uses no common table expression: the arms repeat the `EXISTS` conditions, and R1267 stores the sets.
5. *The routine reason now covers a child reaching table rows through a routine; rewrite the catalogue row, the fragment and the `asFacet.adoc` bullet, and pin `Actor.films`, `Actor.recentFilms` and `FilmCast.castFilms`.* Adopted.

Run again for the rework after Done review round 2, on folding the two rule files into one that shares the sets through a `WITH` clause:

1. *A rule file may not use a CTE (`fact-model.adoc`, "A rule uses no common table expression").* Adopted: no `WITH`.
2. *Folding the files makes a four-arm chain, against "every rule … is divided until it is at most one `UNION` deep"; the two shipped files already have the natural-family shape the page prefers.* Adopted: the files stay two.
3. *A set several rules re-spell is a fact the stage that owns it stores.* Deferred to R1267, filed at Filip's direction. Its owning stage sits between occurrence-depths and occurrence-depth-defects, and R876's facets-producer node may be its home.

## Reviewer findings

### Round 1 (Spec → Ready review)

Verdict: **request revisions**. The goal is clear and the approach fits the tree: it reuses `FacetPlan`, `facetBuckets` and the per-batch `BatchCounts` pattern, and it says up front that it bridges symbols R1228 will retire, with the amendments that carry the new scope over. Every symbol, file and fixture the spec names exists under that name, and every claim about current behaviour I checked holds. One part of the plan is built on a wrong assumption about the store, and fixing it changes what the implementer builds, so it is the author's to settle.

**Finding 1 (question 1, viability; question 2, the plan as written): a child `@routine` is never a `ROUTINE` producer, so the routine half of the plan does not do what it says.** The store states a split child whose path starts at a routine as a `SELECT` producer. The routine is the first step of the join path, and there is no `ROUTINE` producer row for it. Both `facts/scenarios/routine-child-connection.graphqls` (`@assertAbsent` on `graphitron_occurrence_producer`, `Actor.filmCardsSplit, ROUTINE`) and R1228's batched-child node pin this. The spec says the same thing in its audit parenthetical under "Refusal, stated positively". The rest of the plan contradicts it:

- "**Routine.** The `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` arm drops its `graphql_root_operation` join, so a faceted routine connection anywhere gets the specific code." That arm joins `graphitron_occurrence_producer` on `kind = 'ROUTINE'`, which only a root routine has. Dropping the root join changes nothing for child connections, so no child routine connection would get the routine-specific code.
- Tests: "A child `@routine` faceted connection claims `FACETED_ROUTINE_CONNECTION_UNSUPPORTED`" fails under the plan as written. A child routine connection over a type no table binds (`Actor.films`, element `ActorFilm`) gets the general `FACETED_CONNECTION_UNSUPPORTED` instead.
- A child routine connection that hops on to a `@table` type (`Actor.recentFilms`, element `Film`) is a `SELECT`/`CHILD` producer over an `OBJECT` table type, so the new positive predicate lets it through. Its facet base, its `@reference` facets (the primary-key check and `FACET_REFERENCE_OVER_ROUTINE_UNSUPPORTED`, which also requires `kind = 'ROUTINE'`) and its emitter arm are left to an audit whose outcome the plan does not state.

What would satisfy it: decide whether a faceted child connection whose path starts at a `@routine` is served or refused. If it is refused, name the store fact the predicate reads (the path's first element being a routine, not the producer's kind) and the code it raises, then make the Routine bullet, the `FACET_REFERENCE_OVER_ROUTINE_UNSUPPORTED` scope and the Tests bullet say the same thing. If it is served, say which batched arm renders it and add it to the compilation and execution tests. Either way, `Actor.films` and `Actor.recentFilms` are the two cases a fact row should pin.

Non-blocking: open fork 1 (tenant fan-out children) has a recommendation and a way to settle it in the audit, which is enough for Ready.

### Round 2 (In Review → Done review of c5ae1a8)

Verdict: **request rework**, on question 1 only. The change is narrow, and nothing in the implementation has to change unless the author chooses to.

Question 2 is answered. Every piece of completeness evidence the spec named exists and passes on a verification build of trunk at `a6e58f1`:

- the rewritten `faceted-connection-unsupported` document (a union and a multi-table interface refused; `Store.customers` and the root and child `@table` interface connections as near misses);
- `faceted-routine-child-connection` (`Actor.films`, `Actor.recentFilms`, `FilmCast.castFilms` and the `@reference` twin each draw the routine code alone);
- the two new reference-code documents;
- the `faceted-child-and-interface-connection` scenario, which also pins the nesting-type case the emitter audit served;
- the three compilation twins, plus `FilmInfo.castFaceted`;
- the seven `GraphQLQueryTest` cases, including one facet statement per batch, filter-minus-self per parent, the hop filter and the PODCAST row in no bucket;
- `BatchFacetsTest`.

Question 1 also holds in substance. The walk's two checks are gone, `FacetsQuery` replaces `RootQuery`'s facets, the batched and discriminated arms bind facets as specified, the R1228 and R876 amendments landed with the wording the spec gave, and the reference pages state the new rules.

**Finding 1 (question 1: the spec body does not reflect what shipped).** The spec's first store bullet is "**One rule file, in occurrence-depth-defects**", and it says the routine-read and admitted sets "are that file's own and never a view". Architect point 4, which the spec adopted, says to evaluate the admitted predicate once. The delivery ships two rule files instead: `graphitron_occurrence_facet_carrier_entry_defect_rule.sql` and `graphitron_occurrence_facet_reference_entry_defect_rule.sql`, registered as `FACET_CARRIERS` and `FACET_REFERENCES`. The admitted predicate (`SELECT`, child or root `Query`, no routine step, no `TABLE`-recognized participant, a `graphitron_tabletype` element) is therefore restated three times across two files, kept in step by a comment alone. That matters for the lift the R1228 amendment names: lifting `FACETED_ROUTINE_CONNECTION_UNSUPPORTED` widens the admitted set, and that edit now has to land in both files. The implementer recorded the other deviation (the `TABLE`-participant narrowing) in the body under "As implemented", but not this one, and the body gives no reason for the split. As written, the spec claims one file and the tree has two.

What would satisfy it, either of:
- fold the two files into the one rule file the spec approved; or
- keep the split and say so in the spec body, with its reason, beside the existing "As implemented" note on the admitted set.

Then add a one-line "shipped at `<sha>`" note so the body reads as the delivered contract. No new test is needed either way: the four fact documents already pin every code the rules raise. Whichever choice the author makes, the next reviewer only needs to check that it was made, in the code or in the body.

*Response (the rework, which the round 2 reviewer's session took up at Filip's request, so that session is now an implementer and cannot hold the next Done gate).* The first option is withdrawn. `fact-model.adoc` rules out both halves of it: a rule uses no common table expression, and every rule is divided until it is at most one `UNION` deep. The two two-arm files are the shape that ruling prefers. The second option is taken. § Implementation now states the two files and why, the architect section records the overruled `WITH`, and the body carries the shipped note. The page's own remedy for the repeated predicate, storing the shared sets, is R1267, filed at Filip's direction. No code changed.

Non-blocking:
- `FieldFacets` collapses the per-occurrence `FacetsQuery` read per field. The spec said "no new plan type". This is a lookup rather than a plan type, and the R1228 amendment records that it goes with the launcher rows, so it is not a finding. A sentence in the body would make it visible.
- On a sandbox whose database was seeded before trunk's `outbox.lsn` column, `OwnedTransactionBodyExecutionTest` fails until the database is re-seeded (`.claude/web-environment.md`). `FactGraphsTest.aNestedReadSeesItsOwnCapture` (R876) failed once and passed on resume; it depends on test order. Neither is R1246's.
