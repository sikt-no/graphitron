---
id: R1231
title: "A condition method on a batched child can receive the batch parent keys"
status: Spec
bucket: feature
priority: 4
theme: pagination
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# A condition method on a batched child can receive the batch parent keys

## Goal

A `@condition` method on a batched child fetch can take the batch's parent keys by writing `$parentKeys` in its `argMapping:`, so the author can restrict a view inside the statement graphitron generates. (A *batched child fetch* is a `@splitQuery` field or a child connection. Graphitron resolves it with one statement per batch of parents, joined to `parentInput`, a `VALUES` table of the parents' keys.) Today the method receives only table aliases, arguments and context values. When the field reaches a grouping view behind a `condition:` hop or past its first hop, nothing restricts the view, and Postgres builds the whole view before it joins the view to the batch's keys. Sikt-no/graphitron#592 (item 2) requested this. There the full build costs about 2 to 4 s per batch, against about 0.1 s for the same view restricted with `key = ANY(:parentKeys)`.

The shape that benefits comes from the fixture this item adds. A view counts each actor's films per category. It has no foreign key, so the field reaches it through a `condition:` hop:

```graphql
type Actor @table(name: "actor") {
    categoryFilmCounts: [ActorCategoryFilmCount!]! @splitQuery
        @reference(path: [{condition: {
            className: "no.sikt.graphitron.rewrite.test.conditions.ParentKeyConditionFixtures",
            method: "countsOfActor"}}])
        @condition(condition: {
            className: "no.sikt.graphitron.rewrite.test.conditions.ParentKeyConditionFixtures",
            method: "countsOfBatch",
            argMapping: "actors: $parentKeys"})
}
```

```java
public static Condition countsOfActor(Actor actor, ActorCategoryFilmCount counts) {
    return counts.ACTOR_ID.eq(actor.ACTOR_ID);
}

public static Condition countsOfBatch(ActorCategoryFilmCount counts, Set<Record1<Integer>> actors) {
    return counts.ACTOR_ID.in(actors.stream().map(Record1::value1).toList());
}
```

Without the field-level `@condition`, the statement for a batch of actors is `parentInput join actor on actor.actor_id = parentInput.actor_id join actor_category_film_count c on c.actor_id = actor.actor_id`. Postgres cannot push that join into the view's `GROUP BY actor_id, category_id`, so it counts every actor's films. With it, the statement also carries `c.actor_id in (?, ?, ...)`, bound to the batch's actor ids. That qualifier names only the view's own column and constants, so Postgres pushes it into the view and counts the batch's actors only.

**What the keys are.** `$parentKeys` receives the primary key of each parent in the batch, the values `parentInput` carries. It does not receive the target's key or a foreign key value. A field whose batch is keyed on some other table's key refuses `$parentKeys` at build time (below), so the parameter has one meaning wherever it is accepted.

**What this does not reach.** The method returns a `Condition`, and that `Condition` lands on the field's target alias. It restricts a view only where the view carries the parent's key, or a value the method can compute from it, among the columns it groups on. Postgres pushes no qualifier into a recursive view's recursion, and no `Condition` changes that. A recursive source keyed on the batch is a child `@routine` step taking the keys, which is a separate item if anyone asks for it. A `condition:` method on a `@reference` path step still takes exactly its two tables (see *Scope* below).

## Scope

Glosses. A child producer's *lift* is how its batched statement restarts from the parent (`docs/architecture/reference/code-generation-triggers.adoc` § Producer). Under a *source lift*, the batch is keyed on the parent's primary key, and the statement anchors the parent's table and walks the whole path. Every path of several hops, and every path whose hop carries a condition, takes one. Under a *target lift*, the batch is keyed on values the parent already holds, and the statement starts at the target. A one-hop path with no condition on it takes one.

`$parentKeys` is accepted on the `@condition` of a field occurrence that is a child producer, which is where a batch exists: field-level, argument-level and input-field-level alike. All three fold into the one condition method graphitron generates per field occurrence, so they share one signature. It is accepted where the lift's key table is the parent's own table, which covers every source lift. It also covers a list target lift whose foreign key references the parent's key, as `Language.films` over `film.language_id`. It is refused in two cases:

- **No batch.** On a root field, an inline child (read into its parent's statement), or any occurrence that is not a child producer, the `@condition` fails the build with `CONDITION_PARENT_KEYS_WITHOUT_BATCH`. Passing `null` would make an inline child under a batched producer silently receive nothing, or its grandparent's keys. The remedy text names `@splitQuery`.
- **Keyed on another table.** A one-hop field following the parent's own foreign key to the target (`Film.language`), and a field whose parent's class hands over the target's own records through a member (`CreateFilmsPayload.films`), are keyed on the target's key. There the `@condition` fails with `CONDITION_PARENT_KEYS_NOT_PARENT_KEY`, naming the key table. Those statements already start at the target, keyed on its columns, so the keys never need restating. Refusing them keeps `$parentKeys` to one meaning. An edit that moves a field between the two lifts, adding a `condition:` hop for example, then moves it between accepted and refused, never between two meanings.

**Path-step conditions stay out.** A `condition:` method on a `@reference` step is not a call in the store: `graphitron_join_path_step_method` states the method, and the emitter hands it `(source alias, target alias)` through `PathFragments.emitTwoArgMethodCall`. Giving it fills would make it a call with a parameter list, a model change of its own. The reporter's shapes do not need it. Under a source lift the keys are the parent's, and the view is the field's target, so a field-level `@condition` reaches it, as in the Goal. Whether a path-step method should become a call is a question for Alf and Filip at Spec review. If they say yes, it gets its own item.

## Implementation

**The fill: `SOURCE`, widened to conditions.** `graphitron_occurrence_call_parameter.fill` already has `SOURCE`, the batch keys a child `@service` takes. A `CHECK` holds it to `call_kind = 'SERVICE'`. The value is the producer's batch keys, whichever call takes it, and `code-generation-triggers.adoc` § Bind states a call's parameter list as one relation whatever the call's kind. So this item adds no fill kind. It widens the `CHECK` to `SERVICE` or `CONDITION`. It restates the `fill` column comment so `SOURCE` reads "the batch keys of the producer whose statement makes the call: inferred by shape for a `@service`, written as `$parentKeys` for a `@condition`". `graphitron_occurrence_call_parameter_written` does not change: it holds `@service` fills only, a condition's `$session` is read straight off `graphitron_argmapping_pair` in `graphitron_occurrence_condition_parameter_rule.sql`, and `$parentKeys` on a `@service` is refused, so no row of it would reach that relation.

**Recognition: written, never inferred.** A `@service` infers `SOURCE` from the parameter's shape, a collection delivering many, because nothing else could fill it. A `@condition` already has a by-type ladder, and a list of `@nodeId` already reaches it as `List<RowN>` (`condition.adoc` § Constraints). Inferring keys from shape there would collide with that ladder, and an argument added later could silently take the parameter. The author therefore writes it: `argMapping: "<parameter>: $parentKeys"`. `ArgMappingSigil` gains `PARENT_KEYS_LITERAL = "$parentKeys"` and a `Binding.ParentKeys` arm. The sigil is accepted at the `@condition` site only. At every other site it takes the existing unsupported-sigil refusal, as `$context.<key>` does on `@condition` today. It deliberately does not reuse `$source`, which `@routine` already spells as one column of the row a routine is applied to.

**Store rules.**

- *The fill.* A rule file of its own in `occurrence-bindings`, `graphitron_occurrence_condition_parent_keys_rule.sql`, writes the `SOURCE` row for a condition parameter a `$parentKeys` pair names. It is not one more arm of `graphitron_occurrence_condition_parameter_rule.sql`, which is already a balanced union. The fill is written whether or not the site qualifies, so the defects below can read it. `graphitron_occurrence_condition_signature` gains `takes_parent_keys`, set where any call folded into the occurrence's condition method has a `SOURCE` fill, beside `takes_context` and `takes_session`.
- *The defects.* `graphitron_occurrence_condition_parent_keys_defect_rule.sql` (occurrence-bindings, which already reads `graphitron_occurrence_producer_lift`) writes four codes at the `@condition`. `CONDITION_PARENT_KEYS_WITHOUT_BATCH` fires where the occurrence carrying the condition method is no `CHILD` producer. `CONDITION_PARENT_KEYS_NOT_PARENT_KEY` fires where the producer's lift `key_table` is not the occurrence's source table (`graphitron_occurrence_source_table`). The element-shape pair mirrors `graphitron_occurrence_service_source_entry_defect_rule.sql`: `CONDITION_PARENT_KEYS_NOT_KEYS` fires where the parameter is not a `Set` or `List` of `org.jooq.RecordN`, `org.jooq.RowN`, or a table record, and `CONDITION_PARENT_KEYS_OTHER_TABLE` fires where it collects another table's records. The `@service` rule's codes are not reused, because the remedy names a different directive. Each code gets its remedy text in the defect catalog and its `defects/` fact document.

**The classified gate.** `ServiceCatalog.reflectTableMethod` rejects a parameter that is neither an argument nor a context key. It admits a `$parentKeys`-bound parameter as `ParamSource.Sources`, built through `classifySourcesType`, the arm `@service` batch keys already use. No new `ParamSource` arm is added. `MethodRef.callParams()` already drops `Sources`, and the classified rail emits no condition call, so nothing else on that side changes. `inferBindingsByType` already skips a sources-shaped parameter.

**Emission.** Condition glue is store-driven. `ConditionQuery.read` reads the fills and `takes_parent_keys`. `ConditionEmitter.reasonFor` accepts `SOURCE` where today an unknown fill throws. `ConditionEmitter.argument` renders it as the glue's `keys` parameter, converted to the shape the method declares. For that conversion, reuse the helper `CallEmitter` uses for a service's keys (`batch.declareKeys`) rather than writing a second. The glue signature becomes `(<Table> table, Map<String,Object> args[, env][, dsl][, <keysType> keys])`, with `keys` present iff `takes_parent_keys`. Its type is the rows method's own `keys` type, `List<RowN<...>>` of the parent's primary key columns for a `@splitQuery`. The call sites that pass the glue's arguments pass `keys` too: `RootLauncherRenderer.glueExpression` in the `BatchedRowsFragments` where-fold, and `MultiTablePolymorphicEmitter.BranchWhere.ofGlue`. The connection arm hoists that fold into its `where` local, and `windowedPageTail` builds both the ranked page statement and `countSource` from it, so the page and the count are both restricted. Under `TenantStrategy.Fanned`, the glue receives the keys of the statement it is folded into, the ones that statement's `parentInput` is built from. Until `ConditionEmitter` renders the fill, `EmissionCensusTest` carries it as a census entry. This item lands both, so the entry is removed in the same change.

**Contract to the method.** The keys are the batch's parents' primary keys, in no promised order, possibly with repeats. A restriction that admits more rows than the keys select is safe, because the `VALUES` join still pairs every row with its parent and supplies the batch position each row scatters back to. A restriction that admits fewer rows drops rows from the result, exactly as any `@condition` does. The method may restrict a composite key exactly, with `DSL.row(t.A, t.B).in(keys)` over `RowN` keys, or as a per-column superset. Graphitron calls the method once per statement, while building it. It does not call the method per parent.

## Tests

`docs/architecture/how-to/testing.adoc` governs the tiers. No assertion reads the text of generated SQL or generated source.

- **Fixture.** `graphitron-sakila-db`'s `init.sql` gains the view `actor_category_film_count` (`select fa.actor_id, fc.category_id, count(*) as film_count from film_actor fa join film_category fc on fc.film_id = fa.film_id group by fa.actor_id, fc.category_id`). R1230 adds the same view with synthetic keys. Whichever item lands second reuses it and adds only what it lacks. This item needs no synthetic key, since it reaches the view through a `condition:` hop. `graphitron-sakila-service` gains `ParentKeyConditionFixtures` with the two methods in the Goal, plus a composite-key and a `RowN` variant. `graphitron-sakila-example`'s schema gains `Actor.categoryFilmCounts` as in the Goal, a child-connection twin with `totalCount`, and a two-hop field ending at the view. In the web sandbox, an `init.sql` change triggers the jOOQ-catalog cascade described in `.claude/web-environment.md`.
- **Store claims** (`graphitron-model`, fact documents). A `scenarios/` document claims the `SOURCE` row on the `CONDITION` call at `Actor.categoryFilmCounts`, and `takes_parent_keys` on its signature. A minimal-pair `defects/` document per code: the same `$parentKeys` method on a batched child (no defect) and on a root field (`CONDITION_PARENT_KEYS_WITHOUT_BATCH`); a two-hop field (accepted) and a one-hop field following the parent's foreign key (`CONDITION_PARENT_KEYS_NOT_PARENT_KEY`); `Set<Record1<Integer>>` (accepted), `Set<Integer>` (`..._NOT_KEYS`) and `Set<FilmRecord>` under `Actor` (`..._OTHER_TABLE`). Also a claim that `$parentKeys` on a `@service` `argMapping:` takes the unsupported-sigil refusal.
- **Unit tier.** A `ConditionEmitter` test asserting the glue method's signature: a `keys` parameter of the rows method's keys type exactly when `takes_parent_keys` holds, and none otherwise. Parameter signatures are what the unit tier asserts (`testing.adoc` § Unit tier). The body is covered by compilation and the execution tier.
- **Rows** (execution tier, `graphitron-sakila-example`, beside the `splitQueryConnection_*` cases in `GraphQLQueryTest`). A query reaching several actors and selecting `categoryFilmCounts { categoryId filmCount }` returns each actor's own counts. The test checks them against counts computed from `film_actor` and `film_category` directly, in the existing round-trip count: root plus one batched statement. The connection twin returns each actor's first page and `totalCount` in root, page and count statements. The two-hop field and the composite-key variant return exactly their own rows.
- **Rows visited, the goal's evidence.** This is the same harness R1230 specifies, and its Spec review asks Alf and Filip whether a planner effect may be pinned at all. A test calls the generated rows method for a batch of two actors, runs the captured statement under `EXPLAIN (ANALYZE, FORMAT JSON)`, and asserts that the scan of `film_actor` beneath the view's aggregate visited only those actors' rows. If the ruling goes against it, the Done gate rests on a recorded before/after timing against the fixture instead. Whichever item lands first builds the harness.

## User documentation (first-client check)

`docs/manual/reference/directives/condition.adoc` § "How the method's parameters are bound", in *The other parameters*, gains a rung after `$session`:

> . `$parentKeys` written for it in `argMapping:`, the primary keys of the parents in the batch, on a field graphitron resolves one batch of parents at a time: a `@splitQuery` field or a child connection. Declare the parameter as a `Set` or a `List` of the parent table's key as `Record1<Integer>` (or `RecordN`, `RowN` for a composite key), or of the parent table's generated record. The keys come in no promised order. Use them to restrict a view the field reaches, where Postgres would otherwise compute the whole view before matching it to the batch:
>
> `counts.ACTOR_ID.in(actors.stream().map(Record1::value1).toList())`
>
> A restriction wider than the keys is safe, since the generated statement still matches each row to its parent. On a field that is not batched, or one following the parent's own foreign key in one hop (whose statement is already keyed on the target), the build refuses `$parentKeys`.

§ Constraints gains the four codes, one line each, with their remedies. `docs/manual/explanation/batching-model.adoc` § "When you should care" gains a bullet, *A batched child over a view is slow*. It points first at a one-hop key, which the generator restricts itself (R1230's bullet), and then at `$parentKeys` for a view behind a `condition:` hop or further away. `docs/manual/reference/directives/splitQuery.adoc` § "See also" links the new rung.

## Other solutions we've considered

- **A `Field<K[]>` parameter**, which #592 suggests: one array bind, usable as `col.eq(any(keys))`. It would be a shape only conditions take, judged by a rule of its own, with no composite form. The `@service` key shapes are already judged by the store, cover composite keys, and are what "the same logic and the same behaviour" (§ Bind, Alf 2026-11-27) asks for. An author who wants one array bind can build it from `Record1::value1`.
- **Infer the keys parameter from its shape**, as `@service` does. Rejected above: it collides with `@condition`'s by-type ladder and with `List<RowN>` node-id keys, and an argument added later could take the parameter silently. Whether inference is ever wanted on `@condition` is a question for Alf and Filip at Spec review.
- **A directive argument naming the parameter** (`@condition(parentKeys: "actors")`). It would be a second binding surface beside `argMapping:`, where `$session` already sets the precedent for a value graphitron supplies.
- **Accept `$parentKeys` under every lift and document which key arrives.** The meaning would then depend on a derived decision, the lift, which an unrelated path edit flips. With same-typed keys (`Integer` ids on both tables) the flip would be silent. Refusing the one-hop foreign-key shape costs nothing, because its statement is already keyed on the target.
- **Hand the keys to path-step `condition:` methods too.** See *Scope*: it makes those methods calls, which the reporter's shapes do not need.

## Roadmap entries

- R1230 restricts the target-lift shapes from the generator side, with no author involvement. This item covers the source-lift shapes R1230 cannot reach. The two are independent, and they share the fixture view and the rows-visited harness.
- R1229 (skip the page query when no rows are selected) is the other half of #592's first request and is independent.
- R11 (`DSLContext` on `@condition`) is the neighbouring fill. Its body still names `ArgCallEmitter`, which is now retired to `nestedMapValueExpr`, and `condition.adoc` now refuses a `DSLContext` parameter in favour of `$session`. R11 needs a staleness pass. This item does not depend on it.

## Reviewer findings

### Round 1: Spec → Ready, request revisions (session_01FY5Uvrt6Dw4tEkFLCQgCC6, 2026-12-02)

Question 1 holds. When this lands, an author whose batched child (a `@splitQuery` field or child connection) reaches a grouping view behind a `condition:` hop or past its first hop can write `$parentKeys` in the field's `@condition` `argMapping:` and receive the batch's parent primary keys, so the method can restrict the view inside the statement and Postgres stops building the whole view per batch; the build refuses the sigil where there is no batch, or where the batch is keyed on another table. The store-side claims check out: the `SOURCE` fill and its `CHECK`, `graphitron_occurrence_condition_signature`'s `takes_*` columns, `graphitron_occurrence_producer_lift.key_table` with the source/target lift split its rule comment states, `graphitron_occurrence_producer.start = 'CHILD'`, the service source defects to mirror, and every emitter, renderer and doc anchor named. Question 2 fails on one seam.

1. **Where the batched call site learns the glue takes `keys` is unstated, and the spec says that side needs nothing.** Emission makes the glue *method* take `keys` from the store's `takes_parent_keys`, and names `RootLauncherRenderer.glueExpression` as a call site that passes it. That renderer writes the argument list from `GlueCall(method, takesEnv, takesDsl)`. For a batched child the `GlueCall` comes from `LauncherCommands.whereOf` off the `ConditionRelation`, whose `ConditionCommand.readsRequestContext`/`readsSession` `ConditionCommands.row` folds from the classified `WhereFilter`s (`WhereFilter.anyReadSession`, over `callParams()`). So the classified rail does decide this call's shape. And because `callParams()` drops `ParamSource.Sources`, nothing on that rail would see a `$parentKeys` parameter. (The root rows, `LauncherCommands.storeRootRow`, and the multi-table branches in `TypeFetcherGenerator` already take their flags off the store's condition row.) As planned, the glue would declare `keys` and the batched call would not pass it. To be Ready, the plan says what carries the fact to the call site (presumably a third `GlueCall` flag) and which rail it is read from: the store's `takes_parent_keys` beside a classified `takesDsl` on the same `GlueCall`, or a classified fold that sees `Sources`, or the batched `whereOf` moving onto the store row the way the root rows did. That fork decides how many places own the glue's signature, so it is the author's to settle, with the architect consulted, not the implementer's.
2. **`graphitron_occurrence_call_parameter_written` is the service-side relation.** Its writer (`graphitron_occurrence_call_parameter_written_rule.sql`) reads `call_kind = 'SERVICE'` candidates and `@service` pairs only, and its table comment describes a service call. A condition's `$session` row does not pass through it: `graphitron_occurrence_condition_parameter_rule.sql` reads `$session` straight off `graphitron_argmapping_pair`, which is the place the new rule file mirrors. Since the plan also refuses `$parentKeys` on `@service`, nothing would ever write the proposed `SOURCE` / `$parentKeys` row into `_written`. Drop that extension from *The fill*, or say what would write the row.

Ready once the plan names how the batched call site's argument list learns about `keys`, and which rail that comes from, and the `_written` sentence is resolved.
