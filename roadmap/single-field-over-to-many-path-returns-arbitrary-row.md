---
id: R1110
title: "A single-valued field over a to-many path returns an arbitrary row, and @defaultOrder on it is silently ignored"
status: In Progress
bucket: bug
priority: 3
theme: codegen-correctness
depends-on: []
created: 2026-10-27
last-updated: 2026-12-24
---

# A single-valued field over a to-many path returns an arbitrary row, and @defaultOrder on it is silently ignored

## Goal

A field that holds one row is never answered with a row nobody chose. Where the schema reads such a
field along a foreign key that reaches many rows, and nothing the author wrote says which one is
meant, the build fails at the field and says how to state it. Today the build passes without a word
and the field answers with whichever row the database reaches first.

The shape is one parent, many rows, one slot:

```graphql
type Store @table(name: "store") {
    storeId:   Int! @field(name: "store_id")
    customer:  Customer      # refused after this item: a store has many customers
    customers: [Customer!]!  # fine: a list holds them all
}
type Customer @table(name: "customer") {
    customerId: Int! @field(name: "customer_id")
    store:      Store        # fine: the same key the other way, a customer has one store
}
```

`customer.store_id` points at `store`. Followed from the customer, the key reaches one store.
Followed back from the store, it reaches every customer pointing there, and `customer.store_id` is
under no unique constraint, so the catalog says there may be several. No `@reference` is needed to
get here: a path is inferred over the one key between the tables in either direction, so the bare
field above is enough.

Measured on trunk `16b9a87` with fields of this shape added to the sakila example, built, and read
through GraphQL on PostgreSQL:

* The build accepted every form (inferred, written `@reference`, scalar, with `@defaultOrder`, with
  `@splitQuery`) with no error and no warning naming any of them.
* Store 1 answered customer 1, Mary. After `update customer set email = email where customer_id = 1`,
  which changes no value, the same query answered customer 2, Patricia.
* `@defaultOrder(fields: [{name: "customer_id"}], direction: DESC)` on the field changed nothing: it
  answered the same two customers, never customer 4, the highest id. The generated read has no
  `ORDER BY`.
* The same field with `@splitQuery` answered `null` and an error.

Two scalars over the same path are two subqueries, so they can answer from *different* rows: a
`name` and a `lang` that belong to no single row. This was measured with hand-written SQL in the
generated shape over a synthetic history table (three rows per parent, one index per column set):
3372 of 5000 parents answered such a pair. It has not been reproduced with generated code.

## What a request answers today

The shape has one cause and several answers, depending on which reader the field gets:

| Field | Reader | Several rows match |
|---|---|---|
| Object or scalar, read inline | `ProjectionUnitRenderer`, `PathFragments.scalarInnerSelect`; in the store's emitters `ProjectionEmitter.subselect` and `singleRow` | any one of them, silently |
| Interface or union over several tables | `MultiTablePolymorphicEmitter.buildScalarPerParentFetcher` | the lowest primary key across all the tables, silently |
| Single record behind the store's per-parent read | `LiftEmitter.scatter` | the batch fails, since `c68e1ab`; before it, the last one fetched, silently |
| Interface on one table (`@discriminate`) | `TypeFetcherGenerator.buildTableInterfaceFieldFetcher`, `fetchOne()` | the field fails |
| `@splitQuery` | `SplitRowsMethodEmitter.buildScatterSingleByIdxHelper` | the batch fails |

The refusal removes the question for all of them, so this item changes none of these readers, and the
generator being retired (`rewrite/`, `render/`) gets no fix.

## The rule

A field is refused when all of this holds:

* it returns neither a list nor a connection (no `graphitron_field_many` row; a list of scalars holds
  many and is not single);
* it reaches several rows: a type it must reach is reached by joins, and a step of that path rides a
  key that reaches several rows of the table it arrives at, whether the path is written, inferred, or
  inherited from an interface's field; or it is a field of a root operation type reading a table, which
  reaches every row of it (`type Query { film(title: String): Film }`), the root read's generated
  `fetchOne` failing the request today where more than one matches;
* nothing the author wrote picks among them.

What picks among them:

* a `condition:` on that step whose method settles: the author's word that at most one row is left,
  which the catalog cannot check (see Rulings). Every step reaching several rows needs its own;
* `@condition` on the field itself, where the field returns an object: the same word, given once for
  the whole path. On a scalar it does not count, since neither `ProjectionEmitter.terminal` nor
  `SelectTerm.ScalarSubselect` applies one to the subquery (read in the code, not run);
* a `@lookupKey` argument: `LOOKUP_KEY_NOT_IDENTIFYING` already holds it to one row;
* `@pivot`: it aggregates the rows rather than choosing one;
* filter arguments the client must send, non-null down to the bound column (a field of an input
  object counts only where the argument and every input field above it are non-null), that together
  cover a key identifying a row of the table the many-reaching step arrives at, or the root's table:
  its primary key or a unique key whose columns are all NOT NULL (`sql_constraint.identifies_row`).
  `Store.customer(customerId: Int!): Customer` is picked; see ruling 5.

What does not: a nullable filter argument, or a condition on an argument, since a client may leave the
argument out; the discriminator of an interface, since several rows may share it; and `@defaultOrder`, refused
here by a rule of its own below.

A step joined by a condition method alone stays accepted, and so does a step into a table-valued
routine's result (see Rulings): no key says several rows are reached, and the author's word is all
there is. A step out of a routine's result, matched by name to a table's primary key, reaches one row.

An interface or union over several tables is judged one participant at a time, each by its own path.
A field whose participants each reach at most one row stays accepted even though two participants may
both have a row; that is a different defect, over no to-many path, and is not covered here. Neither is
a list of scalars such as `[String]` over a to-many path. It returns a list, so this rule leaves it
alone, but the store's emitter appears to read it through the same one-row subquery (`terminal` never
looks at the list depth; not run). The implementer checks that and files it if it holds.

## Implementation

Two landings, the first shipped.

**1. A path's reach is stored once.** Shipped at `c68e1ab` as node L19 of R1228, by R1274's session. The
node specifies the relations.

Landing 2 reads one of them, `graphitron_join_path_fan_out`: keyed as the path, a row where a step rides
a key that reaches several rows *and carries no condition of its own*, its `position` naming the first
such step. Naming the first step that reaches several, and whether it is conditioned, would not be
enough: a path with two, only the first conditioned, would pass. A path with no row there reaches one
row, or reaches what no key states, by a condition alone or into a routine's result
(`graphitron_join_path_reach`: `ONE` or `UNJUDGED`), or every step reaching several carries a condition.
All of these are accepted here.

The routine write's rule already reads the same relation, so ruling 2 holds for that write: a
single-record routine write over a key step *with* a condition is accepted.

**2. The refusal.** One rule file in `occurrence-depth-defects`,
`graphitron_occurrence_single_value_path_entry_defect_rule.sql`, raising `SINGLE_VALUE_PATH_TO_MANY`
at severity `error`, category `GRAPHITRON`:

* It reads `graphitron_join_path_fan_out` for the path and recombines no step facts of its own.
* At a root field it reads no path: the field's own read of its table reaches every row, and only what
  picks among them (above) accepts it.
* Whether the written inputs cover an identifying key is stated once, by occurrence and the key's rank
  in `occurrence-orderings`, and read by this rule, by `LOOKUP_KEY_NOT_IDENTIFYING` and by the
  `lookupkey-redundant-on-single-key` lint, whose two copies of the test go (architect, 2026-12-24).
* It reads field occurrences only (`graphitron_occurrence.kind = 'FIELD'`), since a path under an
  argument or input field lowers to an `EXISTS` and holds nothing.
* `graphitron_occurrence_condition` and `graphitron_occurrence_lookup_key` are filled in earlier
  stages than this one (43 and 44 against 50), so the rule can read both. A field's condition has one
  row per table it is applied to, so match its `bound` table to the one each participant's path
  reaches, through `graphitron_occurrence_binding_table`.
* A condition counts only where its method settled, on the step and on the field alike: L19 leaves the
  fan-out row on a key step whose condition settles on no method, and `graphitron_occurrence_condition`
  has a row only where the call pinned one. The field then draws this code beside the one naming the
  method. Keeping it out would take the rule from the path back to the element as written, which no
  relation states at the step. R1274's session has asked Filip whether the store should state that a
  condition was written, so that only the method's finding is drawn. If so, the fan-out row goes from
  such a step and this rule reads it unchanged; the field's `@condition` would need the same fact. The
  plan holds as written until then. One case draws this code alone today: a field's `@condition` whose method
  exists but does not take the field's table, which the store reports nowhere yet (R647). The guidance
  names it.
* It draws one defect at the field however many occurrences or participants meet it (the defect's key
  is the written position, the code and the stage), with the table the first such step arrives at as
  the detail, one detail per distinct table.
* It replaces `ROUTINE_WRITE_PATH_FANS_OUT`, whose arm in
  `graphitron_occurrence_routine_write_entry_defect_rule.sql` asks the same question of one producer.

A second code, `DEFAULT_ORDER_ON_SINGLE_VALUE`, refuses `@defaultOrder` on a field with no
`graphitron_field_many` row, at the directive. It is an arm of
`graphitron_field_target_entry_defect_rule.sql`, since `field-targets` is the first stage holding both
facts. It leaves fields of the mutation type to `DEFAULT_ORDER_ON_MUTATION`. It keeps no list of the
other codes that may fall on the same directive, `ORDERING_ACROSS_PARTICIPANTS` among them: a second
finding there costs less than the skip list. Outside the defect fixtures the tree has one such field,
in `MultiTableOrderingLoweringTest`.

`reference-path-fans-out`, the warning about repeated rows in *lists*, keeps its scope; its javadoc
stops describing the scalar case as an open defect.

The commit is `feat(R1110)!:` with a `BREAKING-CHANGE:` footer naming both codes and the remedies.

## What the author is told

The guidance page leads with the case where the schema is right and the catalog is not:

> A field that holds one row is read along a foreign key that reaches many: the key is followed from
> the table it references back to the table that declares it, and no unique constraint there says at
> most one row matches.
>
> *Next step.* If at most one row can match, declare it: a unique constraint on the key's columns in
> the database, or a synthetic unique key in the jOOQ configuration where the table is a view or
> carries only a unique index. If several can, return a list. If one of the several is meant, say
> which: a view holding only that row, with a unique key and a synthetic foreign key to it, or a
> `condition` method on the path that leaves at most one. A condition counts only where its method takes
> the tables it is applied to.

`DEFAULT_ORDER_ON_SINGLE_VALUE` says that `@defaultOrder` sorts a list and does not choose a row, and
gives the same three remedies.

## User documentation

* `reference.adoc`: a new section, "A field that holds one row", stating the rule with the
  `Store.customer` example, what counts as saying which row, and that a condition is taken at the
  author's word, as a routine's result is: one giving two rows may answer either or fail, depending on
  how the field is read. The boundary "A scalar field over the same
  path is a different defect", which recommends "an ordering or a narrower path", is replaced by a
  link to it.
* `docs/architecture/reference/code-generation-triggers.adoc` says "A single-record routine write whose
  path rides a key reaching several rows with no condition of its own is a defect". It states the rule
  for every field holding one row.
* `defaultOrder.adoc`: constraint for single-valued fields. `routine.adoc`: the write section
  links to the new section (it does not name the retired code). `splitQuery.adoc`: the single-valued example names its key's
  uniqueness.
* Three published examples have the refused shape and change: `Film.filmContent` and
  `Language.dubbedMedia` in `how-to/polymorphic-types.adoc`, and `Language.dubbedFilm` in
  `referenceFor.adoc`. All become lists.
* `how-to/join-with-references.adoc`, the `Category.similar` example: a single-valued field over a
  name-prefix condition, which cannot promise one row. It becomes a list.
* `JoinStep`'s javadoc, "Nothing rejects a fanning hop under a single-value field", states the new
  rule.

## Tests

* `facts/defects/single-value-path-to-many.graphqls`, holding refused and accepted twins: inferred and
  written; object, scalar and `@nodeId`; the many step first and last on the path; an interface's
  inherited path; one participant of a union among to-one others; `@splitQuery`; and, accepted, the
  forward key, a backward key under a unique constraint, a step on a table's own primary key, a
  condition on the many step, a condition on the field, a condition method alone, a child `@routine`,
  `@lookupKey`, `@pivot`, and a list. Refused although a condition is written: one on another step of
  the path; one on the first of two many steps; one on the many step whose method does not settle; one
  on the field whose method does not exist, and one whose method does not take the field's table; one on
  an argument; and one on a scalar field itself.
* `facts/defects/routine-write-path-fans-out.graphqls` moves to the new code, its two
  writes over a key step with a condition included: `rentFilmLatestPayment`, accepted, and
  `rentFilmUnsettledPayment`, whose method does not exist, refused beside that finding.
* `facts/defects/default-order-on-single-value.graphqls`, with a mutation field and a lookup field
  that keep drawing their own codes and not this one.
* A test in the sakila example that fails the build is not needed; the example instead stops carrying
  the shape. These fields have it today, each covered by execution tests that keep their subject over
  a to-one path or a list:
  * `FanAlpha.note` (`GraphQLQueryTest.fanItems_fanningCrossTableHop_oneEntityPerBaseRow` and
    `fanItem_singleFetchOverFanningCrossTableHop_returnsTheRow` assert "one of three notes" and go
    with it). Keep a participant scalar over a *to-one* key in its place: R1253 relies on this
    field's coverage of row gating.
  * `Film.filmContent`, the single-valued interface on one table.
  * `Film.firstMemberViaJunction`, `Film.firstByCondition`, `Category.parentRef`, and the four
    fields over `AddressOccupant` (`firstOccupant` on three carriers, `occupant` on
    `AddressOccupantsRecordPayload`), the single-valued interfaces over several tables.
* The root arm's fallout: `layouts/anchor.graphqls` declares `anchor: [FactAnchor]`, which clears most
  of it at once; the defects document gains a root read with no argument, one filtered on a
  non-identifying column, one by a nullable key argument and one by an input field under a nullable
  argument (refused), and by a non-null key argument, a non-null input field under a non-null argument
  and `@lookupKey` (accepted).
* Fact documents that carry the shape for another reason and need a to-one path or a list:
  `scenarios/field-path-fanout` (`Film.creditOne`), `scenarios/discriminated-service-lift`,
  `scenarios/field-key-row`, `scenarios/path-origin`, `defects/path-inference`,
  `defects/field-target-column`, `defects/service-discriminated-reads`,
  `undecided/field-column-table`, `undecided/node-id-reference-landing`,
  `undecided/write-payload-member`.
* Java tests with the shape in inline SDL: `ReferencePathTerminalTargetTest`,
  `ColumnReferenceFieldPipelineTest`, `GraphitronSchemaBuilderTest`,
  `BatchedDiscriminatedInterfaceChildPipelineTest`, `SameTableInlineChildPipelineTest`,
  `MultiTableChildReferenceForPipelineTest`, `ClassifierAdvisoryFixPipelineTest`,
  `DeliveryFactPinTest`, `HoversTest`. Those reading only the old classifier may be unaffected; the
  first build says which.

## Rulings

Put to Filip with a recommendation in each, and settled as recommended: the first three (Filip,
2026-12-23: "go with your recommendations on all three"), then the fourth (Filip, 2026-12-23: "yes to
both").

1. **The shape is an error at once, with no release that only warns.** Every comparable case already
   fails the build (`SORT_KEY_PATH_TO_MANY`, `LOOKUP_KEY_NOT_IDENTIFYING`, `LIST_ORDER_UNDETERMINED`,
   the routine write). It does break schemas whose answers are right today: a unique index or a view
   without a declared key reads as "many" although the data never is. Those need one declaration each,
   so the hits in the consumer schemas are counted before landing 2 ships. No session here can read
   those schemas, so the count has to come from someone who can.
2. **An authored condition is the author's word that one row is left**, on the path step that reaches
   several, or on the field itself where it returns an object. Ruling (R) said so for a step joined by
   a condition alone; this extends it to a condition beside a key and to the field's own `@condition`.
   Refusing them would leave a "current row of a history" field no spelling short of a view. Opptak's
   `gjeldendeGskVedtak` fields are such fields; which spelling they use has not been checked, and the
   count above shows it.
3. **A field whose condition turns out to match several rows fails**, rather than answering one of them.
   That is R1294, an item of its own: the store's inline reads do not render a conditioned path
   yet (`ProjectionEmitter.pairsOnly`), so the generator being retired still answers those. This item
   documents today's behaviour and does not change it.
4. **A step into a table-valued routine's result has a reason of its own, `ROUTINE`, and a field
   holding one row over it is accepted on the author's word.** The function returns a set and nothing
   declares how many rows: `films_for_actor` returns many and `rent_film` one, under the same kind of
   declaration. It rides no key, so it is not a key reaching several, and matches nothing, so it is
   not a condition. The first half extends ruling (R) and is recorded there as (AH). When the function does
   return several rows, ruling 3 applies.
5. **The rule covers a root field reading a table, and non-null arguments covering an identifying key
   pick the row** (Alf, 2026-12-24). The same bug had been ruled separately for the root, a single
   read with nothing identifying its row (Alf, 2026-12-17: "Jeg er enig i at vi avviser formen med
   unntaket for @condition"), and the two "shouldn't diverge" (Alf, 2026-12-24), so the root is one
   more way of reaching several rows under this code rather than a code of its own. A filter argument
   identifies the row only where the client cannot leave it out ("nullable does not identify", Alf,
   2026-12-24), which keeps the reason filter arguments were left out above, a client omitting one,
   and admits the case it does not reach. Measured before landing: the root arm draws 184 rows in 150
   of the store's fact documents, nearly all filler (`Query.anchor` in the `layouts/anchor.graphqls`
   building block 98 times, `Query.film` 24), one sakila field (`Film.filmContent`, already listed
   under Tests), and is counted on the FS subgraphs with ruling 1's count.

## Retired vocabulary

* `ROUTINE_WRITE_PATH_FANS_OUT`, `GRAPHITRON_ROUTINE_WRITE_PATH_FANS_OUT` and its guidance page:
  now `SINGLE_VALUE_PATH_TO_MANY`.
* Prose saying a single-valued field "picks one row", "reads its first row" or is "a capped subselect"
  over a path that fans out.

## Other solutions we've considered

* **Let `@defaultOrder` choose the row.** The smallest change, since `ProjectionUnitRenderer` already
  places an order before its limit. Rejected: two scalars over one path could state different orders
  and still answer from different rows; "the current one" is usually a predicate and not an order; and
  a directive that sorts a list would mean something else on a field without one. The manual already
  sends the same question on sort keys to a view or a computed column.
* **Add a fixed order, such as the primary key.** The answer stops moving and stays unchosen: the
  field would steadily return the oldest customer, which is harder to notice. The reader for
  interfaces over several tables does this today.
* **Extend the `reference-path-fans-out` warning to single-valued fields.** A warning fits a list with
  repeated rows, whose answer can still be read. Here the answer is wrong.
* **Accept a path that fans out and closes again on one row**, as two composite keys can. Proving it
  needs a dependency analysis the store does not have. Refused with the rest; the consumer counts say
  whether anyone writes one.
* **Fix each reader.** Five readers, most of them being retired, and it still needs an answer to which
  row was meant.

## Reviewer findings

### Round 1 (session_01FY5UvujwutqhVYsR28hz9y, 2026-12-23): request revisions

Question 1 (viability) fails on one point; question 2 passes, and everything else in the plan is ready.

**What landing 1 must deliver is written only here, not in the item that delivers it.** Landing 2 reads
a path-grain relation naming the first step that rides a key reaching several rows *with no condition of
its own*. It also needs `ROUTINE` as a fourth step reason, and it needs the routine write over a key step
that carries a condition to become accepted. This item waits for L19 to deliver all of that and writes no
copy. But the two places L19 is specified do not include it:

* R1228's L19 (`roadmap/emitters-read-the-store.md`) gives three reasons. It names one fact, whether a
  path reaches at most one row per departing row, read by the routine write, by
  `LiftQuery.Row.slotted` and, as "its third reader", by L3's source lifts. It does not mention this
  item, `ROUTINE`, or the first unconditioned step.
* R1274's ruling (R) and landing 7i (`roadmap/joined-table-interfaces-from-the-store.md`) also give
  three reasons. They say the path-level relation "states both answers its readers ask", meaning the
  routine write and the lift, and that `ROUTINE_WRITE_PATH_FANS_OUT` "fires only on a step over a key
  reaching several rows". That wording does not say the key-with-condition write becomes accepted.

Commit `dd256e0` says the `ROUTINE` reason "is L19's to write, in R1274", but that commit changed
neither item. `graphitron_join_path_fan_out` appears nowhere in the tree except this file. A session
implementing L19 from its own item would build a relation that landing 2 cannot read, so the outcome
here depends on an agreement no other session can see. `depends-on: []` hides the wait as well.

What would satisfy it:

1. L19's own text (R1274's 7i or ruling (R), and R1228's L19 node, or one of them pointing to the
   other) states the three things above: the relation and its key, `ROUTINE` as the fourth reason,
   and the routine write's change. It should also name this item as a reader. These are edits to
   R1274's and R1228's bodies, made by or agreed with their owners. This finding does not ask for any
   change to this plan's body.

   > **Response (session_01FY5UvuuBYAwVAkHDpDFsrL, 2026-12-23):** Met at `c68e1ab` and `973e9dc`, by
   > R1274's session. R1228's L19 node states the relation, `ROUTINE` and the routine write's change, and
   > names `SINGLE_VALUE_PATH_TO_MANY` as a reader; R1274's 7i points to it and ruling (AH) records
   > `ROUTINE`. The relation's key is in its DDL.
2. This item's `depends-on` names `joined-table-interfaces-from-the-store`, so the roadmap shows that
   landing 2 waits.

   > **Response (2026-12-23):** Done at `991037e`, and dropped again now that L19 is on trunk: the field
   > records only what blocks today, and nothing else in R1274 does.

Verdict: stays in Spec. Once both are on trunk, the next pass needs to check only those two points.

> **Also changed in the plan body (session_01FY5UvuuBYAwVAkHDpDFsrL, 2026-12-23)**, from L19 as
> it landed and an architect consultation on this revision. No ruling and no accepted
> or refused shape changes, except where a condition's method does not settle, which the plan had not
> said.
>
> * Landing 1 names the one relation landing 2 reads and leaves the rest to L19's node.
> * A condition whose method does not settle does not count, and the field draws both findings
>   (§ Implementation, 2). In one case it draws only this one, for want of a code that is R647's; the
>   guidance gets a sentence for it, and § Tests the cases.
> * The table of readers and the `reference.adoc` draft say where a read fails instead of answering one
>   of several.
