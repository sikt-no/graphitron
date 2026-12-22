---
id: R1245
title: "A hop joins from the row its path stands on, in the direction the path walks it"
status: In Review
bucket: bug
theme: codegen-correctness
depends-on: []
created: 2026-12-08
last-updated: 2026-12-22
---

# A hop joins from the row its path stands on, in the direction the path walks it

## Goal

Every step of a `@reference` path joins from the row the path has reached, in the direction the path
walks the key. Today a path that passes the same table twice can silently return the wrong rows. An
actor's co-stars are the plainest case:

```graphql
type Actor @table(name: "actor") {
  coStars: [Actor!]! @reference(path: [
    {key: "film_actor_actor_id_fkey"}, {key: "film_actor_film_id_fkey"},   # to the actor's films
    {key: "film_actor_film_id_fkey"}, {key: "film_actor_actor_id_fkey"}])  # and to everyone in them
}
```

The build accepts this without a message, and the field answers with the actor itself, repeated. When
this lands it answers with the co-stars. The same fault makes a step over a
self-referencing key (a foreign key from a table to itself, such as `category.parent_category_id`)
read the parent where the path goes to the children, or the children where it goes to the parent,
depending on the kind of field.

## The fault

The direction is not missing. `BuildContext.synthesizeFkJoin` decides it once per hop and stores it as
the hop's column pairs (`On.ColumnPairs.slots`), each naming the column on the side the hop leaves and
the one on the side it reaches. One renderer ignores the pairs: `JoinFragments.emitKeyedJoin` writes a
catalog foreign key as `.join(x).onKey(Keys.<CONSTANT>)`. The constant names no side, so jOOQ picks one
from what the statement already holds, and where a table is there twice it takes the first, logging
"Ambiguous match found" at `INFO`.

Measured on 2026-12-22 by rendering each path through the generator and running its join against the
Sakila fixture with jOOQ 3.20.11:

| Shape | Rendered by | Right | Today |
|---|---|---|---|
| **1.** A later hop leaves a table the path holds twice (`Actor.coStars`, actor 1) | `emitForwardJoin` from `PathFragments.emitForwardBridging`; `emitBridgingJoin` too, where the table a hop arrives at recurs later in the path | actors 1, 1, 1, 2, 3 | actor 1 only |
| **2.** A self-referencing key walked to the parent, terminal-first (`FilmCategory.parentCategoryName: String`, film 1 in Comedy) | `emitBridgingJoin`: column references, filters' `EXISTS`, lookups, polymorphic children | Genre | null; film 2, in Genre, reads its child Action |
| **3.** A self-referencing key walked to the children on the first hop, with a condition on it (`Category.children` under `@splitQuery`, category 2) | `emitForwardJoin` from `BatchedRowsFragments.parentJoins` | 5 | 1 |
| **4.** A self-referencing key on a list, after another step (`FilmCategory.childCategories`, film 2 in Genre) | `emitForwardJoin` from `PathFragments.emitForwardBridging` | 2, 3, 4 | none; film 1, in Comedy, reads its parent |

Shape 1 reaches the terminal-first order as well: the films of actor 2's co-stars, joined from the last
table back, are films 1 to 4 and come out as 1 and 4.

The store's emitters join on column pairs already (`LiftEmitter.hopJoin`; `ProjectionEmitter`, whose
`siblingsByOriginalLanguage` in `facts/scenarios/projection-unit.graphqls` is shape 1), so one schema
gets different rows depending on which of the two renders the type.

## Shape 4 is a break, made on purpose

Shape 4 is wrong by the model and right for one reading of the schema. A list of `Category` on `Film`
along `film_category`, `category` and the parent key can mean each film's categories' parents. The
model takes the direction from the field being a list and says children; today's rendering returns the
parents, by accident. After this item it returns the children. `graphitron-principles.adoc` ("Existing
schemas keep working") asks for a break to be decided on, and this one is: it is necessary, since the
only rows it moves are incorrect ones (Filip, 2026-12-22).

An author who means the parents can write them today, and gets the same rows before and after: the
last element is a `condition:` whose method equates the two columns, in place of the key.

```graphql
parentCategories: [Category!]! @reference(path: [
  {key: "film_category_film_id_fkey"}, {key: "film_category_category_id_fkey"},
  {condition: {className: "...", method: "toParent"}}])   # child.parent_category_id = parent.category_id
```

The change is announced with that path as what to write instead. The parents come from one join order,
not from the schema: a routine write over the same steps already answers the children
(`filmCategoryChildren` in `facts/scenarios/routine-write-reach.graphqls`), the store states the
children, so R1228 brings the same change, and an author who meant the children gets wrong rows now.
The steps it can move are those over a foreign key from a table to itself, on a list or connection,
past the path's first step or on a first step carrying a condition.

Shapes 1 to 3 have no such reading.

## Implementation

The two orders are two functions, and land as two commits. `emitBridgingJoin` corrects shape 2, and
shape 1 in its order, and moves nothing an author may rely on: `fix(R1245)`. `emitForwardJoin` corrects
shapes 3 and 4, and shape 1 in its order: `fix(R1245)!`, its `BREAKING-CHANGE:` footer giving the
`condition:` path.

* `render/JoinFragments`: `emitForwardJoin` and `emitBridgingJoin` render the pairs through
  `slotEquality` whatever the keying. `emitKeyedJoin` and `emitForwardJoinOnSlots` go, the second being
  what the first now does.
* `render/RootLauncherRenderer.reachedSource`: its branch around `onKey` goes; every hop joins through
  `PathFragments.emitForwardBridging`.
* `rewrite/generators/JoinPathEmitter`: `emitBridgingJoin`, `emitForwardJoin` and `emitForwardBridging`
  have no callers and go.
* `On.Keying` stays, as the pairs' provenance, which `OrderByResolver` names in a message. It no longer
  decides what is emitted, and its javadoc says so. Folding it away is effort on code that leaves with
  the walk.
* Prose that describes the old join: the javadoc of `On`, `JoinStep`, `JoinConditionRef`,
  `ParentCorrelation.OnParentJoin`, `ForeignKeyRef`, `PathFragments` and
  `MultiTablePolymorphicEmitter.branchBridgingJoins`, and the `.onKey` paragraph of
  `emitter-conventions.adoc` ("Column-to-column comparison").

`onKey` compares nothing in Java, so it compiles whatever types a converter gives the two columns. The
pairs go through `ColumnComparison.equality`, which reconciles them, and later hops now depend on it.

## Tests

A scenario under `graphitron-model/src/test/resources/facts/scenarios` holds the four shapes, claims
each step's `graphitron_join_path_step_column` rows, and is queried through its facade by an execution
test in `graphitron`. Each case fails on today's rendering first, with the rows in the table above. The
types in it nest no nesting type, or the store would render them (`ProjectionFlip`) and the test would
pass without the change. Beside the four:

* shape 1 in the terminal-first order, a path arriving at a table that recurs later in it;
* shape 2 once more as an object absent with the one value read off it, whose presence probe is a
  separate caller of the terminal-first order (`PathFragments.reachExists`), and as a filter argument,
  which is right today: conditions classes are rendered from the store. Shape 3 off a handed record (`CategoryCarrier` in the Sakila example is the model);
* a hop past the first over a key whose two columns differ in Java type, in each order, which has only
  single-hop fixtures today;
* the `condition:` path that shape 4 is announced with, answering the parents before the change and after;
* `Category.parent` and `Category.children` unchanged, selected and handed.

`GeneratedSourcesLintTest` refuses `.onKey(` in emitted sources, whichever emitter wrote them.

## Documentation

`reference.adoc`, "Inferred on one table", states the direction rule for an inferred path only. It
gains:

> A step you write over a self-referencing key takes its direction the same way, wherever it stands in
> the path: on a single-valued field to the row the key points at, on a list or a connection to the rows
> pointing back. To read the parents from a list, end the path on a `condition:` element instead of the key.

`join-with-references.adoc` ("Pitfalls") advises replacing a `condition:` hop that is really a key
equality with `{key:}`, and gains that exception. `emitter-conventions.adoc` gains the rule that no
emitter joins on a key's constant, in place of its paragraph on `.onKey`. Both rules are signed off
(Filip, 2026-12-22) and reach their pages with the commit that makes them true.

## Handover

Landed as the two `fix` commits the plan asks for, pinned by `RepeatedTablePathExecutionTest` over
`facts/scenarios/repeated-table-path.graphqls` and `diverged-key-later-step.graphqls`. Seven of its
eleven cases failed on the old rendering, with the rows the table above gives; the filter argument, the
`condition:` path, the plain steps and the diverged key were right before and stay so.

The principles-architect, consulted at pickup and before this handover, raised:

* that the filter case could not fail first, since conditions classes are rendered from the store; the
  presence probe takes its place, and the filter stays as a case that is right before and after;
* that the lint scans the Sakila example's sources only, so it holds for the shapes that schema has;
* stale prose on `JooqCatalog.fkJavaConstantName` and `JoinFragments`, and a partial claim in the
  second scenario, all corrected;
* that a key with no `Keys` constant is still refused (`BuildContext.synthesizeFkJoin`) though nothing
  emits the constant now. Left alone: relaxing it changes what is accepted, which is another item.

Open for Filip: the signed-off sentence in `reference.adoc` says a list goes "to the rows pointing
back". Read from the code, not run: a list of scalars or enums, and a list-valued filter argument, go to
the row the key points at (`Steps.keyColumns`, `FieldBuilder`'s single-valued `parsePath`). The
behaviour is older than this item; the sentence could say "a list or a connection of a type bound to a
table".

## Retired vocabulary

* `emitForwardJoinOnSlots`, `emitKeyedJoin`
* `.onKey(Keys.<CONSTANT>)` as a join graphitron emits

## Other solutions we've considered

* **A `reverse: Boolean` on the path element.** It would state a direction the model already holds and
  the renderer would still ignore, so shapes 1 to 3 would stay wrong, and shape 1 has no
  self-referencing key to reverse. What it could answer is shape 4's other reading, where the direction
  the model derives is not the one the author means, and there it would save writing a Java method. That
  is R1280, which records it as an option.
* **Column pairs only where a table repeats.** The fragment sees one hop and cannot tell: the repeat can
  sit in the statement around it, as `reachedSource`'s does. The lift made the same choice.
* **Holding shape 4 back until R1280.** The renderer would keep `onKey` behind a test for exactly the
  accidental case, a second statement of a direction the model has already decided.
* **Leaving it to R1228**, which deletes these renderers. That node is blocked, and the rows are wrong
  and silent until then.
