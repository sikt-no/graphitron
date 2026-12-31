# Roadmap staleness audit: 2026-12-31

A point-in-time review of every active roadmap item under [`roadmap/`](../) against the **current**
state of the codebase on `claude/graphitron-rewrite` (HEAD `3d90dda`, committed 2026-12-31 02:06 UTC,
audited 2026-12-31). The goal is to find items whose premise no longer holds: work already shipped,
constructs renamed or removed, dependencies that have since landed or been discarded, or specs grown
stale enough to mislead an implementer. Every flagged item carries a recommended action and the reason
for it.

This file is an analysis artifact, not a roadmap item: it lives in a subdirectory so the roadmap-tool
(which scans `roadmap/*.md` non-recursively and requires `id:` front-matter on each) ignores it, and it
is Markdown so the `check-adoc-tables` build step (which scans `.adoc` only) leaves it alone.

This audit supersedes the `2026-12-30` staleness audit, which has been renamed into this file; only the
latest **staleness** audit is retained. The other files in this directory are provenance (spikes,
censuses, measurements, lineage notes) that shipped and active items cite by path; they are not staleness
audits and are left in place.

**What to do first**

1. **Settle who refuses a single field over a path that reaches several rows** (R1110, §C.10). R1110 is In
   Progress on it, and R1228 still holds an open node for the same refusal with a stricter rule, without
   naming R1110. Nobody has built either yet.
2. **Discard the thirty-eight rows of §A marked "Ready to discard".** Each needs a changelog line and a
   file deletion, and nothing else; one roadmap commit can take them all. Two are new: R567 and R304.
3. **Write the changelog lines R1228 and R876 owe** (§D). Three more breaking commits landed without one.
   The one to write first is `28f33cf`: cursors already issued by a root connection over several tables stop
   working, and no build error says so.
4. **Send R555, R730 and R1168 back to Spec** (§B.3, §C.5). They are Ready, and a session that picks one
   up as written will plan against code that is gone.
5. **Review R1113 and R534**, In Review for 42 and 38 days. R1167 has waited 8.
6. **Keep R24 after all** (§B.3). The R1228 node it was to be discarded into is done and left both of its
   cases out.

**Baseline and method.** The prior audit measured trunk at `b2fe51d` (`next-id: R1309`, 381 items). This
audit measures at `3d90dda` (`next-id: R1311`, **382** items): a window of one day and **86 commits
besides the prior audit's own**. Then:

1. Read all 86 commit messages and every roadmap edit they made, R1228's own review of its nodes included.
2. Compared the names that left the source tree in the window with every active item. Eighteen items besides
   R1228 cite one; each was read at the cite.
3. Searched the active items for the subjects of the window's new refusals, features and rulings, and read
   the bodies of the items that matched beside the code that now answers them.
4. Checked every table row against the board (id and status), every commit hash the window's roadmap edits
   cite against full history, and the one item that reached Done against the reviewer rule. It was signed off
   by a session that had not implemented it.
5. Skimmed the opening of the 92 items the prior audit did not name, and checked the names they cite. One is
   now flagged, R1111 (§C.11); the other missing names are proposals, other products' names or history.

Nothing was run for this audit: the new rows rest on reading the code, the fact documents and the commits.
The carried rows the window did not touch were not re-read in full; apart from the checks above they rest on
the prior audits' evidence.

## What changed since the 2026-12-30 audit

- **One item was finished:** R466 (Graphitron builds on jOOQ 3.21.10), with its changelog line. **None was
  discarded**, so none of the thirty-six rows called ready was taken. **Two were filed:** R1309 (an unchanged
  `generate` does not start over), Ready the same day, and R1310 (an agent captures any Maven project), in
  Spec with two review findings to answer.
- **Three items moved:** R1302 to In Review, R267 and R1303 to Spec. R776 stayed in Spec but was rewritten
  against today's store readers.
- **Two flags are cleared by those edits:** R776 leaves §B.3 and R267 leaves §C.8.
- **Every read over a union or interface on several tables is the store's**, roots and connections included, in
  Graphitron 9.4's order and with its cursor (`61a5c3b`, `28f33cf`, `e45f50c`).
  `MultiTablePolymorphicEmitter` is deleted.
- **Child lookups are the store's** (`603b9f6`), and a lookup key that does not identify one row is refused
  (`cd674a4`). That finishes R567.
- **A field read off what its parent holds is moving to the store** (`51daf1b`, `d003406`, `689c73d`), with a
  new refusal where the member's type does not fit (`e75f52b`). That finishes R304 and most of R537 and R1172.
- **A list of node ids is taken into a `Set`, an array or a `Collection`** (`8ff9a92`, `ab83e68`).
- **R1228 reviewed its own nodes** (`e31043d`) and names four pieces of work as its critical path. An item
  waiting on the walk's removal can be read against that list.

**Flag totals.** About **240 flagged items: 46 in §A (R901 included), about 100 in §B and about 98 in §C**, plus
the board-level notes in §D.

## Standing headline: about 40 Backlog and Spec items still plan against relations that no longer exist

R876 (`derived-read-cost-is-a-shape-problem`, In Progress) rebuilt the fact store and in doing so removed
most of the vocabulary the items filed between August and November were written in. Its emitter half is
now R1228 (`emitters-read-the-store`). What a reader of an older item needs to know:

- **Gone:** every `intent_` relation (the last five in `0150330`); the materialization register
  (`meta_materialize`, `MaterializeDependencies`, `MaterializeRegistryGateTest`); `CompletionData`;
  `@sourceRow` and its lifters; `@globalData`; the `$source` field sigil; the `*ShadowTest` classes; the
  `sdl` and derivation gatherers with `SdlFactCapture`, `FactSink`, `FactWrites`, `GraphitronFactCapture`
  and `DerivationStratum`; the walk's whole `@service` path.
- **Changed form:** a stage's rule is a file, not a schema view, and holds no common table expression. No
  relation carries `touched_at`: a stage stages its rows, prunes its own slice and merges what differs.
- **Moved to the store:** every `@service` fetcher, every condition class, the root reads, INSERT, DELETE
  and UPDATE, child connections, child lists, a write payload's fields, fanned reads and, since the
  2026-12-29 window, every re-read after a write or a service. The walk's own write code is deleted. Since
  2026-12-30 also every single child, inline pivots, and lists and single records over several tables; since
  2026-12-31 connections and roots over several tables, child lookups, and most fields read off an object or a
  record the parent holds.
- **The walk is no longer invested in** (`1d995ad`, with Alf's agreement), and R1228's stated goal is now
  that it dissolves (Alf, 2026-12-28). An item that improves the classifier needs a reason to land before that.
- **R1163 is Done**: the strata account is the gatherers' capture and anchor phases.

The default for the affected items (§B.2) is a re-spec against the `graphitron_` family. By now the better
first question is whether the store already does the job: of the twenty-four carried rows checked on
2026-12-24 and 2026-12-25, seventeen turned out to be delivered.

## Status snapshot (382 items)

[`roadmap/README.md`](../README.md) is the roll-up. By `status:` front-matter: Backlog 323, Spec 32,
Ready 12, In Progress 10, In Review 4, Done 1 (the Done one is a tombstone, §D).

- **In Progress (ten):** **R1228** (`emitters-read-the-store`), **R876** (`derived-read-cost-is-a-shape-problem`; two
  passages still behind its December commits, §B.3), **R1232**
  (`construct-builds-a-type-from-the-current-context`), **R1110**
  (`single-field-over-to-many-path-returns-arbitrary-row`; its refusal is now planned twice, §C.10), R1131 (`clean-build-under-five-minutes`), R1107
  (`fk-ambiguity-resolved-by-node-key-columns`; see below), R454 (`routine-write-result-shapes`; §C.5),
  R1119 (`signed-reference-entities-across-subgraphs`; §C.5), R1160 (`tests-read-shared-fact-stores`; no
  commit again, §C.5) and R1235 (`fact-model-page-explains-the-store`).
- **In Review (four):** **R1302** (`transaction-properties-are-honoured-or-refused`), since 2026-12-31, clean.
  **R1167** (`error-dispatch-matches-graphitron-9`), since 2026-12-23, waiting for a
  session other than its implementers' (8 days; two stale cites, §C.10). **R1113** (`transactional-outbox-directive`), since `fcbceef1b` on
  2026-11-19, **42 days with no review commit**. Its handover describes code five later items rewrote
  (§C.5). Its reviewer should judge the delivery as R1249, R1256,
  R1263, R1266 and R1129 left it. **R534** (`record-key-decode-null-write-erasure`), since `e140bfa` on
  2026-11-23, **38 days** (§C.5).
- **Spec (32):** R466 left it for Done; R267, R1303 and R1310 entered. None of the three is flagged. R1310's
  second reviewer round waits on two answers in its plan, and it rests on R776, which has a question open for
  Alf or Filip.
- **Ready (12):** R427, R555, R684, R730, R838, R1137, R1168, R1184, R1206, R1217, R1251 and R1309. **R1309 is
  the only one that can be picked up as written today**; the other eleven carry flags (§B.3, §C.5). R555, R730 and R1168 should go back to Spec. R1137 needs its plan read against Alf's
  2026-12-01 ruling on a second defect for one mistake first. **R838** needs only a count corrected and is
  the quickest to make ready in fact.
- **R1107's direction note (carried):** its plan is an interim fix inside the walk's
  `resolveFkJoinPath`, and `1d995ad` records the walk's classifier as no longer invested in. The
  implementer should land the rule where the store infers the hop (`graphitron_join_path_step_rule`),
  or say in the item why the walk fix is worth landing before R1228's node deletes it. One of the three
  walk arms its plan edits, `BuildContext.resolveRecordFkTargetColumns`, was deleted by R876's `9b001f9`
  as unreachable (2026-12-16); strike it.

## A. Obsolete: should leave the active roadmap

"Ready to discard" means the evidence is complete and only the changelog line is owed. The first two rows
are new in this audit. "Checked" means the item's own case was run, on 2026-12-24 where no other date is given.

| Item | Status | Why obsolete | Recommended action |
|---|---|---|---|
| **R567** lookup-unrealized-co-members | Backlog | **New here, from §B.3: the last case is gone.** It lists lookups below the root whose order, page or single row was dropped or failed inside the generator. The method that failed, `LauncherCommands.batchedLookupRow`, was deleted when child lookups moved to the store (`603b9f6`). A single value looked up with `@splitQuery` is refused as `LOOKUP_SINGLE_SPLIT_UNSUPPORTED`, pinned in `defects/lookup-single-split-unsupported`. An order is `ORDER_ON_LOOKUP`, a page `LOOKUP_KEY_ON_CONNECTION`. | **Ready to discard**, recording `c7cce25`, `ce62359`, `2459067` and `603b9f6`. Loading the single value is a new feature request if anyone wants it. |
| **R304** reify-error-payload-accessor-fetcher | Backlog | **New here, from §C.4: its subject is gone.** It wants the errors field on the `PayloadAccessor` route read by a generated method and not by graphql-java's `PropertyDataFetcher`. That route is in no source any more, and an outcome's errors field has a generated method (`FetcherEmitter`). The fields of `@error` types got theirs in `689c73d`. Read, not run. | **Ready to discard**, recording `689c73d`. An errors list on a type no producer catches into goes with R1228's node "A field read off what its parent holds is emitted from the store". |
| **R1012** single-polymorphic-child-queries-per-row | Backlog | **Delivered.** It wants a single field over a union or interface on several tables to batch as its list form does. `e07513b` loads both from the store: one `UNION ALL` for a batch of parents, then one lookup per type. The walk's per-parent read is deleted, and its other example, `Film.filmContent`, moved with `bdf35e1`. Its fields (`firstMemberViaJunction`, `firstByCondition`) are run by `MultiTablePolymorphicJoinedCorrelationExecutionTest`. | **Ready to discard**, recording `e07513b` and `5d05444`. The line should say that a parent reaching rows of two types now fails, as in 9.4, where the first row was answered. |
| **R288** inline-interface-and-tablemethod-children | Backlog | **Delivered.** A child over a `@discriminate` interface on one table ran one query per parent. `bdf35e1` loads the single form by key for the whole batch and deletes `buildTableInterfaceFieldFetcher`; the lists moved earlier (`38b5eba`). It is the keyed batch the item accepts where it does not inline. | **Ready to discard**, recording `38b5eba` and `bdf35e1`. |
| **R76** participant-fieldsjoin-helpers | Backlog | **From §B.1: both methods it would refactor are deleted**, the root one by `2e5331d` and the child one by `bdf35e1`. What still builds its joins the old way is walk code R1228 removes. | **Ready to discard**, recording those two commits. |
| **R627** routine-arg-leaf-cardinality-gate | Backlog | **From §B.3: the open half is closed.** A list bound to a routine's single-value parameter was accepted on a child field and failed at request time. `910d64d` refuses it as `PARAMETER_MISMATCH`, as a root field already was; `defects/child-routine-inline-filter` holds the item's own case (`oneFromList`). | **Ready to discard**, recording `910d64d`. |
| **R1179** inline-routine-child-read-surface-crashes | Backlog | **From §B.3: neither half crashes any more.** It asks for a located error or generated code. A filter, a `@condition` or a `first` on a `@routine` child read inside its parent's query is `ROUTINE_INLINE_FILTER_UNSUPPORTED` (`910d64d`), pinned with the item's own schema and told to use `@splitQuery`. The `@orderBy` half is `ORDER_CHOICE_ON_INLINE_LIST`. | **Ready to discard**, recording `910d64d`. Rendering the filter is a new feature, and R1228's node "An inline child whose path steps by a routine is emitted from the store" is its place. |
| **R1022** multitable-condition-bean-parameter | Backlog | **Delivered.** It wants a `@condition` parameter typed as a record or bean to work on a field returning an interface or union. `d3f0ab1` does that, with the evidence the item asked for: `occupantsByNameRecord`, `occupantsByNameRecords` and `occupantsByNameRecordSet` in the example, run by `MultiTableFilterExecutionTest` over a union, and the limit removed from `condition.adoc`. | **Ready to discard**, recording `d3f0ab1`. R1228's node for children over several tables already says the support must follow when the store takes that read. |
| **R257** updaterows-walker-sdl-substrate | Backlog | **Its subject is deleted.** It would make `UpdateRowsWalker` read the schema directly, so that two copies of the UPDATE rules become one. `2b5866b` deleted that class with the rest of the walk's write path; the store states the rules once. | **Ready to discard**, recording `9f16248` and `2b5866b`. |
| **R829** payload-update-straddle-execution-coverage | Backlog | **The code it wants tested is deleted.** It asks for a fixture reaching the agreement check in two UPDATE methods of `TypeFetcherGenerator` that only payload fields used. Both went with `2b5866b`. One emitter now renders every UPDATE, and its agreement check runs in `DmlBulkMutationsExecutionTest` and `UpdateEmitterExecutionTest`, for fields returning the table directly. | **Ready to discard**, recording `9f16248` and `2b5866b`. A payload field over such an input is still never run; one sakila field would add it, but the separate code that made it a risk is gone. |
| **R565** unclassified-input-arg-cascade-diagnostic | Backlog | **The false error is gone.** It wants a rejected input type not to draw a second, untrue error, "`@mutation` fields take exactly one input-object argument". `2b5866b` deleted `resolveDmlWalkerInputArg`, which produced it, and no code holds that message now. Read, not run. | **Ready to discard**, recording `2b5866b`. |
| **R725** carrier-recognizer-conflates-three-scan-verdicts | Backlog | **From §C.1.** It wants one lookup to say which of three payload scans admitted a type. The write scan went with `2b5866b`, and both readers it was written for are gone: the orphan `@service` message in November, and `MutationInputResolver.validateReturnType` now. One double lookup is left, in `FieldBuilder`'s record arm, and it goes with the walk. | **Discard**, recording `2b5866b` and naming R1228. |
| **R1176** edge-item-type-forward-reference | Backlog | It says a schema fails to capture when a connection's item type is declared in a file read later. **Checked 2026-12-28** with the case it describes, a pulled-in `Film.languages: [Language] @asConnection` and `Language` declared in the document's own file: captured whole, and `graphitron_edge` holds the edge with `Language` as its item. The edges are now written by a macro-expansion rule, `graphitron_edge_rule.sql`. | **Ready to discard**, recording `380b4ea`, which put the rule in its stage. Keeping the two-file case as a scenario would pin it. |
| **R1305** a-capture-skips-stages-with-no-input | Backlog | **It says so itself.** Its spike worked and saved 0 to 6% of the build steps measured, for a mechanism whose misreading would silently drop facts. | **Discard once Alf or Filip agrees**; the item leaves that to them. Keep the numbers in the changelog line, and move its last finding (18 s for `generate` over a small schema, most of it before the schema matters) to R1131. |
| **R517** tenant-fanout-argument-narrowing | Backlog | It wants an argument naming tenants to shrink a fan-out instead of querying every tenant. R1019 (Done, `20e11d5`) does that for any optional argument naming the tenant, a list of node ids included, and `tenantFanOut.adoc` answers its open questions on absent arguments and unseen tenants. Read in the manual and the sakila schema (`filmsNarrowableByIds`); a plain `[Int!]` tenant column was not run. | **Discard, recording `20e11d5`**, after one execution case for a plain list column. A required argument stays refused, on purpose. |
| **R85** helper-emission-non-fetcher-hosts | Backlog | A `@condition(contextArguments:)` generated a class calling a helper it did not declare, so the output did not compile. The root half was already delivered. **Checked 2026-12-25** for the inline half: a child list without `@splitQuery`, filtered by a condition on `userId`, was added to the example's `Store`. It generates, calls `StoreConditions`, and compiles. | **Ready to discard**, recording `f34cef0` and `aa923ad`. Keeping an inline twin of `Store.customersSeenByUser` in the example would hold it. |
| **R411** reject-wire-coercion-nonservice-sites | Backlog | It wants a wrongly typed value refused at two sites. **Checked 2026-12-25:** an `Int` input field whose `@condition` method takes a `String` is `PARAMETER_MISMATCH`. The other site cannot arise: an `@externalField` method may take exactly one jOOQ table (`CODE_REFERENCE_METHOD_UNFIT`), so no argument reaches one. | **Ready to discard**, recording those two codes. Adding the input-field case to `defects/condition-parameter-shape` would pin it. |
| **R419** list-nodeid-reference-insert-rejection | Backlog | **It corrects an earlier note.** It wants a list of node ids on an INSERT input refused by the build. **Checked 2026-12-25** through the real build with `[ID!]! @nodeId @reference` on an INSERT input: refused at the field as `BUILD_NODE_ID_LIST_UNSUPPORTED`, with a message saying what to write instead. The 2026-12-23 note that nothing refuses it was wrong. | **Ready to discard**, recording `601d832d7`. R420 stays as the feature request (§B.3). |
| **R862** preserve-enum-extraction-through-condition-rewrap | Backlog | The defect was fixed long ago; what is left is a test that an enum reaches an input field's own `@condition` as the enum. **Checked 2026-12-25:** the store states `ENUM_VALUE_OF` there, the same fact the emitter reads for an argument, and `EnumListConditionEmitterTest` (`ad8b30a`) compiles and runs what the emitter makes of it for lists and bean members. | **Ready to discard**, recording `ad8b30a`. Add the input-field case to `scenarios/binding-enum-extraction` in the same commit; it is one field and one row. |
| **R929** store-reads-no-referencefor-step | Backlog | It says no store relation reads a `@referenceFor` path on a node id filter. **Checked 2026-12-25:** `@nodeId` with `@referenceFor(type: "Actor", ...)` stores both written steps, `actor` to `film_actor` to `film`, in `graphitron_join_path_step`, which is keyed by the participant's type as the item says it must be. | **Ready to discard**, recording `3f4e7ee4e` and `8c5f6cb1a`. |
| **R718** column-scope-admits-the-chain-terminus | Backlog | Three reads that a field following a routine fell through; every relation it names is gone. **Checked 2026-12-25:** `@routine` then `@reference` onto `film`, at a root and on `Actor`, steps through the routine to `film`, and a `@defaultOrder` on `title` draws nothing. The third read, a payload field whose type has no `@table`, is now refused (`WRITE_RESULT_HOLDS_ONLY_KEYS`). | **Ready to discard**, recording `3f4e7ee4e`. If a routine write should bind a type without `@table`, that is a new feature request. |
| **R273** bare-scalar-id-arm-modernisation | Backlog | All that was left was a test compiling the decode helper that throws. **Confirmed 2026-12-25:** `GraphQLQueryTest.filmsByNodeIdArg_malformedIds_surfacesClientErrorNotBaseline` and two cases in `CompositeKeyLookupQueryTest` run it through arguments and check its message. | **Ready to discard**, naming those tests. |
| **R1293** generator-reads-root-types-from-the-schema | Backlog | **Delivered the day after it was filed.** It wants the generator to ask what the schema binds as its roots, not whether a type is named `Query`. `b6998d9` did that in `TypeBuilder`, `FieldBuilder` and `RecordBindingResolver`, `7aec586` in `GraphitronSchemaClassGenerator`, and R1285 in `TableTypes`. No generator class spells a root name any more; the one place that does is the schema specification's own default. `ServedSchemaTest` pins a renamed root. | **Ready to discard**, recording `b6998d9` and `7aec586`. |
| **R1092** input-field-condition-drops-implicit-predicate | Backlog | An input field's `@condition` without an override dropped the field's own column predicate. **Checked:** the store takes such a field both as a comparison and by its condition, and the generated `QueryConditions.filmsByPlainInputCondition` applies `FILM_ID.eq(...)` and the method. The test it cites was deleted this window (`20726bf`). | **Ready to discard**, recording `f34cef0`. It is a changed answer that never got a changelog line, so the line should say so. |
| **R1139** field-condition-override-over-unbound-argument | Backlog | An argument naming no column is refused although the field's overriding condition reads it. **Checked** with the combination earlier audits left open, a `@splitQuery` field with a condition path: the argument is taken as a parameter and nothing is refused. | **Ready to discard**, recording `9134c3673`, `95259039f` and `540f078`. Name R1205 as the `@nodeId` case that remains. |
| **R236** validator-reference-candidate-hint-terminal-table | Backlog | The "did you mean" list for a filter field with a `@reference` path named columns of the wrong table. **Checked:** a misspelt field over `film_language_id_fkey` now suggests `name, language_id, last_update`, the columns of `language`. | **Ready to discard**, recording the stored hint (`33d0bcf`). |
| **R1175** rewritten-file-duplicates-directive-application | Backlog | A directive written once was stored twice after a file was rewritten. **Checked** with its own reproduction, `defects/defect-sweep`: the final reading holds one `@table` on `Language`. | **Ready to discard**, recording `24fcd52` and `97ad6b2`. `GraphQLAnchorTest` can then run its count check over every document. |
| **R852** field-walk-declared-target-condition-rung | Backlog | A path ending in a bare condition with a wildcard-typed method did not reach the field's declared table. **Checked** with its own example, `Customer.addressByCondition`: the stored path steps to `address`. | **Ready to discard**, recording `3f4e7ee4e`, which keys a path by its target type. |
| **R902** node-default-key-columns-are-a-grain | Backlog | It asks for a node's default key columns to be stored instead of worked out on each read. `graphitron_node_keycolumn` stores them, with `CATALOG_PRIMARY_KEY` as one of three origins. | **Ready to discard**, recording `4ca9aaedb`. |
| **R820** graphql-field-named-type-index | Backlog | It asks for an index on the type a field returns. `graphitron_field_named_type_ix` is that index, on the relation the rules now read; the relations it measured are gone. | **Ready to discard**, recording `21a2d9df9`. |
| **R703** list-valued-bean-member-unchecked-cast | Backlog | A generated list member emitted an unchecked cast that fails a build under `-Werror`. The emitter it names is gone, and its successor (`BuildEmitter.helper`) marks each helper method `@SuppressWarnings("unchecked")`. Read in the code, not compiled. Still so after `c85abd2` moved the conversion into `ArgumentConversion`: the helper keeps the annotation. | **Ready to discard**, recording `1b1ac07`. |
| **R1191** float-argument-on-numeric-column-cast | Backlog | A `Float` argument on a `NUMERIC` column was cast to `BigDecimal` and failed. The generated `filmsCondition` now converts it through `ColumnValues.fromWire`, the fix the item proposes. Read in the generated code; no test passes a value yet. | **Ready to discard**, recording `f34cef0`, in a commit that also drops the `@skip` in `RequestNumberBoundsTest`. That is the proof still missing. |
| **R778** screaming-snake-transform-single-spelling | Backlog | It counts four copies of one name transform. One is left, `GeneratedUnits.screamingSnake`; the last duplicate went with `ErrorMappingsClassGenerator` (`1d1d604`). | **Ready to discard**, recording `1d1d604`. |
| **R568** javadoc-gate-incremental-skip | Backlog | It says the `{@link}` gate skips a changed file on a warm build. The gate moved into javac (`1a4c16923`). **Checked 2026-12-23:** a dangling link planted in `graphitron-jakarta-rest` on a warm `target/` fails the next compile with "reference not found". | **Ready to discard**, recording `1a4c16923`. |
| **R783** bare-default-order-npe | Backlog | A `@defaultOrder` with no arguments crashes the generator. **Checked 2026-12-23:** capturing the bare form stores `ORDER_SURFACES`, whose page tells the author what to write, and the build refuses a schema with a stored error before the walk reads it. The walk's `OrderByResolver` still throws when called on its own, as only a test does. | **Ready to discard**, recording `cfb221906`. Add the bare form to `defects/ordering-refusals`, which pins only the two-surface case. |
| **R869** multitable-arg-condition-rejection-dropped | Backlog | An unresolvable argument `@condition` on a multitable field was dropped silently. **Checked 2026-12-23** with the item's own union: the walk no longer drops it, it stops with "which the store refuses as CODE_REFERENCE_METHOD_NOT_FOUND before the walk reads it". | **Ready to discard**, recording `60ee3f40c`. |
| **R821** payload-update-within-set-agreement | Backlog | Two payload-returning UPDATE arms let one input silently overwrite another in the same column. UPDATE has been emitted from the store since `9f16248`; `UpdateQuery` reads every column bound more than once as `AGREE` whatever the return shape, and a disagreement reaches the client as "Conflicting values supplied for ...". The two methods it names were deleted on 2026-12-28 (`2b5866b`). | **Ready to discard**, recording `9f16248` and `2b5866b`. |
| **R892** generated-body-code-string-pins-in-single-record-payload-test | Backlog | It wants code-string assertions on a generated fetcher body removed from `SingleRecordPayloadPipelineTest`. `9f16248` removed them with the walk's UPDATE; neither `transactionResult(` nor `indexOf` is in the file. | **Ready to discard**, recording `9f16248`. |
| **R1261** faceted-count-test-isolated-from-dml-inserts | Backlog | `3f1586e` (2026-12-16, Alf's ruling) made every sakila writer run in a transaction that is never committed, so another class cannot see its rows. `4193bf1` made the readers robust as well. | **Ready to discard**, recording `3f1586e`. |
| **R833** execution-tier-cross-class-state | Backlog | It asks which isolation the tier wants, listing "a transaction per test rolled back at the end" first. That is what `3f1586e` built. | **Ready to discard**, recording `3f1586e`. |
| **R1227** titletitlecase-test-races-concurrent-film-writes | Backlog | The race is a film another class commits and removes between two reads. No sakila test commits films to the shared database since `3f1586e`. | **Ready to discard**, recording `3f1586e`. |
| **R1121** execution-tests-assert-only-what-they-control | Backlog | Its named test, `filmsConnection_emptyBeforeCursor_returnsLastPage`, now reads the seeded films by id, its writers no longer commit, and the "one database per class" item it argues with (R863) is Done. What is left is its rule, that a test asserts only what it controls. | **Discard**, recording `3f1586e` and `4193bf1`, after checking that `testing.adoc` states the rule. |
| **R790** sakila-example-suite-green-against-foreign-rows | Backlog | **Half open.** It wants adversarial rows seeded during the run to catch readers of rows they did not write. No writer commits such rows now, except three classes writing `secure_note`, which row-level security hides. What is unguarded is the new rule: nothing this audit found fails a test that commits. | **Re-spec to one guard test** (a sakila test writes through `SakilaDatabase.rolledBackDsl()` or its own seeded database, beside `SakilaDatabaseGuardTest`), or discard. |
| **R559** tenant-connections-recompile-edge | Backlog | The missing edge is there: `PlanCompileGraph.addBlanketEdges` declares every fetchers unit's edge to `OwnedConnections`. Only the second half, a tenanted fixture in the compile oracle, is undone. | **Discard**, or keep as that one fixture. |
| **R830** meta-relation-reference-inlined-key-projection | Backlog | **Carried.** Costs and names `meta_materialize` / `meta_materialize_dependency` / `MaterializeDependencies`, all gone; `meta_relation_reference` itself still stands as a view. | **Re-measure `meta_relation_reference` on the current store; discard if the 153 ms figure does not reproduce**, else re-spec without the register vocabulary. |
| **R901** trailing-segments-is-a-boolean | Done | Structural: see §D. | **Finish the Done transition**: record the changelog entry and delete the file (or hold deliberately and say why). |

R520 (`table-on-input-removal-housekeeping`) stays a coherent deliberately-deferred docs tail. Several
§B rows also recommend a plain discard (R509, R193, R758, R861, R872, R924, R963, R1033 and
others); they stay in §B because their history is there, and can go in the same commit as this table.

**Mentions of discarded items left in active bodies**, one line each: R899 in
`build-wall-clock-guardrail` (R733), R282 in `lsp-reference-path-authoring` (R381), and R209 in
`rejection-string-carrier-widening` (R66).

## B. Outdated: needs re-spec (premise or targets materially changed)

### B.1 Long-carried flags (still true; recommended actions unchanged)

| Item | Status | What changed | Recommended action |
|---|---|---|---|
| **R762** census-stores-members-it-reads-by-name | Backlog | Still cites `intent_class_assignable`, `intent_type_backing(_seed)`, `jvm_declared_type_ref`: gone or reshaped by R876. **Sharpened this window:** its finding that `jvm_class_supertype` "is written every capture and read by nothing", and its open question "whether `jvm_class_supertype` is captured at all", are both overtaken: that relation is `grep`=0, and `6f772af` captures a class's declared supertypes afresh as `code_class_declared_supertype`, at a new grain, with a reader (the graph-classes stage deciding `code_graph_class.is_jooq_record`). **Sharpened 2026-11-25:** the item's thesis, members read for a class whose name is already written rather than for every class, now has a ruling and a Ready instance. Alf ruled that another corpus may decide which things a capture reads, never what a row says (`f68eef2`, `fact-model.adoc`), and that members stay source-keyed in the `code_` family with only their population following the schema; R1206 (Ready) applies that to declared jars, measuring the blanket alternative at 62% more store on opptak. In the other direction, R454's `0bc0c08` widened member reading to the generated jOOQ catalog wherever it sits (`code_method` on opptak from 4,081 to 16,821 rows), because a holder method is a fact a rule reads. The item's last measurements are from 2026-09-08. **2026-12-04:** its proposed writer exclusion list ("FactSink, StoreRefresh, CatalogFactCapture") names `FactSink`, deleted by `2749d1a`. **2026-12-07:** its list of writers to exclude names `CatalogFactCapture` (deleted `d2a2e4d`) and `FactSink` (`2749d1a`). | **Re-spec against the current `code_` and `graphitron_` families as a widening of R1206's demand step** (from declared jars to reactor classes, under the `f68eef2` ruling), striking the supertype section and re-measuring the store's size after `0bc0c08`; or **discard** if R876's owners rule that reactor members stay read whole, since every directive arm and completion enumerates them. |
| **R193** service-param-classification-sealed-hierarchy | Backlog | **R649 shipped it**; `looksLikeSourcesShape`, `UnresolvedParam` `grep`=0. **Sharpened this window:** the residue check the earlier audits asked for is moot, since `a5b3134` deleted the walk's whole service parameter classification (`decodeServiceMethod`, `DecodedParam`, `ParamRole`, `ClaimedParams`, `dtoSourcesRejectionReason`, `unambiguousReachablePath`); a service's parameters are rows of `graphitron_occurrence_call_parameter`. Thirteenth audit overdue. | **Discard, recording R649 and `a5b3134`.** No residue check is needed any more. |
| **R213** input-field-rejection-attribution | Backlog | R585 + R589 shipped the attribution split; `TableInputType` `grep`=0. Overdue. | **Close as subsumed** after a residue check. |
| **R72** slim-servicecatalog-to-lookup | Backlog | Premise dissolved by R649; `BatchKeyLifterDirectiveResolver` also gone. **Sharpened this window:** the largest of the three resolver-sized routines it wants moved out, `reflectServiceMethod` (~170 lines), is gone, as is `ServiceDirectiveResolver`, the other half of the duplicated message it quotes (`a5b3134`, `93f8329`). `ServiceCatalog` is still 1,755 lines, holding `reflectTableMethod`, `reflectExternalField` and the condition reflection, and the condition flip will take more of it. **2026-11-24:** the condition flip landed (`f34cef0`) as a flip of emission only; `ServiceCatalog` is unchanged at 1,755 lines and its condition reflection is still read by the walk's `ConditionResolver`. **2026-12-29:** the class is down to 1,322 lines; `873951c` and `de160ac` took two of its refusals. **2026-12-30:** 1,296 lines after `bde79be`. | **Hold until the walk's condition classification goes (the flip did not take it), then re-derive**: if what is left is a lookup plus `@tableMethod`, discard; otherwise re-spec against that remainder with no `ServiceCatalog.java:NNN` cites. |
| **R66** rejection-string-carrier-widening | Backlog | Phase A2 delivered by R585; A1/A3/B1/B2 survive. **2026-12-24:** `20726bf` narrowed `UnboundField` and removed the malformed-shape refusal; `UnboundArg` still stands. | **Re-spec**: strike A2, re-baseline. |
| **R34** nodeid-migration-quickfix | Backlog | Driver void (R473); `SkipMismatchedElement` gone; re-anchor target `intent_node_id_instruction` is itself now reshaped by R876 (R876 has per-depth node-id bindings). | **Re-spec onto the current node-id relations**; retitle off "shim facts". |
| **R122** compound-entity-mutations | Backlog | Leans on R222's discarded `InputUsage`; `BackingClass` `grep`=0. | **Re-spec** against R876's occurrence/write model. |
| **R71** recordn-key-parity-lifter-and-non-jooq-record-parents | Backlog | `@sourceRow`, `LifterRef`, `LifterRowKeyed`, `SourceRowsCall` all removed by R876. | **Re-spec or discard**: the lifter surface it extends no longer exists. |
| **R430** lsp-compile-diagnostics-publish | Backlog | LSP diagnostics moved onto the capture cadence (R638). | **Re-derive** against the fact-store LSP. |

R462, R333, R116 and now R545 (carried flags) are resolved by discard. R122/R71/R72 now additionally depend on a
removed directive (`@sourceRow`).

### B.2 Items whose premise is the retired `intent_` / register / strata model (R876, R955, R1163)

All cite relations or classes that are `grep`=0 in the tree and defined the item's motivating claim, not
an incidental reference. Recommended default: **re-spec against the `graphitron_` family**, using R876's
body and `graphitron-model.sql` as the source of current names; several may then close.

| Item | Status | Stale premise | Recommended action |
|---|---|---|---|
| **R857** refresh-what-the-edit-touched | Spec | 33 hits on the register; `MaterializationOrderTest`, `RegistrationStarted`, `MaterializeDependencies` gone. R922 (Done) delivered change observation, the first half of the goal. **Sharpened 2026-11-30:** R876's `aead40ea8` dropped `store_source.last_seen`, and the window's edit restated two of its paragraphs (the race watermark now reads `store_graph.last_captured`), but four other passages still treat the column as present ("`store_source` already carries `stamp` and `last_seen`", and the currency discussion around them). **Sharpened 2026-12-03:** its line 865 seat, `GraphitronFactCapture.decodingInto` handing a decoder to `SdlFactCapture`, was deleted with the whole registry decode (`f3a62169d`), and the `depends-on` edge to R872 now points at an item whose goal R876's staging pass mostly delivered (§B.3). Re-derive against staged per-source refresh, where "refresh what the edit touched" may already be what an unchanged reading writing nothing gives. **2026-12-04:** its account of how the schema files are read ("the schema files through `SdlFactCapture`", and `SdlFactCapture` driving the decoder) names the `sdl` gatherer `2749d1a` deleted; the `graphql-source` and `graphql-ast` gatherers read the `sdl` corpus now. Its `depends-on` edge to R872 should go when R872 is discarded. **2026-12-07:** it also cites `PassStarted` / `PassFinished` (deleted with `StageProgress` in `6da16dc`) and `CatalogFactCapture.clearSchemaSources` five times (the class went in `d2a2e4d`, 2026-09-20). | **Re-spec** to the work R922 left (partition-grain rewrite and re-derive); drop the registration half, and restate the `last_seen` passages against `store_graph.last_captured` or drop them. |
| **R938** view-count-is-paid-at-every-store-open | Backlog | Counts 120 views and `deriveDependencies`; registration derivation is gone, and the view count has moved the other way: **161 six audits ago, then 250, 256, 264, 268, 274, 280 and 282 now** (the 2026-11-14/15 split of `graphitron_entry_defect_rule` into per-stage rule views, the 2026-11-16 refusal views, the 2026-11-20 window's service, filter and routine-write rule views, and this window's tenant, context-key and generated-scalar rules; tables 317 to 376 to 382 to 384 to 392 to 396 to 405 to 411 to 413). **2026-11-25:** `a0dc9fa` records a measured finding (Alf agreed) that a large union rule view's cost is the plan a session keeps, about 4 to 8 MB for the two rules above 20 arms, and that splitting per arm saves no planning; that is a per-session memory figure this item's per-open framing does not have. The cost question is sharper, not dissolved, and R1131's C1 now owns a view-on-view node ordered by execution cost. **Sharpened 2026-11-20:** R1131 now reports, from the DDL alone, how hard each view is for H2 to plan (`fcb92dd`, `c6b1f57`), bisected the three widest entry-defect rules cold (`241bc01`) and wrote the research up in `2026-11-19-what-h2-spends-a-capture-on.md`, which is the measurement this item asks for, taken per view. **Sharpened 2026-11-26:** the cost question was ruled. `e12c5b4` (Alf, 2026-11-25) replaced the `a0dc9fa` finding with a ban: H2 parses a union left-deep and keeps every level's tokens, so no view may nest a union deeper than seven, gated by `ViewComplexityTest` (`ea755c1`). The eighteen deep views were split into their natural families or bracketed (`c611545` to `ea755c1`), taking the model from 282 to 311 views on purpose, and R1131 recorded the fork's live heap falling from a 3,388 MB to a 2,354 MB mean and a split-versus-balanced trial (`d14ce10`). The board's answer to "what does a view cost" is now per-session plan memory, measured, with view count traded away deliberately; this item's per-open framing has no reader left.  **Sharpened 2026-11-30, and the reverse of the last sharpening:** the per-open cost has a reader again, and it is not this item. R876 filed the node "A store's fixed cost is its parsed views" (`d414d8722`: an empty booted store holds about 60 MB live, mostly H2's parse tokens for its views and rules), R1131's step 25 measured rule views at 40 of an empty store's 62 MB (`dece5ebd4`), and Alf's 2026-11-27 ruling moves every rule out of the schema into a file its stage runs (`1ca0bdc0b`, 35 rules moved in `380b4ea4e`), so the model's views fell from 315 to 283. This item's thesis, that a store pays for its view count before it reads a row, is now being delivered by that node, without naming the item. **Sharpened 2026-12-01:** R1131's step 30 (`5a6f500e`) measured what complex views cost the build and found planning is no longer the cost (preparing and re-planning about 4 to 5% of the critical chain, 6 to 10% with contention), executing inside view bodies 22.5% and the serial population warm 54%; and the views fell again, 283 to 253, as the occurrence-bindings rules moved into files (`41c4bc70`). The node has not been claimed and still does not name this item. **Sharpened 2026-12-02, close to delivered:** `04ec85c` took the last rule out of the schema (no stage's rule is a view), so a booted store now parses 41 views where it parsed 334 views and rules when R876's node measured 60 MB. The node is still `open` and still quotes the 334, and still does not name this item. | **Discard into R876's node "A store's fixed cost is its parsed views"** (not into R1131), with a changelog line naming `d414d8722`, `1ca0bdc0b` and `04ec85c`; the node should re-run `PopulationHeapProbe` at 0 documents against the 41-view schema and close if the parse cost is gone, citing this item's 2026-09-08 measurement as its baseline. |
| **R801** view-read-census-and-bridge-closure | Backlog | `meta_materialize_dependency`, `intent_bound_table`, `intent_spelled_table` gone. **Sharpened 2026-11-30:** its first layer exists in another shape. R876's `748902023` built a census of which views a test run reads (`ViewCensusReport`, `StatementCensusExtension`, opt-in by system property), which closes over the views a read view names and gives each a verdict; over a verification build it found 3 of 318 views read only by tests, none dead. And the views it would census are shrinking to the model views as the rules move into stage files, while `StageRosterGateTest` now refuses a stage reading a relation nobody declared (`d51779f41`), which is the crossing discipline its second layer wanted, stated per stage. `meta_family_bridge` still exists. **Sharpened 2026-12-01:** the census grew again: R1131's `bd0894cf` makes the statement census time what each statement costs to prepare and to run, cold and warm, which step 30 used to price every rule. **Sharpened 2026-12-02:** the views it would census are now 41, none a rule (`04ec85c`), and the rule plan gate plans every rule file under its own parameters (`7374640`). | **Re-spec to the bridge-closure half alone, or discard**: the census is built as a test tool and the undeclared-read gate covers stage rules; what is left is whether the remaining model views' family crossings need a register. |
| **R957** key-prefix-index-folding-at-consumer-scale | Backlog | Names `intent_spelled_table` and the registry gate. | **Re-spec** (re-measure on `sis` against current relations). |
| **R861** producer-registration-after-duplication-removal | Backlog | "Does the carrier producer still want a registration": no registrations exist. | **Discard**, recording R955. |
| **R924** stale-rows-follow-the-declared-keys | Backlog | Cites `meta_materialize_dependency`. **Sharpened 2026-12-03: likely delivered.** Its seat, `StoreRefresh.childrenFirst` and the children-before-parents ordering, is `grep`=0, and R876's staging pass (`acd160fc6`, `cb07a66f8` and the per-stage commits) prunes each family leaf to root per source with every in-family foreign key `ON DELETE CASCADE`: stale rows now follow the declared keys. **Discard, recording the staging pass**, after a one-line check that no relation still carries a hand-ordered delete. **Firmed 2026-12-04:** the one-line check is answered. `fb8172b` removed the last `touched_at` (no relation carries it), and its body's other Java seat, `FactSink.parentsFirst`, went with `FactSink` (`2749d1a`); no hand-ordered delete is left to make follow the keys. | **Discard, recording the staging pass** (`acd160fc6`, `cb07a66f8`, `fb8172b`). The currency question R922 answered is not this item's. |
| **R758** fact-model-page-learns-the-registry | Backlog | The registry it wants documented is gone. | **Discard**, recording R955. |
| **R751** meta-family-relations-as-constrained-tables | Backlog | Premise is the `meta_` family stated as VALUES views; `meta_materialize` gone, family shrank. | **Re-derive** against current `meta_` relations. |
| **R827** target-index-exemptions-in-the-model | Backlog | Registered-targets exemptions lived beside `MaterializeRegistryGateTest`; many `intent_*` names gone. | **Re-spec** onto the current exemption set. |
| **R836** fact-schema-prose-plain-language | Spec | Prose sweep names `meta_materialize`, `meta_glossary`, `intent_*` relations; overlaps R1163's prose edge. | **Re-spec against the vocabulary R1163 shipped** (Done 2026-11-12; the direction now lives in the architecture pages under `docs/architecture/`), striking the relation names that are gone. |
| **R877** graphitron-model-house-cleaning | Spec | Cleanup list names `intent_condition_membership`, `intent_field_scope_table`, `jvm_declared_type_ref`, `meta_materialize`; since then also `graphitron_routine_entry` (`d275306`). **2026-12-04:** its proposed roster check "that points at `SdlFactCapture`" names a class `2749d1a` deleted, and the `sdl` gatherer's `meta_gatherer` rows went with it. **2026-12-07:** its roster section names `CatalogFactCapture` (deleted `d2a2e4d`, 2026-09-20) and plans thirteen passages around the derivation gatherer, which `6da16dc` deleted with its `meta_gatherer` row and dependency rows; the corpus-less owner is now the report gatherer. | **Re-spec**: strike items R876/R955 delivered. |
| **R733** build-wall-clock-guardrail | Backlog | The four `*ShadowTest` classes and `deriveDependencies` it measures are gone; R1131 (In Progress) owns build time. **2026-12-04:** its profile's `FactSink.flush` 2.5% names a class `2749d1a` deleted; the measurement is history, which reinforces the close. **2026-12-17:** its option 1's precedent ("`roadmap-tool` already reads per-module build artifacts through a `**/target/leaf-coverage.jsonl` glob"), its list of nine paired roadmap-tool checks (`LeafCoverageReport` among them) and its JFR recipe's `-Dleaf-coverage.skip` are all gone with `89ce375`; nothing in the tree reads that property now. | **Re-derive against R1131, likely close.** |
| **R697** name-matching-stratum | Spec | Retired "stratum" vocabulary in the slug and body; `intent_column_match_claim`, `intent_bound_table` gone. **Sharpened 2026-12-03:** the dependency it names as required, "R876's node retiring `FactSink` and `FactWrites` landing", is half met: `FactWrites` is gone (`acd160fc6`); `FactSink` remains. **Sharpened 2026-12-04: the dependency has landed in full.** `2749d1a` deleted `FactSink` with the `sdl` gatherer and edited this body to say so ("R876 retiring `FactSink` and `FactWrites`, which has landed"), so writers name their columns and a generated column costs no writer change. Nothing it waits on is open; only the stratum framing and the dead `intent_` names keep it from Ready. | **Re-spec** and retitle off "stratum": R1163 is Done and the strata account is now the capture and anchor phases. |
| **R851** corpus-directives-to-expect-equals | Spec | `intent_authored_field_claim`, `LauncherSource`, `LauncherResult` gone. **2026-12-16:** `SourceWrapper`, one of the corpus axis enums it lists, went with the `@classified` directive's `source:` argument (`3b17e40`: 82 directives lost it). | **Re-spec** against current corpus renderer. |
| **R963** one-resolution-tail-for-the-graphitron-gatherer | Backlog | Lists `FieldEndpoints`, `MacroCapture`, `AuthoredClaimRejectionRows`, `intent_*` tail relations (20 of 30 names gone). **Sharpened 2026-12-03:** its one stated boundary ("does not move the decode or touch `GraphitronFactCapture`") names a class `f3a62169d` deleted with the registry decode; no decode is left to resolve a tail for. Firms toward **discard**. **Firmed 2026-12-04:** `4a8a433` deleted `ClassificationDomainCapture` and `intent_type_domain`, and edited this body with a dated note that "the second tail this item would fold holds nothing"; `DerivationStratum` lists no step. With the decode gone (`f3a62169d`) and the classification tail empty, neither of the two tails it would fold into one exists. The deleting commit left the item open (observation 8). **2026-12-07:** `6da16dc` deleted `DerivationStratum` itself with the derivation gatherer, so the name its second tail stood on is `grep`=0 outside the roadmap; the discard is now plainly overdue. | **Discard, recording `f3a62169d` and `4a8a433`.** |
| **R898** candidate-tree-reaches-the-key-column | Backlog | `intent_resolved_node_key_column` and `intent_resolved_type_binding` gone. `431e604` (2026-11-10) states the key column an argMapping path projects out of a node id at its landing (`graphitron_argmapping_landing_key_column`, `LandingKeyColumns`) and refuses a projection that resolves to no column, which is this item's goal; the `trailing_segments = 1` hand-off it describes no longer exists. **2026-12-07:** its claim that `CatalogFactCapture` flushes before `ArgMappingCandidates.derive` names a class deleted on 2026-09-20 (`d2a2e4d`). | **Close as absorbed by R876** (Discard, recording `431e604`) once the owner confirms no reader still re-derives the projection; drop its `depends-on` edge with it. |
| **R915** producer-result-is-a-field-grain-fact | Backlog | Ten of eleven names gone. **2026-12-24:** the relation it asks for exists: `graphitron_occurrence_producer` states each producer at its occurrence (`6a94679ba`), and a disagreement with the type is `TYPE_BACKING_TABLE_DISAGREES`. `@externalField` is the one producer it does not hold, which R876's node "`@externalField` is `@routine`" takes. | **Discard**, recording `6a94679ba`, once an owner agrees that node covers the rest. |
| **R717** / **R719** / **R816** / **R979** routine-write and carrier items | Backlog / Spec | Cite `intent_carrier_routine_hop`, `intent_mutation_routine_seat`, `RoutineWriteFacts`, `UnlowerableOrderings`; R876 retired the routine seat model (R876 body: routine call is a row of `graphitron_occurrence_call`). | **Re-spec each against the call-supertype model**; R979 (`mikado-graph-replaces-the-phase-plan`) also names `RoutineWriteFacts`. For R816, the test its plan says "already" pins the behaviour, `MutationRoutineSeatTest.anAuthoredConditionOnTheFirstHopLeavesTheReReadUnanchored`, was deleted by `e446f4c`; name the fact document that replaced it. **2026-12-08:** R816's other pinning test, `GraphitronSchemaBuilderTest`'s `mutationRoutineChainWithConditionJoinedHopZeroDefers`, went too (`e30290d`, the walk no longer restates the store's routine and write refusals), so neither test its plan leans on exists. |
| **R813** derive-package-names-three-jobs | Backlog | `TypeBackingClasses`, `InputOccurrencePaths`, `DemandResidue` gone. **Sharpened 2026-12-14:** `0150330` deleted `ArgmappingProjectionDefects` and `NodeIdMessages` and `db60858` `ResolvedKeyProjections`, so the body's "Verdict to prose" and "Store read to value" rows now name three files that are gone; the package it describes (`no.sikt.graphitron.rewrite.derive`) is also not where the store's readers live (`no.sikt.graphitron.model.derive`, 98 files). **2026-12-16:** `ClaimDomain`, in its "types the above pass around" row, is `grep`=0 (R876's reachability sweep). | **Re-spec** from a fresh census of the package as it is, or discard if the naming problem no longer applies to the current package. |
| **R917** store-too-large-to-service | Backlog | `intent_column_match_claim`, `intent_resolved_field_claim` gone. | **Re-measure on the `graphitron_` family.** |
| **R698** views-carry-keys-not-payloads | Backlog | Cites `intent_resolved_field_claim`; the claim relations were reshaped. **Sharpened 2026-12-08: the doctrine it says is "written down nowhere" is now half written, and one half is reversed.** Alf's two rulings this window put into `modeling-discipline.adoc` and `fact-model.adoc` that a view unioning one relation's sources states a missing supertype (`8e99937`, also in `CLAUDE.md` via `d1b9703`) and that columns null because of a row's kind are a subtype at the same key (`13e5250`). The second is the "nothing goes nullable by kind" discipline R698 quotes. The first contradicts R698's opening rule that "a view merges same-grain sources": merging sources is now a supertype's job, not a view's. What is left unwritten is the payload half (a view carries keys and its own products, a computed column earns its place only across relations). | **Re-spec down to the payload half**, stated against the two new passages and with the same-grain-merge sentence dropped; discard if the architecture pages already state that half on reading. |
| **R912** model-owns-every-gatherer | Backlog | `RewriteContext` gone. | **Re-spec.** |
| **R1099** input-navigation-through-output-fields | Spec | Depends on R876; cites `intent_input_occurrence_path(_step)`, `intent_field_path_node`, `columnMapping`, and `graphitron_field_scope_table`, which `4362525` removed on 2026-11-12 with the whole scope-table chain. R876 owns input occurrence paths. **Sharpened this window:** its scope note "`$context`, replacing `contextArguments`, is a later item" is half overtaken: a `$context` pair fills a `@service` parameter (`ebee5e9`) and the `@condition` case is a named R876 node blocked on the condition flip (`7f47d21`).  **Sharpened 2026-12-10:** its step 2 says the `intent_` node-key chain goes "under R876's 'The argMapping readers read the landing, and the candidate and match go'"; `9cf3e02` moved that dissolution out of the node to R1228's "A node id's key columns are read from the store alone", and R876's node now covers only `graphitron_outbox_key` and the candidate and match. | **Re-spec against R876 landed work**, keep depends-on, point step 2's node-key chain at R1228 (add a `depends-on` edge if the step waits on it), and restate the `$context` sentence against `ebee5e9`. |
| **R1096** request-language-column-selection | Spec | Depends on R876; `LocalizedField`, `LocalizedError` are proposals, not stale, but the premise relations should be rechecked. **2026-12-31:** its plan states its refusals as a sealed `LocalizedError` "in the `PivotError` style". `8c99344` deleted `PivotError`: every pivot refusal is a stored defect now. | **Light re-check on R876 landing.** State its refusals as defect codes with a fact document each, and drop `LocalizedError`. |
| **R1033** nodeid-census-of-table-only-targets | Backlog | **Carried from 2026-11-12, reinforced.** Goal is build-time guarantees for a `@nodeId(typeName: T)` whose `T` is a `@table` type without `@node`, decoded from catalog metadata. R876 made that shape a refusal: `288e993` and `9600dc4` remove the walk's catalog decode and `GraphitronSchema.catalogNodeDecodes`, and the store refuses the target as `NODE_ID_TYPE_NAME_UNDECLARED_STUB`; a declared stub is the supported form and gets its encode and decode from `graphitron_node`. `graphitron_node_id_instruction_rule` and `resolved_type_kind`, which its scope notes build on, are also `grep`=0. The walk's stub path itself has since gone (`a0d52c2`: a node this subgraph does not resolve is a `NodeType` carrying `resolvable`) and every `@node` implements `Node` (`51f5901`); `NODE_ID_TYPE_NAME_UNDECLARED_STUB` is still the refusal. The 2026-11-16 window's `5e847269` refreshed its `graphitron_node_type` cite to `graphitron_node` without touching the Goal, and its LSP sibling R1034 was delivered by `d2192619` (§A). | **Discard, recording `288e993` and `9600dc4`**, in the same commit as R1034, unless the owner wants the undeclared-stub refusal relaxed, which would be a new item stated against `graphitron_node`. |
| **R562** synthesised-connection-fields-as-coordinates | Backlog | **Carried, sharpened.** Premise is that a synthesised connection's `totalCount` and `facets` "exist only as emit" with nothing in the fact base. R876 then stored the connection (`graphitron_connection`, `graphitron_edge`, `6be2bbb`, `f91a76d`) and registered every connection, `PageInfo` and facets field (`f3f6285`, `a52cbf8`, `9ebdc2f`); `ExemptionRegistry.OPERATION_KNOWN_GAPS`, the gap it measures by, is `grep`=0. Next the positions a connection's fields fill, `TOTAL_COUNT` and `FACETS` among them, became stored and read (`7cfa62c`), `ConnectionsQuery.byField` reads them, and every connection is a class `ConnectionsEmitter` renders from the store (`238f6ac`); the `ConnectionResult` carrier its body names is gone. **2026-12-02:** the `@asFacet` node ("the former R606") moved with R876's emitter branches into R1228, so a discard line should name R1228's node. | **Close as absorbed by R876** (Discard, recording `7cfa62c` and `238f6ac`) after a one-line check that no reader still treats `totalCount`/`facets` as emit-only. **Sharpened 2026-11-19:** what fills a connection's `totalCount` and facets is now stored per producing occurrence (`47b273a77`), the facets records and the producers' closures read the store (`06d2583b0`), and R606, which the prior audit named as holding the remainder, was itself discarded into R876's `@asFacet` node (`6a7b9ef82`). Nothing of this item is left outside R876. |

### B.3 Recent windows: work landed against a filed item, or its mechanism moved under it

| Item | Status | What changed | Recommended action |
|---|---|---|---|
| **R537** pin-defaultread-outcome-rejection | Backlog | **New, 2026-12-31, from §C.4: little of it is left.** It wants a test for a refusal protecting two reads that fall back to graphql-java's `PropertyDataFetcher`. The first (`PayloadAccessor`) is gone. Of the two sources it gives for the second, `@error` types left the walk with `689c73d`; the other is a class that could not be loaded. | **Discard into R1228's node "A field read off what its parent holds is emitted from the store"**, which deletes the reads and the check. |
| **R556** pivot-nesting-representative-read-divergence | Backlog | **New, 2026-12-30: the mismatch it describes looks impossible.** It says a type used both by a `@pivot` and as a plain nested object reads a renamed field by two names, the pivot by the field's own name and the nested object by its column. The pivot's name is taken from `@field(name:)` where one is written (`FieldBuilder`, and `PivotQuery` since `c6fb5a1`), so both give the column. Read, not run. `d0e067e` also refuses every other graphitron directive on such a field. | **Run one fixture with a type used both ways and a renamed field, then discard.** A name spelled in other case than the column is the variant worth including. |
| **R242** dml-payload-positional-alignment | Spec | **New here, 2026-12-29, from §C.1: delivered by another route.** It wants a bulk write's payload lists to line up with the input, with null where an input gave no row. `aa2ebd2` answers in input order with null in place of a miss, as `mutation.adoc` now says. A DELETE is the ruled exception: a key matching no row answers with the input's own id (`59330d7`). Everything its plan would edit went with `2b5866b`. | **Discard, recording `59330d7`, `aa2ebd2` and `2b5866b`**, once Alf or Filip confirms the DELETE answer stands. UPSERT is refused and belongs to R145. |
| **R505** tenant-index-parent-row-routing | Backlog | **New, 2026-12-29: half of it is now a node of R1228.** It lets a row name the tenant its children are fetched from. Its execution half, reading that tenant from a parent column the batch key does not hold, is what R1228's new node "A child routed by a column on its parent row is loaded" plans (Alf's ruling AP). Neither names the other. **2026-12-30:** the node is still open, and still does not name the item. **2026-12-31:** the node's text is behind the code: it is about the children `TENANT_SLOT` holds back, and `3d90dda` deleted that exclusion because nothing met it any more. Whether a tenant column outside the key can be read is still not shown. | **Narrow to the declaration**: how a table says it is an index over tenants, and what that changes in classification. Name the R1228 node for the read, and the item there. Check first whether that R1228 node has anything left to do. |
| **R854** lsp-argmapping-bindable-target-projection | Backlog | **New here, 2026-12-29, from §C.1: its premise is reversed.** It says the editor accepts an `argMapping` entry naming a condition's table parameter while the build reserves that name. `873951c` dropped the reservation: the name is an ordinary target, and an argument sent there is `PARAMETER_MISMATCH`, a stored defect the editor shows. | **Narrow to completion**: should the editor stop offering the table parameter. Discard if nobody minds the extra suggestion. |
| **R24** nodeidreferencefield-join-projection-form | Backlog | **R1228 filed its subject as a node, and still does not name it (2026-12-29).** It wants a node id of a row reached along a path to be projected where the parent's own columns do not hold the key. The build still defers that (`GraphitronSchemaValidator.validateColumnBackedReferenceField`). R1228's open node "A node id down a path is projected from the store" (`ef776d4`) plans the same correlated read, for the emitter that replaces the walk's, and does not name R24. **2026-12-30:** the node has a session holding it now, second in its order of work, and still does not name R24. **2026-12-31:** **the earlier advice here no longer works.** The node is done (`6bafe4c`), and it covers only an id whose key the row itself holds. Both of R24's cases were left out, and `validateColumnBackedReferenceField` still defers them. No open node plans them. | **Keep, and rewrite against the store**: `ProjectionEmitter` reads the id through a subquery where the row does not hold the key. The two cases stand: a foreign key onto a column other than the node's key (`nodeidfixture.child_ref`), and a path of several steps. Discard only if no consumer needs them. |
| **R735** projected-key-column-across-a-node-id-list | Backlog | **Delivered except at a routine.** A list of node ids now hands a method the list of one key column: at a `@service` parameter since `ca29e48`, at a `@condition` since `2ba2d28`. Its second question is settled too: a null id is a null element, a malformed one fails the request. A routine parameter is still refused, as `ROUTINE_NODE_ID_LIST_UNSUPPORTED` at a root and `ROUTINE_STEP_NODE_ID_UNSUPPORTED` below it. **2026-12-31:** the store now sees a routine's array parameter as fitting a list of one key column (`ab83e68`, on Alf's word that an array is right there). Only the code that decodes the ids into the array is missing, and the refusal stays until it is written. | **Narrow to that decode**, then lift `ROUTINE_NODE_ID_LIST_UNSUPPORTED`; the case below the root (`ROUTINE_STEP_NODE_ID_UNSUPPORTED`) comes after. Drop the paragraphs on `ArgBindingMap` and on what a null element means. |
| **R756** orphan-sweep-misses-emitted-subpackages | Backlog | **Right about the gap, wrong about where it is.** The four packages it lists (`federated`, `multitenant`, `multischema`, `multischemamutation`) are the output packages of separate executions in the example's pom, each swept by its own run. The gap has since become real elsewhere: classes are generated into `constructs`, which `OWNED_SUBPACKAGES` does not list, so a removed `@construct` leaves its class behind. Read in the code, not run. | **Re-spec around `constructs`**, a small bug fix. Its question whether the list should be computed from what a run emits still stands, and is now the better fix. |
| **R11** dslcontext-on-condition-tablemethod | Backlog | It wants a `@condition` method to take a `DSLContext`. The manual now rules the opposite: "A `DSLContext` parameter is not accepted: a condition reaches the session through `$session`" (`condition.adoc`, `0dbbf60`). The emitter it would change, `ArgCallEmitter`, is gone, and condition classes are emitted from the store. | **Discard, recording `0dbbf60`**, unless someone has a case `$session` does not cover. That would be a new item against the store's condition emitter. |
| **R420** list-nodeid-reference-insert-fanout | Backlog | It would let one INSERT input with a list of node ids write one row per id. The emitter methods its plan extends are gone; an INSERT is built from the store. **2026-12-25:** the refusal it would lift is `BUILD_NODE_ID_LIST_UNSUPPORTED`, which already names the shape. Whether anyone wants the fan-out is still open. | **Keep as Backlog, rewrite the plan paragraph** to lift that code in the store-built INSERT, and drop the wait on R419 (§A). Discard if no consumer asks. |
| **R774** discriminator-bind-render-tier-code-string-pins | Backlog | **New, 2026-12-09: half delivered by deletion.** It wants the redundant render-tier code-string pins of the enum-discriminator bind decided and mostly deleted. Of the four it names, `042585d` (graphitron tests stop restating what javac, execution or the model pins) deleted `discriminatedSource_joinedDetailOnClause_comparesAgainstAColumnTypedBind` and `discriminatedSource_crossTableGate_comparesAgainstAColumnTypedBind`; one `discriminatedSource_*` case remains in `RootLauncherRendererTest` and one in `TypeFetcherGeneratorTest`. The three SQL baseline classes it calls authoritative (`RootLauncherSqlBaselineTest`, `DmlSqlBaselineTest`, `BatchedChildSqlBaselineTest`) are all absent (C.4). | **Shrink to the two surviving pins or discard into `042585d`**; whichever stays should name the execution-tier coverage that replaced the baselines. |
| **R842** refused-patterns-gather-in-one-section | Spec | **New, 2026-12-08, found by this window's sweep; stale for longer.** It plans to gather the refusal rows of `code-generation-triggers.adoc` into "When nothing is generated", and it names a sequencing call against R682 and R840 and rows keyed in walk vocabulary (`UnclassifiedField`, `DmlTableField`, `MutationTableArgError.UnsupportedVerb`, `FieldClassification.Conflicted`). R682 was discarded into R876; `MutationTableArgError` went this window (`e30290d`); and every refusal is now a stored defect code with its own page under `graphitron-model/.../defects/` (293 files) and an entry with fix guidance in the manual's defects reference (`defects.adoc`, which `diagnostics-glossary.adoc` points a reader holding a code at), which is already one place a reader with a refused build goes. Its premise that such a reader "has nowhere to go" no longer holds. Last edited 2026-08-26. | **Re-spec against the stored defects**: decide whether the trigger page's refusal rows should become links to their defect codes in the defects reference (likely a short docs item) or whether the item is discarded as answered by it; drop the R682 sequencing. |
| **R1223** tenant-slot-names-its-node-id-row | Backlog | **New, 2026-12-07: half delivered by R876 without a close.** Its goal is that `ConnectionQuery.read` stop taking `min(node_type_name)` by coordinate and position and reach a slot's node through the node-id row it rests on. `eed97f7` did that for the NODE_ID_KEY arm: `ConnectionQuery` now reaches the slot's node through `graphitron_occurrence_tenant_slot_node_id_key`, and the new `graphitron_occurrence_node_id_several_types` states the several-types fact once. Its open question (does the `several_types` refusal cover the AUTHORED arm?) was partly reshaped by `148624f` (`feat!`, Alf 2026-12-05): an id of several node types now refuses a route only where it is the call's only tenant value, and every tenant value must name one tenant. What is left is the AUTHORED arm and its execution fixture. | **Re-spec to the AUTHORED arm only**, recording `eed97f7` and `148624f` as the delivered half and restating the open question against the agreement rule; or take it into R876's tenant node and discard with a line. |
| **R1200** transitive-only-catalog-is-reported | Backlog | **New, 2026-12-07: its open question has a structural answer.** It asks how a defect at a graph's configuration grain gets into a store where `graphitron_entry_defect` needs an SDL position, offering a code at every `@table` or "a new problem relation keyed by graph, with ... a sweep". R1125, the item that owned that question, was discarded into R876, and `d1dac93` delivered `graphitron_defect` as a supertype keyed by a place each subtype renders from its own key, with a workspace module read stale already stored as such a non-SDL defect. The second option is now "a new subtype of `graphitron_defect`", staged and pruned rather than swept. | **Restate the open question** against `graphitron_defect`'s subtypes (the module defect is the precedent), drop "sweep", and take it to Spec. |
| **R872** warm-capture-empties-unpartitioned-catalog-relations | Spec | **New, and missed by prior audits.** Goal: the store states what a source owns in its foreign keys (`ON DELETE CASCADE` inside a family, `ON DELETE SET NULL` from a family root into the registry) and stops deciding how each gatherer refreshes, removing `StoreRefresh`'s `PARTITIONED` list and the twenty-one hand deletes (seven in `StoreRefresh.clear`, fourteen in `CatalogFactCapture.clearSchemaSources`). `PARTITIONED` and `clearSchemaSources` were already `grep`=0 at `7ecd551`. This window R876's staging pass delivered most of the rest by another route: `acd160fc6` stages, prunes and merges the catalog family per source with "every foreign key inside the family delet[ing] downstream (twenty-two gained `ON DELETE CASCADE`)" and the hand deletes gone; `cb07a66f8` does the same for the code family per classpath entry; `touched_at` is in 8 files where it was in 334. Its design also rests on `GraphitronFactCapture.decodingInto`/`capture` (deleted, `f3a62169d`) and `StoreRefresh.childrenFirst` (gone). Last edited 2026-09-25, 2,100+ lines. **Firmed 2026-12-04:** `fb8172b` dissolved the last `touched_at` and the reading-instant refusal; `2749d1a` deleted `SdlFactCapture` and `StoredRecipe`, two more of its seats. Nothing in its plan is left that the staged store does not already do, bar the root-into-registry `SET NULL` edge. **2026-12-07:** a further eleven of its lines cite `CatalogFactCapture.clearSchemaSources`, deleted on 2026-09-20 (`d2a2e4d`); nothing changes the discard. **2026-12-11:** R876's `34e5d3b` dropped `store_graph_schema_input` (and `store_graph_schema_extension`) as relations nothing read; its plan cites the first's `tag` and `description_note` columns as a joined source, and `KIND_NAMED` (the persisted recipe kind) went with them. Nothing changes the discard. | **Discard, recording `acd160fc6`, `cb07a66f8` and `fb8172b`.** If the root-into-registry `ON DELETE SET NULL` edge (each owner reaping on its own cadence) is still wanted, refile that as one short item; drop R857's `depends-on` edge in the same commit. |
| **R931** synthesised-type-exact-name-collision | Backlog | Goal: an exact name collision between a type `@asConnection` mints and another registered type is a typed rejection, not last-registration-wins in `ConnectionPromoter.registerSynthesised` (schema-transform side) and "a silently misrouted mint" (capture side). R876's `29a3082fc` delivered the capture side: a name minted more than one way is `MINTED_NAME_CONTESTED` at each carrier, stored as `graphitron_minted_conflict` and never withheld silently, and a declared type that falls short of what would be minted is `MINTED_TYPE_DECLARED_SHORT` (a conforming declared type is accepted by design). `ConnectionPromoter.registerSynthesised` still exists on the walk's side, which R876 is dissolving; last edited 2026-09-07. **2026-12-29, close to delivered:** `91ebcbc` pins a minted name declared as another kind of type, and `4911df1` refuses a declared connection paging another shape than its field. Both are `MINTED_TYPE_DECLARED_SHORT`, stored before the walk runs. | **Discard, recording `29a3082fc`, `91ebcbc` and `4911df1`.** The walk's last-wins registration goes with the walk. |
| **R730** capture-api-residue-after-nodehood-move | **Ready** | **Carried from 2026-11-18.** The item is two things: fix the dangling `{@link}`s in test sources, then extend "the gate" to test sources. Its whole account of the gate ("the `check-link-references` execution of `maven-javadoc-plugin`", the `pom.xml:349` `sourcepath` trap, the `show` level trap, the eleven-reference measurement) describes a mechanism that **no longer exists**: R1131's `1a4c16923` (2026-10-31) moved the gate into javac as `-Xdoclint:reference/protected` on `default-compile`, and the pom comment now says "Main compile only ... The gate never covered test sources". Its motivating seventh site, `WarmStartRefreshTest.aWarmRefreshOverAMultiPackageCatalogCompletes`, was **deleted** on 2026-11-17 (`c7c5ecbe1`), and the six dead `NodeDeclaration` imports it lists are at old paths (`graphitron/.../capture/SdlFactCapture.java` now lives in `graphitron-model`). The goal survives and is now cheaper: one `default-testCompile` execution taking `${graphitron.doclint}`, plus whatever that surfaces. **2026-12-04:** one of its listed dangling-link sites, `SdlFactCapture.java:25`, is a file `2749d1a` deleted; the re-measure the action asks for will drop it. | **Move back to Spec and re-spec against the javac gate**: re-measure the test-source backlog with `-Xdoclint:reference` on `testCompile`, drop the javadoc-plugin traps section, drop the deleted seventh site, and decide the `/protected` scope question for package-private JUnit classes (the pom comment calls widening "a separate decision"). |
| **R234** jooq-embedded-and-udt-input-backings | Backlog | **Carried from 2026-11-18.** Wants jOOQ embedded and UDT records admitted as non-table input backings. R876 took the embeddable half into its plan in the 2026-11-18 window: an embeddable is now an `EMBEDDABLE` field of `sql_table_field` with `sql_embeddable_column` (`cc15da5bc`), `COLUMN_UNRESOLVED` under an input named like an embeddable names it (`d7515b749`), and the node "A nested input under a jOOQ record binds to the embeddable it names" is open on Alf rulings of 2026-11-17 and 2026-11-18. Its cited code, `TypeBuilder.buildNonTableInputType` (`TypeBuilder.java:1688`), is `grep`=0; last edited 2026-07-13. | **Narrow to UDT records** (or discard if UDTs have no consumer), recording that embeddable binding is R876's node; restate the "today" paragraph against the store's `sql_table_field`. |
| **R1108** manual-catches-up-with-owned-connection-engine | Backlog | **Carried from 2026-11-18.** A docs audit taken on 2026-10-27 against the mount-era runtime: `Graphitron.runtime(dataSource, dialect)`, "identity mounting", `SessionMountException`, "A throwing `mount` evicts the connection". R1119 slices 8c.2 and 8c.3 (`e3a3ecf68`, `abe204f25`) replaced that runtime with a `ConnectionSource` the request is given, retired `<mount>`/`<unmount>` (`SessionStateBinding` keeps them only to refuse them), deleted `SessionMountException` and `GraphitronSessionHook`, and rewrote `runtime-api.adoc` and `mojo-configuration.adoc` in passing (both now document `ConnectionSource` and `ConnectionSources.mounting`). Several findings are therefore fixed and several describe code that is gone. **2026-12-23:** R1159 rewrote the lease and pool passages again. R530 (Backlog, a how-to for serving a schema over HTTP) overlaps its missing `graphitron-jakarta-rest` page. | **Re-audit the manual against trunk after R1119's slice 8c** and rewrite the findings list; likely much smaller. Consider folding the remainder into R1119's before-Done documentation bullets. |
| **R468** oracle-ras-session-hook-execution-coverage | Backlog | **Carried from 2026-11-18.** States that session identity "mounts through the `<sessionState>` method hooks (a static `<mount>` method ... passed to `<unmount>`)". Those plugin hooks are retired (R1119 `e3a3ecf68`); mounting is now the consumer's `ConnectionSources.mounting`, so the code an Oracle execution test would cover is consumer-side wiring around a generated source. **2026-12-23:** R1159 added a public `ConnectionSources.discard`, which a source with a mount of its own must call; an Oracle session is exactly such a case. | **Re-spec** against `ConnectionSources.mounting`, or **discard** if Oracle RAS coverage is now a consumer concern rather than generated code. |
| **R509** bulk-dml-payload-input-order | Backlog | **Carried from 2026-11-19.** Its product stance is that bulk mutation payloads match input order "wherever we can make that true by construction", with a lint wherever not, worked per verb (UPDATE by a threaded `idx`, INSERT by pinned engine behaviour, DELETE undecided). Alf ruled on 2026-11-18 where input order is **owed**: only on a plural identifying field, declared by `@lookupKey` on a root field or taken by an insert, a delete or a routine write with one list argument answering a list (`docs/architecture/reference/code-generation-triggers.adoc`; `graphitron_occurrence_input_order`, `fc065a143`). That settles the scope question the item leaves to Spec, makes the obligation a stored fact a refusal can read instead of a walk-side lint, and does not name bulk UPDATE among the shapes that owe it. Its mechanism cites (`TypeFetcherGenerator.emitKeysTransaction`, the `rows<Name>` companion) are walk-side. Last edited 2026-07-21. **2026-12-15:** R1268 (`jooq-pro-emission`, Backlog) argues the opposite of this item's INSERT stance: it says `INSERT ... VALUES ... RETURNING` relies on an order SQL does not promise and proposes `MERGE ... RETURNING` a source ordinal (PostgreSQL 17+, jOOQ Pro) to guarantee it. R1228's `7e3d36d` also changed what an INSERT returns (key columns only, the payload read after commit by key), which moves where order is decided. Settle the INSERT stance in one place: either R509 adopts R1268's mechanism as its INSERT answer and names it, or R509 records why pinned engine order is enough and R1268 drops the input-order motivation. **2026-12-16: its DELETE stance is answered.** R1228's DELETE flip (`59330d7`, Alf 2026-12-15) emits a list delete as one statement, `deleteFrom(t).where(row(keys).in(rows)).returning(keys)`, **matched back to input order by key**, a key named twice answered in each slot and a key matching no row answered with the input key; a write matching many rows (input covering no key, `multiRow` set) hands what follows from that, refused into a single `ID` (`MANY_KEYS_INTO_ONE`). That is the "candidate fixes, to be decided at Spec" its bulk-DELETE and multiRow-broadcast bullets leave open. UPDATE is the only verb left on the walk, so its `emitKeysTransaction` UPDATE arm is the next to move. **2026-12-17: UPDATE's stance is being stated by R1228.** `5b999d0` took UPDATE up on Alf's rulings a to h; `810f934` refuses a `multiRow` UPDATE covering no key (`WRITE_BY_FILTER_UNSUPPORTED`) and makes a `multiRow` UPDATE whose input covers a key match one row per key, as a DELETE's does; `26ce30e` stores an UPDATE's miss readings (`ANSWER_NULL`, `FAIL_COUNTING_MISSES`, `LEAVE_OUT`) and the key its input covers. The walk still emits UPDATE until the flip. Of R509's three verbs, DELETE is answered, UPDATE is being answered, and INSERT's stance is contested with R1268. **2026-12-21: `multiRow` was restated under it.** R1228's `1bde037` (`feat!`) makes `multiRow` mean "answers a list" for every verb, an input covering a key included (matched one row per key), and refuses a single value over it (`MANY_KEYS_INTO_ONE`) or a list over a one-row write (`LIST_OVER_ONE_VALUE`); `a09ba04` runs a `multiRow` UPDATE and DELETE keyed by the primary key against the database. R509's "multiRow DELETE broadcast: one input row deletes many database rows" bullet no longer describes a keyed `multiRow` write at all. The UPDATE emitter is still the walk's (`TypeFetcherGenerator.emitKeysTransaction` survives; R1228's UPDATE node is `open`, handed over 2026-12-18). **2026-12-23, corrected: UPDATE has flipped.** `9f16248` (2026-12-17) emits every UPDATE from the store; the walk methods this row and the earlier notes cite are in the tree but unreached, which is why the name check kept passing. All three verbs are now the store's. **2026-12-28:** `aa2ebd2` settles the rest of its question for every verb: a mutation answers in its input's order, with null in the place of an input that missed. **2026-12-29:** `2b5866b` deleted `emitKeysTransaction` and the leaves its plan names; nothing it describes is in the tree. | **Discard, recording `59330d7` (DELETE) and `9f16248` (UPDATE)**, and move the INSERT input-order question to R1268, or record there why pinned engine order is enough. |
| **R592** lint-rule-reference-page | Backlog | **Carried from 2026-11-20, sharpened.** Wants a manual page for "a closed set of fifteen rules" in `LintRule`, on the grounds that `diagnostics-glossary.adoc` is error-only, "a warning has no glossary-shaped home", and a consumer configuring `<lint>` must name ids documented nowhere. `LintRule` held 22 ids at the prior audit and holds **21** now, because a second lint drained into the store this window (`validation-column-unchecked` is the stored warning `VALIDATION_COLUMN_UNCHECKED`, `8fffe9c`). More to the point, the store answered the question for its own warnings in the 2026-11-20 window: every defect code, warnings included, has a guidance fragment and an anchored entry on a reference page rendered from the store (`b489997`, with severity per entry), the editor links to it (`5684aa4`), `<disabledRules>` takes a stored warning's code beside a lint id (`5e2ab52`), and the first walk lint, `splitquery-redundant-on-record-parent`, was retired into the stored warning `SPLIT_QUERY_REDUNDANT` (`e38c49c`), with the commit saying the service-child and discriminated-interface-child lints "join it when they move". So the page it plans would document a set that is draining into one that documents itself, and the coverage meta-test it proposes (`DiagnosticsDocCoverageTest`-shaped) has a store-side equivalent already (the store refuses to create itself while a deferral has no guidance). Last edited 2026-08-04. | **Re-spec, smaller**: decide with R876's owners which `LintRule` ids are staying in Java (the nine `ENGINE` naming rules and the version-lag advisories look like they are) and document only those, on or beside the rendered defects page, so `<disabledRules>` has one place to look ids up. Discard if the ruling is that every lint becomes a stored warning. |
| **R654** resolver-coordinate-verdict-precedence-sweep | Backlog | **Carried from 2026-11-20, sharpened.** It lists four seats where a reflection or binding rejection masks a coordinate-level verdict. Two are gone, and this window removed the code under them, not only the reporting: the `@sourceRow` seat went with the directive, and the "root `@service` residue" seat went with `ServiceDirectiveResolver` and `FieldBuilder`'s four service classify branches (`93f8329`), after `f67e17b` had taken the `$source` sigil rules. A stored verdict has no reflection step ahead of it to be masked by. `@externalField` (`validateComputedField`, `ServiceCatalog.reflectExternalField`) and `@condition` with `@lookupKey` (`FieldBuilder.projectForFilter`) still resolve, though R555 folds `@externalField` into `@service` and the condition flip is R876's next. Last edited 2026-08-13. | **Re-derive the two surviving seats against the store**: for each, write the masking case as a fact document and see which message the build gives now. Narrow the item to whatever still masks, drop the `@sourceRow` and root-`@service` bullets, and discard if neither does. With the condition flip pending, the cheaper course is to **discard and hand the `@condition` with `@lookupKey` case to that flip as a document**. |
| **R555** deprecate-externalfield-fold-into-service | **Ready** | **Moved from §C.5: its plan is written into a class that no longer exists.** **Sharpened 2026-12-09:** R1228's `06a1631` renders an `@externalField` from the store in a projection unit, its method called on the unit's row, so the directive now has a store-side reader whichever fold is ruled; the ruling the item waits on should say whether that reader is the one the deprecation folds into. The item folds `@externalField` into `@service` by a "classifier fold": a `ServiceCatalog` dispatch entry returning a sealed contract classification, a `Computed` arm on `ServiceDirectiveResolver.Resolved` "placed at all four `FieldBuilder` call sites", a narrow `switch ((ServiceDirectiveResolver.Resolved.Success) resolved)`, and a fix for a non-batched child that "classifies to `ServiceRecordField` today" under `validateServiceRecordField`. `93f8329` deleted `ServiceDirectiveResolver`, `FieldBuilder`'s four service classify branches, `ServiceRecordField` and the service arms of `GraphitronSchemaValidator`; `4df4e92` made the store the only judge of a `@service` field. Nine names in its body went this window, on top of `CompletionData`, `ClasspathScanner`, `PkLessParent` and `AuthoredClaimConflicts` from earlier ones. The goal stands (one directive, a deprecation warning, the `ComputedField` path kept), and `@externalField`'s own seat (`validateComputedField`, `reflectExternalField`) is still in the walk. **Sharpened 2026-11-25: its direction now conflicts with R876's plan.** R876's Mikado node "`@externalField` is `@routine`" makes an `@externalField` method a value form bound to the parent's table, its readers moved to the form, "and the directive is deprecated later as an alias" of `@routine`, not of `@service`. The node went from `blocked` to `open` this window when R454's `a81ed52` made every method state the jOOQ call form its signature offers (execute, value, table, aggregate), which is how a `Field`-returning method is recognised. The two items now plan opposite folds of the same directive. | **Move back to Spec and re-spec against the store**: say what a `@service` whose method returns a jOOQ `Field` is in `graphitron_occurrence_producer_service` terms (a new producer kind, or a refusal that points at `@externalField` until it is one), where the deprecation is raised (`no-deprecated-directive-usage` is an `ENGINE` rule and can stay), and consult the principles-architect. A session that picks this up as written will go looking for four call sites that are gone. **Before any of that, get a ruling from Alf or Filip on the target**: if R876's node stands, **discard R555 into it** with a changelog line naming the node; if `@service` is the target, R876's node line changes instead. The board should not carry a Ready plan and an open node for opposite folds of one directive. |
| **R837** table-less-jooq-record-input | Spec | Goal: a `@service` parameter that is a jOOQ record with no table behind it, such as `Record2<String, Integer>`, is built from the input's fields. The emitter classes its plan extends are gone. **Checked 2026-12-25:** an input object bound to a `Record2` parameter is refused as `BUILT_CLASS_UNBUILDABLE`, whose advice is to give the class a public constructor. The build therefore stops cleanly, but the feature is missing and the advice does not suit a jOOQ class. | **Re-spec, smaller**: a new way to build in the store and `BuildEmitter.recordHelper`, or only a better message for a jOOQ record. Discard if no consumer has asked for it since August. |
| **R92** catalog-check-constraint-validation | Spec | **Moved from §C.4.** Beyond the long-dead `ConstraintMapping` and `ConstraintSet`, its one integration point is gone: it adds "one additional" step at "the seam call at `TypeFetcherGenerator.java:2069`, calling `validatorPreStep` at `:2201`", and `93f8329` deleted `TypeFetcherGenerator`'s "validation pre-step" with the service fetchers. Whether a service validates is now stated once in the store and read by the emitter (`graphitron_occurrence_producer_service.validates`, `63a0a83`), and a column the validation cannot check is the stored warning `VALIDATION_COLUMN_UNCHECKED` (`8fffe9c`). R1204 also drew a line that bears on its scope: string value validation "is graphql-java-extended-validation's, under R98" (`32a1414`). Last edited 2026-08-06. | **Re-spec against the store-fed validation**: CHECK constraints as captured catalog facts joined to the columns a validating producer writes, not a second pre-step in a generator. Read it beside R98 and R170 so the three validation items share one seat. |
| **R249** nested-argmapping-syntax | Backlog | **New.** Proposes a nested `{ fieldName: <path>, ... }` right-hand side for `argMapping`, resting on "R238's carrier model already accommodates this: paths live on `ValueShape` leaves, not on `MappingEntry` entries". `a5b3134` deleted `MappingEntry`, `ValueShape`, `ArgPath` and the method-call walker; an `argMapping` is now parsed and judged in the store (`graphitron_argmapping_landing`, `ARGMAPPING_UNPARSEABLE`, `a10b7f9`). Two newer items own the neighbouring grammar: R1204 (Done) lets an entry name a generated scalar's component, and R1201 proposes Apollo's `JSONSelection` for `@outbox`'s `construct`, which already has a nested-object form. Last edited 2026-05-27. **2026-12-16:** the parser its body leans on as already producing the nested form (`GraphQLSelectionParser`'s `ParsedValue.ObjectValue(List<ParsedArgument>)`) was deleted from graphitron-model as unreachable (`723e119`); the store's argMapping grammar is the only parser left to extend. | **Re-spec or fold into R1201's grammar decision**: if `JSONSelection` is adopted for `construct`, nested `argMapping` should be the same grammar at another site, not a second mini-DSL. Discard if no consumer has asked since May. |
| **R319** warn-on-pruned-unreachable-types | Backlog | **Carried from 2026-11-20, light: unblocked, not stale.** Wants a build warning naming each output type no field reaches. Its 2026-08-06 fact-base note says the deliverable "survives as a detection query over" a derived reachability relation. Both halves now exist: `graphitron_type_schema_reach` states which object, interface and union types the schema leads to (`e459c34`, Alf 2026-11-19, with reach defined as what the schema leads to, not what a result reaches), and a warning-severity defect is logged by the build and suppressible by `<disabledRules>` or `<excludedTypes>` (`8d41905`, `5e2ab52`). Its body still speaks of R279's reachability-pruned classification and R317's single-pass walk. | **Keep; restate as one stored warning** (an anti-join of captured types against `graphitron_type_schema_reach`, with a guidance fragment) and drop the R279/R317 framing. Cheap enough to move to Spec, or to hand to R876 as a node beside `SPLIT_QUERY_REDUNDANT`. |
| **R588** node-without-metadata-diagnostics | Backlog | **Changed, checked 2026-12-24.** A type implementing `Node` over a table with no node metadata needs `@node`, and neither natural spelling says so. With `id: ID! @nodeId` the author gets `NODE_ID_CONTAINING_TYPE_NOT_NODE`. With a bare `id: ID!` **the store now says nothing at all**: `COLUMN_UNRESOLVED` skips an `id: ID` on a type implementing `Node`, on the assumption that something else judges it. What the walk then does was not run. | **Re-spec as one stored refusal** for a type that implements `Node`, has a table and is no node, naming `@node`. Raise its priority if the walk no longer refuses it either. |
| **R881** write-carriers-never-read-column-nullability | Spec | **Light, not a flag on the plan.** Promoted and rewritten on 2026-11-19 (`e0d6284`, `cdeffbb`); names resolve. Its open question 3 asks for a ruling on whether the unrouted advisory is "a sibling id, a widened `dml-write-length-unrouted`, or none", arguing that retiring a lint id breaks every consumer configuration that disables it. The same day R876 retired a lint id as a breaking change with Alf's agreement (`e38c49c`: "No consumer configures `<lint>` in FS main or this repository") and made stored warning codes suppressible through `<disabledRules>` (`5e2ab52`), which adds a fourth option the question does not list: a warning-severity defect in the store. A second lint id went the same way this window (`validation-column-unchecked`, `8fffe9c`, `feat!` with a `BREAKING-CHANGE` footer), so the precedent is now a practice. **2026-12-15, sharpened:** R1228's `095368c` moved INSERT to the store, deleting the walk's INSERT writer index this item's "One writer plan" step names for `INSERT` and the `advisedOnLength` helper, and made `DML_WRITE_LENGTH_UNROUTED` an engine lint rule. Its UPDATE half still reads walk carriers (`ColumnWriteBound`, `WrittenCell`, `SetColumn` resolve). Re-place the INSERT half's not-null pre-step on the store's record build in the same revision, and restate question 1 now that INSERT's length check is already store-side. **2026-12-17:** R1228's UPDATE slice now stores the SET role (`810f934`: `graphitron_occurrence_identifying_write_column` carries the write's kind and a fourth role, SET, that only an UPDATE holds) and what an explicit null of a nullable reference does to each column it carries (`26ce30e`: `graphitron_occurrence_identifying_write_null_clear`, `KEPT` / `SHARED` / `CLEARED`, on Alf's ruling in `be404a4` that "nulling a key must not null fields others set"). That is the store fact its UPDATE half's not-null pre-step reads; the walk carriers it names (`ColumnWriteBound`, `WrittenCell`, `SetColumn`) go when UPDATE flips. **2026-12-23:** the UPDATE flip these notes await landed on 2026-12-17 (`9f16248`), so both halves are the store's today. **2026-12-29:** `2b5866b` deleted every walk class its plan builds on (`UpdateRows`, `SetColumn`, `WrittenCell`, `ColumnWriteBound`, `CarrierNullRule`, `LengthCheck`), fourteen names in its body. | **Rewrite the plan before the Spec review; as written it has no code to stand on.** The goal holds: refuse an explicit null for a `NOT NULL` column at build or as a client error. Put the INSERT check on the store's record build and the UPDATE check on the SET role and `_null_clear` (a `CLEARED` column the catalog declares `NOT NULL` with no default is its refusal case), and add the stored-warning option (`e38c49c`, `8fffe9c`) to question 3. |
| **R1114** lsp-field-sort-path-landing-table | Backlog | **Carried from 2026-11-26.** Goal: the editor completes and checks a `FieldSort.name` beside a `path:` against the table the path lands on, instead of going silent. Its plan is mostly a store relation: "a stored `FieldSort` path relation ... its landing table derived in the anchoring phase from the captured foreign keys". R876 landed that this window at its own grain: `graphitron_occurrence_sort_key_hop` states each hop of a `PATH` sort key, forward or backward and whether it reaches one row (`45f753d`), the landing column is a row of `graphitron_occurrence_sort_key_column` (`52a611a`), the path is captured in the one path grammar (`d33dd52`), and a name off the path is the stored `SORT_KEY_COLUMN_OFF_PATH`. Last edited 2026-10-28. | **Re-spec as the editor reader only**: read the landing table from the sort-key relations (keyed by occurrence, so say how the language server maps a `FieldSort` element to it), drop the proposed relation, and let `SORT_KEY_COLUMN_OFF_PATH` be the unknown-column diagnostic rather than a second check. |
| **R935** inline-child-list-orderby-argument-not-lowered | Backlog | **Carried from 2026-11-26, missed by earlier audits.** "Lower a client-supplied ordering onto an inline child list, or refuse the shape", with "which of the two ships" as its question and the plan-tier throw `LauncherCommands.requireResolvedOrderingsAreLowered` as today's answer. The refusal shipped: the store states the choice and refuses the shape with the deferral `ORDER_CHOICE_ON_INLINE_LIST` (category `UNSUPPORTED`, guidance naming `@splitQuery` and `@defaultOrder`), pinned by `defects/inline-list-choice`. The lowering is an open R876 node, "An inline list is emitted from the store in its stated or chosen order, claimed by E", which renders a `NESTED` list's `CHOICE` rows as a run-time switch and deletes the throw and the deferral together. Nothing of the item is outside that node. Last edited 2026-09-08 before this window's one-line edit. **2026-12-02:** the lowering node moved verbatim into **R1228** (`9333d10`), where it is on the critical path under "A child read inline is emitted from the store"; R876 no longer carries it. **2026-12-30:** the node is `done` but for deleting the refusal, which waits until the generated units that hold such lists come from the store. | **Discard into R1228's node "An inline list is emitted from the store in its stated or chosen order"**, recording `ORDER_CHOICE_ON_INLINE_LIST` as the refusal half; the node should name `LauncherOrderingClosureTest.anInlineChildListCarryingAnOrderByArgumentIsRefusedAtProduction` as the case to rewrite. Best done while R1228 revises its graph for review round 1. |
| **R626** lsp-argmapping-routine-coordinate | Backlog | **Moved from §C.1 on 2026-11-26: R876 filed its subject as a node.** Goal: `@routine(argMapping:)` gets the editor's completions and diagnostics, left side the routine's IN parameters. R876's `2d6bd49` (2026-11-25) filed "The editor completes `argMapping` at a `@routine`" (`open`, off the critical path) with the same design (left side from `sql_routine_parameter` for the routine `name:` resolves to, right side the field's arguments and the departing table's columns after `$source.`) without naming R626. The diagnostics half has a stored answer since `13632ce`: `ARGMAPPING_PARAMETER_UNKNOWN` now judges a root `@routine`'s mapping names against its IN parameters, and the editor shows stored defects. Its cites were already stale (`ArgMappingSupport.resolveMethod`, `intent_resolved_node_key_column`). | **Discard into R876's node**, with a changelog line, carrying over the two things the node lacks: the node-id dot arm (now `graphitron_node_keycolumn`, not the `intent_` name) and the `$session` right-hand literal. Otherwise two sessions will build the same completions. |
| **R181** validate-order-directive-args | Backlog | **New, missed by earlier audits; found by this window's order subject sweep.** Last edited 2026-07-13, it names three problems behind a user's `NullPointerException` in `OrderByResolver.resolveOrderEntries`. Two are store refusals since R876's `bb949ea96` (2026-11-23): an `@order` or `@defaultOrder` writing other than exactly one surface is `ORDER_SURFACES`, whose generated `surfaces_written` column counts `primaryKey: false` as none, which is exactly the "restate the rule" option its Problem 2 offered, and an empty `fields:` list is `ORDER_FIELDS_EMPTY` (Problem 3). Problem 1, an enum value carrying both `@order` and the deprecated `@index`, has no refusal of its own that this audit found in the store's order rules: `graphitron_sort_enum_rule` reads either directive, and `surfaces_written` reads only the `@order` application. Its line cites (`OrderByResolver.java:184-203`, `:244`, `:269-271`, `directives.graphqls:259`, `:288`) are all stale. **Checked 2026-12-23:** an enum value carrying both `@order` and `@index` draws no code of its own from the store and nothing from the walk, so Problem 1 is real. | **Re-scope to Problem 1** (refuse `@order` beside `@index` on one enum value, in the store, with the fix-it toward `@order(index:)`), recording `bb949ea96` for the other two; or **discard** if `@index` is to be retired outright, which would make the coexistence unwritable. |
| **R798** vocabulary-load-blocks-the-build-watcher-thread | Backlog | **New, light: the thread it worries about now holds a lock.** Its cost is a vocabulary read on the dev loop's watcher thread, bounded only by `DevMojo.SESSION_READ_BUDGET` (30 s, still present), and its sharper half is that the read sits outside every trace span. R1214's `a878c8e9d` (2026-11-29) put every watcher round under one reentrant lock and gave the MCP server a reader of its own, so the rounds no longer share one transaction. If `Workspace.markAllForRecalculation`'s `loadVocabulary` runs inside a round, a slow read now delays every other round too, not only the next swap; if it runs outside, its "contend on one connection" paragraph no longer describes the readers. | **Re-read against R1214's `DevMojo`** and restate which reader and which lock the vocabulary read takes; the span-coverage half is unaffected. |
| **R748** roadmap-tool-reactor-decoupling | Spec | **New, 2026-12-17: a third of its design was deleted under it.** It cuts two edges from `roadmap-tool`: `graphitron-model` (still there: `render-schema-reference` and `check-schema-identifiers` still live in `Main`) and `duckdb_jdbc`, which "serves exactly one feature: `read_json_auto` over the per-module classifier-trace JSONL files and `read_csv_auto` over the JaCoCo CSVs". R876's `89ce375` deleted `LeafCoverageReport`, the classifier-trace JSONL it read and its `leaf-coverage --verify` mode, and stripped `SourceCoverageReport`'s leaf table, so DuckDB now serves one `read_csv_auto` over JaCoCo CSVs. Its design §3 (both reports drop DuckDB; a JSONL parser and its snakeyaml-1.1 trap; `TierVocabulary`'s SQL half, which `89ce375` already retired as `highestTierSql`) and its Verification bullet (regenerate `roadmap/inference-axis-coverage.adoc` and the migration fragment, both deleted) describe things that no longer exist. Last edited 2026-08-20. | **Revise §3 and Verification before the Spec review**: §3 becomes "`SourceCoverageReport` parses its CSVs in Java" (the JSONL parser and its trap drop out), and the byte-identical check moves to the source-coverage page. §1 and §2 stand. |
| **R487** batched-polymorphic-parent-holds-fk-correlation | Backlog | **Restated, 2026-12-30.** It wants a list or connection over several tables to reach a type by a key the parent holds, as `customer.address_id` reaches an address. The list form is now the store's load (`e07513b`), and the batched walk methods it names for lists are deleted. The shape itself is refused by the store as `PARTICIPANT_KEY_ON_PARENT_IN_A_LIST_UNSUPPORTED` (`078e3ae`); a single field reads it. So the earlier note here, that R1228's node would deliver it, was wrong: that node landed for lists and refused this. **2026-12-31:** every walk method its text describes is deleted (`61a5c3b`, `e45f50c`), `FieldBuilder.classifyParticipantRoute` included, and connections are the store's load too. | **Keep as a feature, rewritten as lifting that code** in `ChildLoadQuery`; the defect's page already words the goal. Its question about what the batch key should hold still stands. Discard if no consumer asks. |
| **R1172** node-id-field-target-compatible | Backlog | **New, 2026-12-18: a ruling took most of its subject.** Goal: when `@field(name:)` sits beside `@nodeId`, check that what it names (a record of the key columns, a table record, or a scalar for a one-column key) can hold the node id, on the 2026-11-11 ruling that "`@nodeId` with `@field` maps the node id onto what the `@field` names". R876's `a4405b8` (Alf, 2026-12-17: "Jeg mener formen er ugyldig. Vi antar at alle nøkler er sammensatte") made `@field(name:)` beside `@nodeId` on an **argument or input field** `NODE_ID_WITH_FIELD_NAME`, refused outright: keys are taken as composite, and `@reference` chooses the foreign key. The record, table-record and scalar target cases the item would check are all input-side, so they are now refused before any compatibility question; `FilmFilter.filmId` and the binding-claim scenario it cites were rewritten. What survives is the **output** site (an `@error` type's `attemptedFilm: ID @nodeId(typeName: "Film") @field(name: "attemptedId")`, where the `@field` names what the id is encoded from; `graphitron_binding_claim.target_name` is kept for it, no rule reads it yet). Last edited 2026-11-11. **2026-12-31:** **the output side is refused too.** `ERROR_FIELD_UNREADABLE` covers an `@error` type's field and, new, `MEMBER_TYPE_DISAGREES` (`e75f52b`) a field read off an object: a member that is not the node's one key column is refused, composite keys included. R1228 names one case nothing judges: a `@nodeId` reading a column of a handed-over record whose class differs from the key's. | **Narrow to that one case, or discard into R1228's node "A field read off what its parent holds is emitted from the store"**, which already lists it, recording `a4405b8` and `e75f52b`. `fact-model.adoc` still states the 2026-11-11 ruling without the 2026-12-17 one; whoever closes this should say so there. |
| **R1137** rejected-type-cascades-into-secondary-diagnostics | **Ready** | Goal: a rejected type is reported once, without errors whose only cause is that rejection. **Checked 2026-12-25, and still real:** an `@error` type whose `GENERIC` handler names a class nobody carries gives four errors from one mistake, and the first one listed wrongly advises a `@table`. Earlier audits said the store judges this handler; it does not. `graphitron_error_handler_source_rule` simply leaves such a name out, so the walk is what reports. The plan threads a skip list through the walk, which `1d995ad` says is no longer invested in and which Alf's 2026-12-01 ruling names as a cost to avoid (`182fe42`). | **Move back to Spec with a smaller plan**: one stored refusal for a handler class that does not resolve. A stored error stops the build before the walk reads the schema, so the follow-on errors go with it. R1228's open node "The `@error` handlers are stated" already plans to store the walk's handler refusals but does not list this one. **Name it there, then discard R1137** unless another rejected type still cascades. |
| **R876** derived-read-cost-is-a-shape-problem | In Progress | **New, 2026-12-21: its own body is behind its own commits.** Three R876 commits landed this window (`46a6836`, `0d9f387`, `ce62359`) and the body was last edited 2026-12-17 (`b2c538f`). The node "A `@condition` and a service pair a parameter with an argument by one rule" is still `open` and describes the two by-type rules it would unify; `46a6836` deleted both, so the node is dissolved rather than done. The "No view reads a view" node still cites `graphitron_occurrence_call_parameter_candidate`, which `46a6836` dropped, and the "A `@condition`'s fills" section still describes the service's and the condition's by-type steps. Neither `!` commit has a `Breaking:` line (§D). **2026-12-24, partly answered:** `3128a01` and `485073f` recorded Alf's rulings shape by shape and removed what landed. Two passages still stand: the parameter-pairing node reads `open`, and `graphitron_occurrence_call_parameter_candidate`, which left the tree, is still cited in the "No view reads a view" node. **2026-12-28:** both passages still stand, and the body now also names the lift relation the store no longer has (`graphitron_occurrence_producer_lift` and its details, split by `fef1157`) in eight passages. **2026-12-29:** all three still stand. The body was otherwise kept up to date this window. **2026-12-30:** unchanged, all three still stand. | **Record the window in the body**: close the parameter-pairing node as dissolved by ruling 18, strike the candidate relation from the view node, and rewrite the fills section to "name or `argMapping`". Write the two `Breaking:` lines in the same commit. |
| **R995** tenant-reach-includes-join-path-tables | Backlog | **New, 2026-12-22: the root half is stored.** Goal: a field whose one statement joins tables of both tenant and global scope is refused at build. The store's `TENANT_READ_ACROSS_SCOPES` (R876, `fb8dab244`, 2026-11-26) refuses that for a root field, over the tables its statement reads. The item's own example is a child, a `@splitQuery` or inline reference whose path passes a global table, and the check it would widen, `TenantBindingIndex.Fold.reachedTables`, is the walk's. **2026-12-30: most of the child half is stored too.** `83e37be` refuses a `@splitQuery` field over a global table whose path goes through a tenant's table, with the same code. Two shapes are left: a path to a tenant's table through a global one, which that rule does not judge, and the same paths read inside the parent's query, which `defects/tenant-link-table` pins as accepted (`actorsInline`). **2026-12-31:** `f87bf1c` closes the paged case: a page of a global table reached through a tenant's table is refused with the same code. The two shapes are unchanged. | **Narrow to those two shapes**, recording `fb8dab244` and `83e37be`. The accepted inline case reads a global table on the tenant's connection, so ask Alf whether that is meant before specifying; drop the walk seat. Record `f87bf1c` as well. |
| **R558** root-family-validator-mirror-gaps | Backlog | **New, 2026-12-22: two of its three gaps are closed.** (1) it closed itself. (2), a participant of a discriminated interface without `@discriminator`, is the stored `DISCRIMINATOR_MISSING` (`b81d16f89`, `feat!`, pinned in `defects/discriminator.graphqls`). (3) asks for a verdict per declared-but-unpopulated walk `Operation` arm, bookkeeping on a model R1228 deletes. **2026-12-29:** the walk's arms (3) is about are going too; `2b5866b` took `UpdateMatching` and `DeleteMatching`. | **Discard, recording `b81d16f89` and `2b5866b`.** Nothing an author meets depends on what is left. |
| **R625** routine-coercing-arg-extractions | Backlog | Goal: an enum or converted argument reaches a routine parameter as its Java value. **Delivered at a root, 2026-12-24:** `bbb5137` reads one enum value or a list of them, and `ROUTINE_ENUM_ARRAY_UNSUPPORTED` is gone. Below the root the walk still defers it, and R876's open node "A child routine step's refusals are codes a stage writes" records that no stage states a code for it. **2026-12-30:** `910d64d` stored part of that node (lists and filters), not the enum case. | **Discard into that R876 node**, recording `bbb5137` for the root. The node should also take the parameter `DataType` point, which **R448** repeats. |
| **R47** service-short-classname-resolution | Backlog | **New, 2026-12-22: its first seat is gone.** Goal: short class names in code references resolve through a configured import list. The feature is still absent and the manual says so (`external-code.adoc`), but `ServiceCatalog.reflectServiceMethod` was deleted (`a5b3134`) and a class name is now resolved against the captured classpath (`CODE_REFERENCE_CLASS_NOT_READ`), not by `Class.forName` at each directive. | **Re-spec as one step where the store resolves a code reference's class**, which serves every directive at once; or **discard** if no migrating schema still needs it. |
| **R891** projection-collision-typed-arm | Backlog | **New, 2026-12-22: R876 filed its subject as a node.** Goal: two projection classes colliding on a case-folded name are reported with their real names. R876's open node "A generated name two elements contest is a code, or goes with the walk's naming" plans `PROJECTION_UNIT_NAME_CONTESTED` for the same collision, and does not name R891. | **Discard into that node**, which should state that the message gives the unfolded names. |
| **R882** nullable-carrier-as-sole-row-identity | Backlog | A nullable field may be the only thing naming the row an UPDATE writes. **Confirmed 2026-12-24:** an optional `filmId: Int` and an optional `id: ID @nodeId`, each the only key, are both accepted. The store refuses only a reference partly inside the key (`OPTIONAL_INPUT_PINS_KEY`, `810f934`). The walk's `UpdateRowsWalker` the item describes is deleted (`2b5866b`). | **Re-spec as widening `OPTIONAL_INPUT_PINS_KEY`**, first checking what `UpdateEmitter` answers when such an input is omitted. The count of consumer schemas it would refuse is still owed. |
| **R913**, **R594**, **R1184**, **R684** (notes, not flags) | Backlog, Backlog, Ready, Ready | **New, 2026-12-21: R1283 (Spec) changes their premise, and says so.** R1283 (`agent-owns-its-mcp-server`) moves the MCP server out of the `graphitron:dev` JVM into an agent-owned process over a whole-reactor store, and its "Related items" section names R913 (the capture-finished notification dissolves, the delta half survives), R594 (the freshness axis is the dev snapshot's), R1184 (its `DevMojo`-to-`GraphitronMcpServer` wiring of `database.definition` moves) and R684 (`DevMojo` stops being the only composition root). R1283 defers absorbing or re-scoping them to Alf, so they are not flagged yet. | **No action until R1283 is signed off**; whoever signs it off settles these four in the same commit, as `bfc2d22` did for R643. |

### B.4 Items read for the first time (2026-12-23)

None of these had been named in an audit before.

| Item | Status | What changed | Recommended action |
|---|---|---|---|
| **R1037**, **R1280** (`reference-key-rides-inverted`, `self-referencing-step-direction`) | Backlog | **Two items for one feature, with different rules, and neither names the other.** Both let an author say which way a `@reference` step walks a key from a table to itself. R1037 (October) designs `inverse: Boolean` on `ReferenceElement` and makes the default *forward always*. R1280 keeps the default as *read from the field's cardinality*, and on 2026-12-22 noted a `reverse: Boolean` on the same element as an option. R1245 has just shipped and documented the cardinality reading. | **Merge into one item before either is specified**, and put the default to Alf and Filip as one question. R1037's "Why" needs restating: a wrong guess is now a documented rule, and the parents can be written with a `condition:` element. |
| **R54** rename-externalfield-directive | Backlog | Three plans now exist for this directive: R54 renames it, R555 (Ready) folds it into `@service`, and R876's open node folds it into `@routine`. R54 names only R555. | **Decide with R555 (§B.3)**: one ruling settles all three. Discard R54 unless the ruling is a rename. |
| **R345** lsp-squiggle-schema-parse-failure | Backlog | The goal is not visibly met: nothing in `graphitron-lsp` reads the relation holding parse failures. But its whole plan is about code that is gone (`Built.Previous`, `Diagnostics.validatorDiagnostics`, a new `buildOutput` contract). The store now records every parse, registry, rewrite and assembly refusal with its position in `graphql_schema_problem`, and MCP already reads it. | **Re-spec as one reader**: the editor's diagnostics read `graphql_schema_problem`. Much smaller than filed, and a good Spec candidate. |
| **R936** federation-library-is-reported-not-thrown | Backlog | Half delivered. An unknown federation version is now a located refusal in `graphql_schema_problem` (pinned by `defects/federation-version-unsupported`), not an exception escaping the build. Its sentence is still the library's own (`exception.getMessage()`). | **Narrow to the wording**: say what is wrong and which versions would work. |
| **R544** rejection-spec-by-example | Backlog | The mechanism exists. A fact document under `facts/defects/` claims exactly which defect codes a schema draws; there are over 300, and each code has a reference page. That also answers its question about a published catalogue of rejections. | **Discard, recording the defect documents**, or narrow to moving the rejection cases still in `GraphitronSchemaBuilderTest`. |
| **R647** condition-table-parameter-anchor-assignability | Backlog | The path-step half is a stored refusal (`CONDITION_NO_OVERLOAD_FOR_PAIR`). **The rest is confirmed open, 2026-12-24:** a condition method typed on `Film`, written on an argument of a field returning customers, draws nothing from the store. Written on the field, it draws only `ARGUMENT_UNBOUND` at the argument, which does not say what is wrong. | **Re-spec to those two sites as one stored refusal** that names the method's table and the field's. |
| **R937**, **R868**, **R918** (`compaction-on-close-is-unconditional`, `sweep-dead-workspace-store-homes`, `cache-root-byte-budget`) | Backlog | R1248 (Done) made `generate` and `validate` keep their store in memory; only `capture` and `dev` write files. R937's case is that "every `graphitron:generate`" pays about 1.6 s to compact on close, which is no longer so. R868 and R918 bound a per-user cache that now only `dev` fills. | **Re-measure on `dev` alone**, then keep one item: R868 and R918 overlap, and R918's byte budget can absorb R868. Lower R937's priority or discard it. |
| **R752** joined-table-reprojection-first-wins-drop | Backlog | R1274 names it as the walk's sibling of a bug it fixes in the store, and its last landing deletes `JoinedTableReprojection`. **2026-12-29:** that landing is now R1228's node "The walk's joined-table route is deleted", which names R752. `58a3669` added two participants on one detail table selecting the same column, read right by the store; participants that disagree over a base column are still not run. **2026-12-30:** R1274 is Done; the R1228 node is still blocked, and names R752. **2026-12-31:** the node is open; what blocked it is done. | **Hold, and discard when that R1228 node lands**, keeping its two-participant case as a fact document. |
| **R767** maven-plugin-descriptor-runs-twice | Backlog | Half delivered: R1131 made the integration projects run in parallel on 2026-11-17 (`parallelThreads` is 4). The second descriptor execution is still in the pom. | **Narrow to the duplicate descriptor**, or hand that to R1131 and discard. |
| **R727** run-record-families-for-commands-and-emitted-units | Backlog | Written as a follow-on to `planners-read-facts-emitters-read-commands`, which was discarded into R876. Commands are now read from the store by emitters (R1228), so "which commands did the plan commit" may have no plan to ask. | **Re-derive against R1228**: keep only what the store does not state, likely the list of generated units per field. |
| **R239**, **R240**, **R297**, **R523**, **R531**, **R591**, **R608**, **R619**, **R628**, **R689**, **R886** | Backlog | **Walk-only clean-ups, all from May to August.** Each improves the structure, messages or guards of the classifier and generator model that R1228 deletes, and `1d995ad` records that investing in the walk's classifier is dropped, with Alf's agreement. Their names mostly still resolve, so no name check flags them. | **One ruling for the batch**: discard them, naming R1228, unless an owner wants one before the walk goes. One has an author-visible side worth a look first: R523 (tenant errors with no line number). The store now raises the `@tenantFanOut` half of those at the marker, so check what is left. **2026-12-29:** R565 left this row for §A, and R619 joined it: one of the three bindings it would merge was deleted by `2b5866b`. |

## C. Outdated: update references only (work valid, refs stale)

Substance intact; names and line cites drifted. Clusters, with the items each hits:

**C.1 R876-retired names in otherwise-valid items (refresh the cite, keep the plan).**
R900 (`argmapping-relation-names-standardise`, `intent_argmapping_binding_leaf`), R934
(`roadmap-bodies-cite-unchecked-store-names`: **its own subject is this very drift**; it should be
Done-or-superseded once the sweep below is run), R961 (`converted-relations-prose-still-calls-them-views`,
`UnregisteredRelationTest`), R854 (`jvm_method_parameter`; now §B.3), R729, R973, R984
(`intent_record_slot_assignable`; the 2026-11-16 window's `744376c8` made the store-fed emitter decode an id of several
node types into the one record slot of whichever member it names, at a `@service` parameter or bean member,
so R984's premise that such a schema "is refused" is partly gone; the per-member overload dispatch it asks
for is still not built, and `BuildContext.admitPolymorphicSlotType` survives only on the walk's side, so
restate the "today" paragraph against `744376c8`), R736 (which since `4a8a433` also cites `intent_type_domain` as what the classification reaches; the schema's reach, `graphitron_type_schema_reach`, is its replacement), R807, R632 (`intent_authored_claim_conflict`). **R534** (`record-key-decode-null-write-erasure`) is In Review and has a row in §C.5. **R1000** (`upsert-names-its-conflict-target`): cites `EmittedAnchor.arguments` as a twin site R998 converts; `EmittedAnchor` was removed (`dbf5acf`, `graphitron_type` is written by macro expansion) and `graphitron_field_path` was already gone. Action: **re-count the upsert sites** (34 files still call `onDuplicateKeyUpdate`) and drop the two dead names; the guard it proposes is unaffected. **R521** (`generated-output-hygiene-sweep`): three bullets describe `ConnectionResult` (its 11-argument constructor, the unread `beforeCursor`, its multitenant variant); the class is gone and connections are store-rendered classes. Action: **strike those bullets or restate them against the generated connection classes**; the rest of the sweep is unaffected. **Note, not a flag: R606** (`facets-container-derives-from-the-store`) is named by `a52cbf8` as the item that retires the new `Facets` command row, so it is live; its opening claim that the facets shapes "exist only in the assembled-schema synthesis" is one paragraph out of date and should mention that row when next edited.

**From the 2026-11-23 window, all from the deletion of the walk's `@service` path (`93f8329`, `a5b3134`); each keeps its plan and needs one cite fixed or one count redone.** **R518** (`argmapping-grouping-fanout`, Backlog): its resolver change is placed "in the `argMapping` consumers (`ServiceDirectiveResolver` / ...)"; for a service the consumer is now the store's landing (`graphitron_argmapping_landing`). Action: **repoint that bullet**; check the grouping it wants against R1204's component bindings, which added a second kind of dotted entry. **R725** (now §A; the note below is history): the three scans (`scanStructuralDmlPayload`, `scanStructuralRoutineCarrierPayload`, `scanStructuralServiceCarrierPayload`) and `TypeBuilder.carrierBinding` still resolve, but the consumer it says needs one family's verdict, "`FieldBuilder`'s `@service` mutation arm (the guard behind `orphanServiceCarrierReason`)", was deleted. Action: **re-derive who still asks**; with the service consumer gone the conflation may have no reader left, in which case discard. **R334** (`readable-condition-arg-extraction`, Backlog): locates the unreadable nested ternaries in `ArgCallEmitter.buildArgExtraction`, deleted when `ArgCallEmitter` was cut "down to `nestedMapValueExpr`". **Sharpened 2026-11-24:** the condition flip (`f34cef0`) renders every conditions class from the store, so the item's condition half, which its own 2026-07-28 note already handed to R552, is gone with `ConditionGlueRenderer`. What remains is its expanded scope (mutation insert-value ternaries, the polymorphic discriminator rebuilt inline, deep input-path extraction in fetchers and `$fields` mappers), much of which sits in emitters R876 is flipping a root family at a time (`5fc05bd`). Action: **re-audit the generated sakila tree at trunk** and restate the remaining sites against whichever emitter produces each; drop the `buildArgExtraction` and condition paragraphs. R85 (§B.1) cites the same method. **R971** (`accessof-leaf-switch-exhaustive`, Backlog): lists `JooqRecord` among the `CallSiteExtraction` arms "minted only by `InputBeanResolver`"; `CallSiteExtraction.JooqRecord` went with `ColumnBinding` and `RecordKeyDecode`, and `TenantDslEmitter`'s service helpers with them. Action: **re-list the arms** before judging whether the switch is still non-exhaustive. R626 (`lsp-argmapping-routine-coordinate`), carried in this cluster, moved to §B.3 this window.

**From the 2026-11-24 window, the condition flip (`f34cef0`).** **R1022** (now §A, delivered; the note below is history): wants a bean-typed `@condition` parameter on an interface or union field built rather than refused; the refusal it names, `FieldBuilder.isBranchSafeExtraction`, still resolves, but the emit seat it would extend, `InputBeanHelperRegistry` and the walk's glue methods, was deleted, and a participant's condition is now one `ConditionUnitRenderer` method per field and table (with `PARTICIPANTS_SHARE_A_TABLE`, `1c1ac0a`, guaranteeing at most one participant per field and table). Action: **restate the emit half against the store's conditions class**; the refusal half is unchanged until the walk's classification goes.

**Found 2026-11-26 by the child-`@routine` subject sweep, carried.** **R447** (`routine-chain-fetch-form-breadth`, Backlog, last edited 2026-07-08): says its four fetch-form extensions "were left as typed `Deferred` landings whose `planSlug` points here". No code names the slug any more (only `roadmap/README.md` does); the shapes are refused in the store, `ROUTINE_LOOKUP_DEFERRED` for the `@lookupKey` composition among them, and `d423f29` this window extended that deferral to a split child `@routine`, which is now a path routine rather than a `ROUTINE` producer. Its closing line hands the child connection to R1169, now In Review. Action: **restate each bullet against the stored deferral that refuses it** (or say none does) and drop the `planSlug` sentence; the four extensions themselves stand.

**From the 2026-12-15 to 2026-12-16 window (R876's reachability sweep, R1228's DELETE flip); each keeps
its plan and needs a cite fixed.** **R242** (now §B.3; the note below is history): its emitter seat
`FetcherEmitter.buildSingleRecordIdFromReturningFetcherValue` (three cites) and the
`SingleRecordIdFieldFromReturning` leaf are `grep`=0, and a DELETE's payload is now the store's
(`59330d7`: keys returned and matched back to input order by key, a missing key answered with the input
key), which states part of its positional contract for DELETE; restate per verb, as R509 must.
**R245** (`wire-condition-emit-on-mutations`, Backlog; **2026-12-24:** a `@condition` on any write input is `READ_SURFACE_ON_WRITE` for INSERT, UPDATE and DELETE, pinned for columnless fields too by `35522ef`, so the item asks to lift a stored refusal and should say so): its plan gives `MutationDeleteTableField` and
"`TypeFetcherGenerator.java` UPDATE and DELETE arms" two condition slots; the DELETE arm is now
`DeleteQuery` / `DeleteEmitter`, so a DELETE `@condition` is a store fact the emitter reads, and only the
UPDATE half still names a walk seat. **2026-12-23: UPDATE has flipped too** (`9f16248`, 2026-12-17: `UpdateQuery` / `UpdateEmitter`), so R242 and R245 are both restated against the store for every verb but UPSERT, which is refused. **2026-12-17:** R1228 took UPDATE up (`5b999d0`) and stored its refusals and emitter facts (`810f934`, `26ce30e`), so for R242 an UPDATE's payload alignment and for R245 an UPDATE's `@condition` are next to be store facts; the UPDATE implementer should name both in the flip's handover, as observation 24 asks. **R1086** (`root-reference-departs-from-the-type-an-argument-identifies`, Backlog): it says a root `@reference` "is supported only after a leading `@routine`" and draws `ROOT_REFERENCE_WITHOUT_ROUTINE` otherwise; since R876's `c4722dc` a root `@service` also gives the path its start (the code no longer fires there, and a service path onto a table is the deferral `SERVICE_REFERENCE_UNSUPPORTED`). Add "or a `@service`, deferred" to that sentence; the pattern it records is otherwise unchanged. **R397** and **R521**: `WithErrorChannel` was
deleted (`cd7d0bb`; `errorChannel()` moved onto `MutationField`), so R397's "today" paragraph loses its
last named carrier and R521's javadoc-hygiene bullet names a file that is gone. **R764**
(`model-test-jar-leaks-parallelism-config`, Backlog): one of the two things it says ride along in the
test-jar, the `ClassificationTraceContextExtension` auto-registration, was deleted with the classifier
trace (`95a138a`); re-count what still leaks.

**C.1b Two items for one defect, its input-side twin fixed in the 2026-11-18 window.** **R688**
(`nested-backing-class-binary-name-in-emit`, Backlog, 2026-08-17) and **R1109**
(`nested-record-class-renders-binary-name`, Backlog, 2026-10-27) describe the same bug: a nested result
class reaches an emit site as its binary `Outer$Inner` name through `ClassName.bestGuess`, so generated
fetchers do not compile. R1109 was filed without naming R688. R876's `6d2a5f786` (2026-11-17) fixed the
same mistake on the input side (`InputBeanResolver` now spells a nested bean with `ClassName.get`) and
`6daf7aebb` made the capture build nested record beans, but neither touched the output emit seats
(`FetcherEmitter` still exists; `bestGuess` is still called in 10 `emit/` and `plan/` classes). Action:
**discard R1109 into R688** (keeping R1109's MutationScopeService reproduction), and restate R688's
"today" against the store-rendered emitters and the `6d2a5f786` precedent.

**C.2 `CompletionData` / `CatalogBuilder` / `LspSchemaSnapshot` / `CatalogFacts` (dissolved by R876 / R638).**
**R427 (Ready), R555 (Ready, now §B.3), R684 (Ready), R730 (Ready)**, R152, R381, R594, R397, R528, R557. R536 moved to §A.
**R397** (`error-directive-on-query-fields`), sharpened: its opening says the error channel "already works" for query fields because `WithErrorChannel` is implemented by `QueryServiceTableField`, `QueryServiceRecordField` and `QueryServicePolymorphicField`; all three were deleted (`93f8329`) and a service's channel is the store's. `WithErrorChannel` survives on the walk's remaining leaves. **Restate the "today" paragraph against the store-fed service fetcher** before judging what `@error` on a query field still lacks.
**R557** (`split-query-marker-sweep`), carried: beyond `CatalogBuilder.projectFieldClassification`, its model enforcer `TenantBindingIndex.sweepUnreachedMarkers` is described as covering `@globalData`, a directive removed by `a45a9f590`, and one of the inert positions it wants a verdict for, `@splitQuery` beside a child `@service`, is now an engine lint read off the store (`splitquery-redundant-on-service-child`, `936808ba9`), which is the shape a store-side sweep would take. **Sharpened 2026-11-20:** the "record-parent implicit split" it lists as an inert position is now the stored warning `SPLIT_QUERY_REDUNDANT` (`e38c49c`), raised on a table-bound field under a class-backed parent and on every payload data field, with the service-child and discriminated-interface-child lints named to join it. Two of its inert positions therefore have a stored verdict and the code is already named for the rule; **re-spec it as the remaining arms of `SPLIT_QUERY_REDUNDANT` plus a refusal for positions that are neither consumed nor redundant**, and drop the `CatalogBuilder` seam. **Sharpened 2026-11-26:** a third position now has a verdict. R1169's `46c62be` (Alf, 2026-11-25, `7545b38`) makes every child connection split whatever it carries, so `@splitQuery` on a child connection is inferred, and written there it is redundant and warns (`SPLIT_QUERY_REDUNDANT`, pinned by `defects/split-query-redundant`'s `Actor.filmsSplit`). The positions left for the sweep are fewer each window; re-count them before re-specifying. **Sharpened 2026-12-02:** `7d74cc9` (Alf, 2026-12-01) moved `SPLIT_QUERY_REDUNDANT` to the occurrence-depth stage and has it read a source's new `SELECTED`/`HANDED` basis, so a `@splitQuery` on a field nested at any depth under a handed record is now ignored with the warning too. That is a fourth position with a stored verdict, and the basis column is the fact a store-side sweep would read for the rest.
These four Ready items are the highest-value refresh before pickup: each names `CompletionData` (and R555
also `ClasspathScanner`, `PkLessParent`, `intent_authored_field_claim`; R684 also `CatalogFacts` and
`LspSchemaSnapshot`).

**C.3 `@sourceRow` / lifter / `SourceRowDirectiveResolver` removal.** R180
(`record-parent-column-read-helper`, `SourceRowDirectiveResolver`, `backingClassOf`), R654 (now §B.3), R412
(`buildLifterRowKey`; since 2026-11-23 also `checkServiceReturnMatchesPayload` and `computeServiceRecordReturnType`, two of the emit sites in its title's list, so **re-count its sites**), R135 (`validateLift`, still carried). `@sourceRow` was removed by R876.

**C.4 Carried long-standing drift, still `grep`=0:** `TableInputType` (R337, R257, R213), `ConstraintMapping` / `ConstraintSet` (R98, R170; R92 moved to §B.3), `LookupValuesJoinEmitter` /
`SingleRecordTableFieldFromReturning` (R242), `MutationUpsertTableField` /
`MutationUpdateTableField` / `additionalConditions` (R245, R145), `TypeClassGenerator` /
`TypeConditionsGenerator` (R35), `DescriptionNoteApplier` / `TagApplier` / `RewriteSchemaLoader` (R252,
R298), `FkHop` (R485), `CatalogRefreshTest`
(R764, R822: R832 reworked it), `RootLauncherSqlBaselineTest` / `DmlSqlBaselineTest` / `BatchedChildSqlBaselineTest` (R774, R669
(sharpened 2026-11-30, §C.6), R720, R829), `IdReferenceShimClassificationTest` (R615),
`FetcherBodies` (R280), `walkerDiagnostics` (R601), `descendUnknownArgs` and, since `f35bcf5` (2026-12-09), `RejectionSeverityCoverageTest` (R578; the test is now graphitron-model's `RejectionResidueCoverageTest`, so its "check before flipping" step points there), `PojoInput` (R337),
`MutationCompoundInsertField` (R122), `ServiceMethodCallWalker` (R257, since 2026-11-23), `ErrorUnionType` / `TableUnionType` (R278). (R219 and R220 left this list for §A on 2026-12-21.)

**C.4 sharpening, 2026-12-21: `multiRow` now means a count, for every verb.** R1228's `1bde037`
(`feat!`) reads how many rows a write answers off what was authored: several where its input argument
is a list or it is written `@mutation(multiRow: true)`, at most one otherwise, **an input covering a key
included, where such a write still matches one row by each key**. **R245** (`wire-condition-emit-on-mutations`)
plans `else if (multiRow) -> no WHERE` and a broadcast filtered by `@condition`, and **R145**
(`mutation-cardinality-safety-upsert`) frames UPSERT's cardinality under "the `multiRow:` regime" as an
opt-out of the one-row-per-input check. Both read `multiRow` as "match many rows per input" where it now
means "answer a list". Neither is wrong yet about the no-key case, which the commit does not restate,
but both should be re-read against `1bde037`'s message and the `write-count` fact document before
anyone specs them.

**C.5 Ready and In Progress items with stale cites (the cheapest-to-fix, highest-impact set):**

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R1251** facet-value-carries-referenced-row | Ready | Its "Lift" section adds a `VALUE` reading, a fifth rule and a subtype to `graphitron_occurrence_producer_lift`. R1228 split that relation in two (`fef1157`): `graphitron_occurrence_source_key` says what is taken off the parent and how it is read, `graphitron_occurrence_lift` says what query starts from it. The selected, handed, member and service rules it compares itself with were renamed with it, and a lift's start is now stated, never null (`1992302`). The goal and the rest of the plan stand. **2026-12-29:** the source key and the lifts were split again into two statements (`e55429a`): a source key per coordinate, and one lift per path a field needs. | **Restate § "Lift", § "Order" and the tests that claim the lift row before pickup**: the `VALUE` reading and its subtype belong on the source key, and the lift states its start at the key's own table. It waits on R1228 anyway, so do it when that wait ends. The change moves relations a reviewer approved, so ask for a fresh look at that section. The new rule sits beside the `graphitron_occurrence_source_key_*` files, not the lift ones. |
| **R838** declarative-comment-style | Ready | Cites `RewriteSchemaLoaderTest` as one of three tree hits; the class no longer exists. | Update the count to two hits. |
| **R1168** shadowed-error-handler-is-reported | Ready | **Sharpened a fifth time, 2026-12-09: decision 1 is now contradicted by the tree.** It chooses a defect over a lint rule because the lint channel's `<lint><disabledRules>` seat "has no path" to stop or demote a defect, and plans a new list parameter of codes to report as warnings. R876's `811f045` gave `<disabledRules>` that path: the configuration stage stores which warning codes the block silences (`graphitron_suppressed_defect_code`, read by `graphitron_entry_defect_site` and `EntryDefectVerdict`), refuses an id naming an error's code (`DISABLED_RULE_NAMES_ERROR`) and an unknown one (`DISABLED_RULE_UNKNOWN`) as stored defects at the parameter, and deletes `LintConfig.checkDisabled`. Its test plan puts a build test "beside `LintSuppressionDiagnosticsParityTest`", which `e9bf36e` deleted. Earlier sharpenings:  Four of its plan sections are now out of step with the tree. (1) "Platform throwables" plans a capture R876's `8cd9d91a6` (2026-11-16) **delivered** (the classpath gatherer reads `jrt:/` as a source of kind `PLATFORM`). (2) The generated `GraphitronClientException` section rests on `graphitron_runtime_class` (`grep`=0) and is an open R876 node since `edac463f9` (Alf, 2026-11-17), with `scenarios/error-handler-client-exception` pinning current behaviour. (3) **From 2026-11-20:** "Warnings in the build log" **landed under R876** (`8d41905`), which the body now says in one sentence while keeping the full plan below it; and its "Demotion" section plans "a list parameter naming codes to report as warnings" beside decision 1's claim that the lint channel's `<disabledRules>` seat "has no path" to defects, where `5e2ab52` made `<disabledRules>` and `<excludedTypes>` suppress a stored warning by code and deleted the `LintConfig.validated` a review round compares against. Demotion (error to warning) and suppression (warning to nothing) are different acts, but they now share a configuration seat the plan does not mention. (4) **New this window:** "Rule 8 goes" lists what to delete: `ChannelRuleChecks.checkDuplicateMatchCriteria`, "its call in `ErrorChannelWalker`", the `FieldBuilder` copy, and `ErrorChannelWalkerTest`'s rule 8 arm. `ErrorChannelWalker` and its test were deleted with the walk's service path (`93f8329`), so half that list is done and the rest needs re-counting (`checkDuplicateMatchCriteria` is in three files now). `8187c8f` also fixed the generated client exception's contract, the subject of section (2). **2026-12-04:** the `touched_at` its new relation was to carry is now on no relation (`fb8172b`). **Sharpened 2026-12-16: the "Rule 8 goes" half of its plan is done.** R876's `f51de1b` and `ecb47ff` deleted `ChannelRuleChecks` (with `checkDuplicateMatchCriteria`) and `FieldBuilder`'s copy, the store refusing the shape alone as `ERRORS_FIELD_HANDLERS_REPEATED`, GENERIC and DATABASE alike (`facts/defects/dml-write-shape.graphqls:157-158`), and two VALIDATION handlers as `ERRORS_FIELD_VALIDATION_TWICE`. What is left is the shadowing rule itself, which would be a stored defect beside those two. **2026-12-23:** its glossary and rule were edited for R1167's new definition of a database error, but not its plan. "Today" still describes `ChannelRuleChecks.checkDuplicateMatchCriteria`, which is gone. R1167 is implemented and In Review, so the pickup check on dispatch order can be made now; the order landed as stated. | **Move back to Spec**: strike the platform-capture and build-log sections as delivered (`8cd9d91a6`, `8d41905`), replace the client-exception section with a dependency on R876's node, restate Demotion against `<disabledRules>` and `graphitron_entry_defect_site.suppressed`, and consult the principles-architect. The shadowing rule itself stands, and with three sections delivered or moved the item is now mostly that rule. In the re-spec, record `ecb47ff` for rule 8 and state the shadowing rule as a sibling of `ERRORS_FIELD_HANDLERS_REPEATED` in the same rule file. |
| **R427** relevance-ranked-search | Ready | `CompletionData`, `SearchBacking`, ... (19 of 59 names gone two audits ago). **One more since 2026-11-23:** it points at `QueryServiceTableField` as a leaf carrying a precedent for its own, deleted by `93f8329`. | **Re-spec the Current state section** before pickup. |
| **R555** deprecate-externalfield-fold-into-service | Ready | Its classifier fold is written into `ServiceDirectiveResolver`, deleted on 2026-11-22 (`93f8329`); since 2026-11-24 R876's open node folds `@externalField` into `@routine` instead. | See §B.3: **a ruling on the target, then back to Spec or discard**. |
| **R684** consumers-share-relations-not-queries | Ready | `CatalogFacts`, `LspSchemaSnapshot`, `CompletionData`. | Refresh cites; part of its premise (CatalogFacts retirement) shipped. |
| **R730** capture-api-residue-after-nodehood-move | Ready | `CompletionData` retired by R876; more importantly the gate it extends moved into javac and its seventh site was deleted. | See §B.3: **back to Spec**. |
| **R427** (addendum) | Ready | **Carried, still undecided:** `28c66dd` (2026-11-12) added an open question raised from R876's connection thread, "Does a hit being an edge reopen decision 1?", marked not decided. | A Ready item carrying an undecided question that may reopen a spec decision should **go back to Spec until it is answered**, or the question be ruled out of scope in the body. |
| **R1113** transactional-outbox-directive | **In Review** | **Carried, twelve days at the gate with no review commit** (none in the 2026-11-27 to 2026-11-30 window or the 2026-11-30 to 2026-12-01 window either). Moved In Progress -> In Review on 2026-11-19 (`fcbceef1b`) with phase 4's shipped commits and a handover. The three stale cites the prior audit listed were not touched and now sit in a body a reviewer reads as the record of what shipped: the Rejections bullet cites the `DefaultPageSizeDefects` precedent (`grep`=0 since the defect rules moved to the store); Phase 4, marked shipped, places the classification "in the emitted runtime, beside `isMountFailure`", renamed `isAcquisitionFailure` by R1119's `e3a3ecf68`; and the same section says "`acquire` calls the `DataSource`", where a request's connections come from the `ConnectionSource` it is given. Phase 1b's "mounted handle" describes the retired plugin `<mount>`. The 2026-11-20 window's `edb8b21` also made the outbox's JSON helper take any `Iterable`, and R1201 was filed against this item's `event` default and flat payload. This window R876 added two refusals on its surface: a pom `<outbox>` payload mapping that does not parse fails the build as the configuration is read (`3740eb4`), and a `$context` pair at `@outbox` is `CONTEXT_SITE_UNSUPPORTED` (`ebee5e9`), which agrees with its decision 7 ("`$context`. Not offered"). **2026-12-02: thirteen days, and what it delivered is now being changed under it.** Its one edit this window repointed a routine-write node from R876 to R1228 and left the three cites. Meanwhile **R1224** (Ready) was filed, ruled (Filip, `cb2cbfe`, `c229d35`) and promoted to replace the after-the-field success write for a `transactionControl: SERVICE` field, which is R1113's shipped behaviour; R1224 does not name R1113, and R1113's body does not know R1224. **Sharpened 2026-12-03:** R1224 is Done, so the prior conflict is settled in R1224's favour, and R1233's `90a4483d3` edited this body (savepoints, no joined scope). Still stale: line 327 says phase 3 "starts once R1101 phase 2 (nested scopes join the field transaction) is on trunk", a phase Filip's ruling `aadeb3090` withdrew; the body names neither R1224 nor R1233; and line 269's `@outbox` entries "with the same `touched_at` mark and sweep" describe a refresh R876 has since staged. The Done reviewer should read the delivery against R1224's and R1233's changes to the same settle path. **2026-12-04:** fifteen days at the gate; no commit touched it this window, so the withdrawn-join-phase cite and the `touched_at` mark in its shipped `@outbox` description (now on no relation, `fb8172b`) both stand. **2026-12-07, eighteen days, and the tree moved under the handover:** R1192's `25dc3c3` (`feat!`) retired the carrier's `timedOutTenants` quarantine set that the body's settle description and its Finding 6 rest on (a timed-out entry is now parked as a straggler its worker aborts, and the mutation field scope reads that mark), and edited `OutboxFailureSettleTest`; `d51c1df` stored the outbox keys so the `error_member` CTE its review note counts as one of four places is gone; and `duplicatePinsDoNotGrow` went with R1131's `2715b00`. **2026-12-08, nineteen days at the gate:** its Rejections bullet also leans on `DefaultPageSizeDefectsTest` as the precedent for pinning each stored refusal, and `2322504` deleted that test (a stored refusal reaching `validate()` is no longer restated once per defect code); the precedent its outbox refusals were pinned to is now the fact document alone. **2026-12-14, 25 days at the gate:** lines 325 and 345 describe the DML sites calling the companion "through `outboxHook`" and plan the `ERROR` registration "through the same `outboxHook` seam"; R1228's `f6d5374` replaced that hook with a transaction body the store emits, so the seam the shipped description rests on is gone, and R1256 (Done) and R1263 (In Review) now build further outbox behaviour on the store-emitted body. **2026-12-15:** its handover's Phase 2 sample calls `rowsCreateFilm(keys, env)`, a walk INSERT helper that `095368c` deleted with the walk's INSERT path; add it to the cites to fix. Now 26 days at the gate, and R1263 shipped on top of it this window. **2026-12-24, 35 days at the gate:** `1d1d604` deleted `ErrorMappingsClassGenerator` and `ErrorRouter.matchesSource`. The body's run-time description (the type choice "trying each member in order with `ErrorRouter.matchesSource`") no longer holds: the choice is read from the recorded claim. R1298 records a gap in the same path. **2026-12-29, 40 days at the gate:** `2b5866b` deleted the write methods its phases describe (`buildDmlFetcher`, `buildBulkRecordTwoStepFetcher`, `emitKeysTransaction`, `renderKeyFetch`), and `7657bc2` renamed the generated outbox companions. | **Fix the three cites as part of the In Review -> Done review**, plus the `outboxHook` seam (describe the store-emitted DML transaction body instead), (the reviewer should check Phase 4's description against `ConnectionRuntimeClassGenerator` as it is, not as the plan names it), and have the Done entry say that **R1201** replaces the coordinate-default event name and **R1224** the `SERVICE` success timing, so the changelog does not present either as settled. Give R1224 a sentence naming R1113 as the delivery it amends. |
| **R1160** tests-read-shared-fact-stores | In Progress | **Sharpened 2026-12-10:** three more `test(R876)` commits (`0358c00`, `f35bcf5`, `15c79ea`) moved graphitron-model's and graphitron-lsp's tests onto fact documents and lent stores, a twelfth window with no R1160 commit; and its body still names `intent_type_backing_conflict`, which `ccb2f43` dropped for the stored `TYPE_BACKING_CONTESTED` / `TYPE_BACKING_TABLE_DISAGREES`. **2026-12-09: its migration is being done under R876's scope.** Fifteen `test(R876)` commits this window moved the LSP (`0344d83`, `7d1dd1c`, `9e8c442`), MCP (`0ead519`, `bc81aff`, `f363212`), plugin (`e9bf36e`), sakila-example (`86bf037`, with an inline-capture gate at its count) and graphitron (`042585d`) tests onto fact documents, which is R1160's batch work and `InlineCaptureGateTest` ceilings, while R1160 had no commit of its own for an eleventh window. Its plan still names `CapturedGraphInvariantsTest` as the per-graph population check; `184444f` deleted it, its last check now a key. **Record the delivered batches in R1160's body (or re-scope it to what is left), so the two items stop planning the same migration.** Earlier: **Carried, sharpened.** `ServiceEmissionCensusTest` absent; its `@capability` / `@exemplifies` header vocabulary is not in the tree while the body still uses it. Its plan still lists `GraphCountGrowthGateTest` as a store holding chosen graphs; R1131's `64090f7d8` replaced that test with a plan-reading gate on 2026-11-17. **Sharpened 2026-11-27:** R876 filed the node "No test stands a store up through `GraphitronStore`'s factories" (`cfbc5af`), with a `StoreFixtureScanner` guard and a per-class census (`GraphitronStoreTest`, `JooqCatalogBuildsTest`, `FederationKeyDerivationTest`, ...), and moved `CatalogRecaptureTest` onto the thread's shared store (`5f345ae`). That is the inline-store migration R1160's batches and `InlineCaptureGateTest` ceilings own, now planned from a second item while R1160 has had no commit for four windows. **2026-11-30:** a fifth window without a phase commit; its one commit (`8ba44cf78`) notes that `EmissionCensusTest` still reads the sakila example's schemas inline, now `multitenant.graphqls` too, because R876's `23107b1c8` widened that census. R876 keeps adding inline sites on R1160's ground while R1160 stands still, and R1131 is blocked on it by `depends-on`. **Sharpened 2026-12-01:** now R1131 is doing R1160's migration itself. Alf ruled that a test whose subject writes is lent a pool store rather than opening its own (`2b647c45` adds `FactGraphs.Reader.lend`; `f8868024` rewrites `testing.adoc`'s store-of-your-own list to what survives the ruling), and eight R1131 `test` commits moved the writing cases of `DiagnosticFactsTest`, `WarmStartRefreshTest`, `FactSchemaGateTest`, `TypeBackingPartitionTest`, `DocumentStateCaptureTest` and `PersistentStoreTest` onto lent stores or into stepped documents. R1160's body predates the ruling: it does not know the lend arm, and its batch list still counts those sites as its own. A sixth window with no R1160 commit. **Sharpened 2026-12-02:** its graphitron-model batch 1 lists `StageAnswerAgreementTest` and describes how it was converted; R876's `04ec85c` deleted the test outright (497 lines) with the rule views it compared stages against. A seventh window with no R1160 commit. **2026-12-04:** a ninth window without an implementation commit. **2026-12-07:** `a3749de` rewrote its plan for Alf's 2026-12-05 ruling (no cross-document checks: pins, the duplicate gate and the keystone report retired), but `ServiceEmissionCensusTest`, `@capability` / `@exemplifies` and `GraphCountGrowthGateTest` are still cited, and a tenth window passed without an implementation commit. **2026-12-31:** no commit of its own again. | Refresh when next edited, and **say in R1160's body which item owns the `GraphitronStore`-factory sites** (or record R876's node as taking that slice), so the two ceilings and guards do not race. **Now also**: write Alf's lent-store ruling into R1160's plan, strike the sites R1131 has moved, and decide whether R1131's `depends-on: [tests-read-shared-fact-stores]` still holds when R1131 is the one doing the work, or whether the remaining batches should move under R1131's step list and R1160 be narrowed or discarded. **2026-12-08:** its first implementation commits after ten empty windows landed, four `docs` commits (`9df8a1d`, `39c7787`, `d35692d`, `2454978`) that state where emission is tested and retarget the migration skill off the deleted keystone report; none moves a test, so the ownership question above stands. |
| **R1184** database-policy-gatherer | Ready | **Carried, minor.** Promoted on 2026-11-18; every other unresolved name is a proposal, a PostgreSQL catalog name or an environment variable. One line (setting names checked "against the `SessionState` mount") names the runtime class R1119's slice 8c.2 deleted; session settings are now written by the consumer's `ConnectionSources.mounting`. **Sharpened 2026-12-03:** its family plan (lines 142 and 253) gives each child "a `touched_at` mark" and upserts rows "with the round's `touched_at`"; R876's staging pass retired that form for the store's families (stage, prune per source, merge only what differs; `modeling-discipline.adoc` § sweep). Restate the refresh before implementation. **Sharpened 2026-12-04:** `fb8172b` removed `touched_at` from the last relation that carried it, so the mark its plan gives each child is now a column the store has nowhere. **2026-12-07:** its non-blocking note orders the database gatherer "before `FactCapture.derive`, with a `('derivation', 'database')` edge"; `6da16dc` deleted the derivation gatherer and its `meta_gatherer` rows, so the note names an owner and an edge that cannot exist. Drop the note; the ordering is whatever stage the database gatherer's rows are read from. | Repoint the sentence at `<sessionState>`'s handle type and `ConnectionSources.mounting` at pickup. |
| **R534** record-key-decode-null-write-erasure | **In Review** | **Resolved as a flag; now waiting on a reviewer, eight days on 2026-12-01 with no commit.** The prior audit found it finished in substance and stalled in state. This window it took the release run (`47ab77d`, sis green on `10.0.0-RC58`, the first release containing `ad8d21c`), which answers the snapshot-or-release question; narrowed `CustomerRecordService`'s javadoc so it names no deleted helper (`a8086fe`); and moved to In Review (`e140bfa`). Its body now names `JooqRecordInstantiationEmitter` and `ServiceVerdictCoverageGateTest` only as history ("was deleted"). **Note 2026-12-03:** both sis runs record the class's other three cases failing on "A nested transaction in this field failed", a report R1233 (`90a4483d3`) deleted when nested transactions took savepoints. Not a flag on this item's delivery, but the Done reviewer should expect those three to behave differently on a release containing R1233, and the body's description of them is now history. **2026-12-04:** eleven days at the gate, no commit this window. | **In Review -> Done review by a different session**; confirm the mutation check its Tests section asks for (swapping `BuildEmitter.recordHelper`'s two loops turns both cases red) is recorded in a commit. |
| **R1206** declared-dependency-class-nameable | Ready | **New, light: promoted at 08:13, its premise moved at 11:11.** The plan says the code gatherer reads members only of `PROJECT`, `REACTOR` and `SIBLING` entries (`CodeCapture.REACTOR_ORIGINS`), and its new step reads a declared class that no such entry declares. R454's `0bc0c08` then made a second population read with members: the generated jOOQ catalog's classes, found through `sql_schema`, "in whatever entry carries them, a declared jar as much as a reactor module", in `CodeCapture.memberClasses`, and kept out of every directive arm. So a declared jar is already partly read, by another corpus's decision, under the same `f68eef2` ruling this item's own ruling is. Its Cost section's "`code_method` holds 4081 rows, all `REACTOR`" is the pre-`0bc0c08` figure (16,821 after, per R454's body). | **Refresh at pickup, no reopen**: name `memberClasses`' catalog arm as the precedent and the seat the referenced-classes step joins (the three populations should be one union, not two steps), say whether a schema may name a catalog class at all given the arms exclude them, and re-take the opptak figures after `0bc0c08`. |
| **R454** routine-write-result-shapes | In Progress | **Flag since 2026-12-07 (was a note).** Its slice 1 is blocked on R876's new node (`24332cc`), and R876's other new node, a record class belongs to one table (`d402463`), moves the base-table preference R454's plan spells as `sql_table.record_class_fqn` "of a `TABLE`" (and its `SETOF t` guard) onto one stored fact. **2026-12-07:** slice 4 ("A `@discriminate` interface as a write's data field") locates its crash in "two arms of `graphitron_occurrence_producer_lift_rule`" and plans a fix against that one rule's mutual `NOT EXISTS`; R1228's `36c381f` split the rule into four files, one per way of taking the keys, each reading stored origin facts. Re-run slice 4's reproduction before planning the fix: the crash may be gone or have moved to one file. **2026-12-14:** line 249 places a step of the argMapping readers' Mikado node in `ArgmappingProjectionDefects.unemittableProjections`; `0150330` deleted that class with the last `intent_` views, the store's entry defects now refusing what it reported. **2026-12-28:** the relation slice 4 says the capture dies on, `graphitron_occurrence_producer_lift`, is gone (`fef1157`), and a routine's re-read is now a lift of its own (`ec7e6f3`). All the more reason to re-run the reproduction first. | The author should repoint those passages at the node when slice 1 resumes, and drop the `unemittableProjections` step (it went with `0150330`). |
| **R1217** argmapping-binds-encoded-node-id | Ready | **New, 2026-12-09.** Its plan's step 4 puts its two new refusals "both on the pair, in `graphitron_argmapping_pair_defect`". `811f045` deleted that relation and `ArgMappingPairDefects` on Alf's 2026-12-08 ruling that a defect's details are facts of their own: the pair rules now name the refused entries, `EntryDefects` raises the string's defect once per code, and each entry's reason is a part in `graphitron_defect_detail`. The refusals themselves, and the value-slot fit step 4 rests on, are unaffected. | **Restate step 4 at pickup**: the two codes become arms of the pair rules, their entries the defect's detail parts; no re-spec. |
| **R1119** signed-reference-entities-across-subgraphs | In Progress | **Sharpened 2026-12-09, partly answered.** Its first-client docs draft was rewritten to the form R1207 shipped, so that section is current. Its Implementation section's "Minted keys, stored" bullet still says `graphitron_directive_application_minted` and `graphitron_directive_application_arg_minted` read the minted keys; `97ad6b2` deleted both union views, and a minted key's application is now `graphitron_directive_application_node_key`, a subtype written by the `federation-applications` stage. **2026-12-08: its live sections describe a form R1207 retired.** Slice 8e.3 shipped (`985d185`), and what its body says remains is "the issue-side audit line and the tenant-part ruling"; the composition check and the docs move went to R1207. In the same window R1207's `a58fde8` and `6c65168` (`feat!`) took out the voucher's lookup part, `@accept(key:)`, `graphitron_accept_key`, `graphitron_ast_accept_entry`, `graphitron_voucher_member`, `VoucherMembers` and `VOUCHER_MEMBER_NOT_SCALAR`, all of which R1119's design and slice sections still describe as how the voucher works (it records its own slice 8c and 8e.3 removals, but not these). The tenant-part ruling also overlaps **R1239** (Backlog, new: lift `VOUCHER_ACCEPT_WITH_TENANT_COLUMN` and route a vouched entity by tenant and voucher). **2026-12-21: one of its design rules was reversed under it.** Its Implementation section says "the graph's `@accept` fields share one vouched-for shape, names and column types, differing shapes refused (`VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS`), so the record has one set of components", and its *Rejections* list carries the code. R1275's `d000835` (`feat!`, In Review) lets accepting types vouch for differently shaped values, holds each open vouched set under its row's class (`ae1d2d0`) and deletes the code, its rule arm and its page; R1275's *Signed off* item 2 also amends R1119's rejection of a sealed `ConnectionKey` for builds that accept vouchers, so R1119's key-record passage is overtaken twice. **2026-12-22: the R1275 half is answered.** R1275's Done commit (`512df71`) marked the one-shape rule, the retired code and the record-shaped key as superseded in this body. The R1207 retirements are still unrecorded. | **Close out rather than re-spec**: land or move the two leftovers (the tenant-part ruling to R1239 if that is where it now belongs), add the R1207 retirements to its retired-vocabulary list, and take the Done gate with a reviewer told to read the design sections against R1207 as delivered, **and against R1275, now Done** (done for R1275 in `512df71`). |
| **R1236** docs-state-the-prune-as-the-one-write-mechanism | Backlog | **New, 2026-12-08, minor.** Twice names `code_graph_class` as the relation that shows every relation is staged (lines 25 and 41). R876's `37a9859` replaced it with `code_classpath_class` and four siblings (`code_classpath`, `code_classpath_entry`, `code_classpath_reading_entry`, `code_graph_classpath`), each staged and pruned, and classpaths no graph names are deleted. Substance intact. | Repoint both cites at `code_classpath_class`. |

**C.6 Reference drift from the 2026-11-27 to 2026-11-30 window (carried; none of the four touched), one note from 2026-12-02, three from 2026-12-03 (R609, R923, R1099) one from 2026-12-04 (R895), one from 2026-12-07 (R1193) and one from 2026-12-09 (R598).** Substance intact in each; one or two lines to fix.

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R669** renderer-test-code-string-sweep | Backlog | Besides the C.4 baseline test, it cites `ScatterLookupByIdxTest` as the reflective-invocation model to follow, deleted with the walk's root lookup chain (`61cd825db`), and quotes `filmByIdInputRows` / `filmByIdInput` assertions as its examples, deleted from `RootLauncherRendererTest` in the same commit. The test still has 33 `contains` calls, and `RootLauncherRenderer` lost 88 lines this window as R876 moves root families to `RootReadEmitter`. | **Re-count against the test as it is, and hold until R876's root flip finishes**: if `RootLauncherRenderer` is deleted, the test goes with it and the item can be discarded into that deletion. |
| **R550** quarkus-arc-removal-flake | Backlog | Says the goal runs in the `build` job "that `docs-build` and `docs-deploy` depend on"; R1131's `d3ee0c5d6` retired `docs-build` (the `build` job renders the site itself). | Drop `docs-build` from the sentence; the flake's blast radius on `docs-deploy` is unchanged. |
| **R944** read-cost-budget-floor-is-a-machine-fact | Backlog | Same cite: "`docs-build` and `docs-deploy`, which are gated on the `build` job, have been *skipped*". | Same fix. |
| **R1226** frame-emitter-routed-connection-unit-tier | Backlog | **New, a note.** Wants `FrameEmitterTest` to compile and call a root "frame" rendered with `Connection.Routed`. Filed at 11:31; at 21:11 Alf ruled "frame" is not graphitron vocabulary and the generated fetcher is the interface to graphql-java (`d96d1ff`), and R1228's plan renames the frame classes for the fetcher, letting them take the walk's `FetcherEmitter` name (`f14011c`, `38d01f7`). `FrameEmitter` and `FrameEmitterTest` still resolve today. | Retitle off "frame" and name R1228's rename node, so the test lands under whatever name the emitter has by then; the unit-tier goal itself is unaffected. |
| **R609** capture-load-residuals | Backlog | **New, 2026-12-03.** Its first residual ("a declined decode leaves no semantic-stratum record") is about `GraphitronFactCapture`'s decode arms and `graphitron_undecoded_argument_entry`, both gone: the registry decode was deleted whole (`f3a62169d`). 5 of its 12 backticked names are `grep`=0 (`GraphitronFactCapture`, `captureFacts`, `graphitron_undecoded_argument_entry`, `graphql_duplicate_declaration`, `jvm_class`). Last edited 2026-08-10. | **Drop the first residual and re-derive the other three** against the staged store; discard if none survives. |
| **R923** grain-declares-its-corpora | Spec | **New, 2026-12-03.** One plan step reads "`GraphitronFactCapture`'s expansion path" to decide which corpora the expansion grains declare; the class is deleted (`f3a62169d`), and `MetaGrainCorpusTest` (proposed) aside, its other names resolve. Last edited 2026-09-05. | **Update the reference** to the macro-expansion stage that now owns the expansion grains; the rest of the plan stands. |
| **R1099** input-navigation-through-output-fields | Spec | **Note, 2026-12-03** (already in §B.2 for its `intent_` cites): its new relation is "marked and swept by `touched_at`", the form R876's staging pass retired. **2026-12-04:** `touched_at` is now on no relation (`fb8172b`). | Fold into the §B.2 re-spec: state the relation as staged and pruned by its owning stage. |
| **R895** author-surfaces-filter-minted-types | Backlog | **New, 2026-12-04; stale since 2026-10-09 and missed by every prior audit.** Its premise sentence says the minted Connection types "now live in `graphitron_minted_type` and `graphitron_minted_field`, separate from the transcription ... and a union view resolves the two". Both relations went with `102af02` ("the macros are one mint"), and the last comment naming one with `4a8a433`. The point it rests on still holds in a different shape: the provenance is a row, now the `origin` column (`AUTHORED`, `MINTED`, `FEDERATION`) on the graphitron element anchors that macro expansion owns. The four LSP classes it names (`ArgNameCompletions`, `SdlTypeUsages`, `SdlDescriptions`, `DiagnosticFacts`) all resolve. Last edited 2026-08-31. | Repoint the premise sentence at the `origin` column; the four per-surface decisions it owes are unaffected. |
| **R1193** outbox-error-tenant-timeout-end-to-end | Backlog | **New, 2026-12-07.** Its goal says the old connection "is aborted at settle" while the failure message goes out on a fresh one. R1192's `25dc3c3` changed that path: a time-out marks the entry, takes it out of the map and parks it as a straggler which its worker aborts when it returns, and the mutation field scope reads the mark; `timedOutTenants` is gone. The test it wants is still owed (only `OutboxFailureSettleTest` pins the path, over fake JDBC), and R1192's rule that a fan-out under a mutation field holds its leases is exactly the fixture shape it describes. | Restate the abort as R1192 left it, and name `25dc3c3` as the carrier change the end-to-end test now exercises. |
| **R598** mcp-degradation-message-tool-prefix | Backlog | **New, 2026-12-09.** Cites `PagedTotalOverBuildTest.everyPagedToolLeadsWithTheUnpagedTotal` as the pin for "the total before paging"; `e9bf36e` deleted the class with the plugin's MCP cases, and the first-line total is now pinned in `graphitron-mcp` by `DiagnosticsToolWarningsTest.theFirstLineCarriesTheUnpagedTotal`. | Repoint the cite; the prefix question is unaffected. |

**2026-12-09:** the window's five new items are clean (R1241 to R1245, see "What changed"). **R1131** (In Progress) has one stale clause, a note rather than a flag: its plan's step 2 says five LSP classes, `SourceCadenceHoverAndDefinitionTest` among them, "hold a store of their own" until R876's source-roots node is done; `0344d83` moved the LSP tests onto the shared population and deleted that class, so the list should be re-counted when step 2 is next touched. Its three new steps (44 to 46) name live classes. **R1099** (Spec) handed its `intent_` node-key chain to R876 and R1228 (`95b4af4`), which narrows but does not clear §B.2. **R717** (Backlog) was checked against R1228's handed-path lift (`4846ca9`) and is untouched: the new arm is kept disjoint from the routine re-read arm its subject is. **2026-12-08:** the window's new items are clean: **R1237** (Spec, `discriminated-participant-subqueries-gated-by-row`: `DiscriminatedTableFragments`, `LauncherCommands.crossTableTerms`, `ParentColumnEquals`, `ProjectionUnitRenderer` and `ProjectionEmitter` all resolve; its review round 1 is its own business), **R1239** (Backlog, `vouched-entity-in-multi-tenant-build`: `VOUCHER_ACCEPT_WITH_TENANT_COLUMN` resolves) and **R1240** (Backlog, `minted-page-info-shareable-in-federation`: the two fixtures' hand-declared `PageInfo @shareable` it names are there). **R1207** (now In Review) records its own retirements. **R298** (`rover-graphos-integration`, Backlog) gained a "partly in place" note for R1207's Rover composition step (`a28e29b`) and is clean. **R1205** (Spec) was repointed by `1d995ad` and still carries the older stale premise recorded in observations 1 and 7. **2026-12-07:** R1236 (Backlog, new; one cite since, §C.5) and R1235 (now In Progress) are clean, as was R1192 (Done since). R467 (`upgrade-graphql-java-26`), R1119 and R1131 are clean (R1131's 13 commits in the 2026-12-07 window
updated its own body and the deleted-gate passages of R876 and R1160; R1119 had no commit for a seventh window;
its `graphitron_element_authored` cite, a view `05da36add` staged away, is in a design note recording
what stood). **A note on R1119, 2026-12-04:** three passages cite `ClassificationDomainCapture`, which
`4a8a433` deleted; two are slice history, but one ("`FactCapture.derive`, through
`ClassificationDomainCapture`, reads the ...") describes a live read path in slice 8e's account. Repointed
at `graphitron_type_schema_reach` with slice 8e.3 (`50cb742`), resolved; R1119 is now in §C.5 for R1207's retirements. **The 2026-12-04 window's newly promoted items:** **R1107** (Ready) is still clean; **R1232** (Ready) has one line in the table above; **R1230** went Done. **The 2026-12-03 window's new items were clean:** **R1230** and **R1231** (Done since), the
two halves of GitHub issue 592; **R1232** (then Spec, its wait on R1228 stated in its own plan; its line
naming "the separately filed R1234" as discarded has no changelog line to point at, §D); and **R1235**
(Backlog). R1228 (In Progress) is under its own review history and is not audited as a staleness
subject. R1137,
clean until now, moved to §B.3 on Alf's second-defect ruling. The 2026-12-02 window's new items are
clean: R1223 (moved to §B.3 on 2026-12-07: half delivered by `eed97f7`), R1225 (moved to §A on
2026-12-08: R1207 removed the voucher's key decode), **R1227** (Backlog, `titletitlecase-test-races-concurrent-film-writes`: the test case it names
resolves); R1226 has a note in §C.6. The prior window's
**R1219**, **R1221** and **R1222** are still clean, as is **R1217** (Ready). R1207 went to In Review and R1208 was discarded into it, both on 2026-12-07. The earlier windows' **R1203** (`regenerate-after-edit-participant-merge-duplicate`) is
still clean, as are the carried Backlog items R1186,
R1192 (Done since) and R1193 (moved to §C.6 on 2026-12-07: R1192 retired `timedOutTenants`), R1196 (`GlobalRead`, `DefaultSource`, `dslDefault` and
`GraphitronConnectionInstrumentationGenerator` all still resolve; the `@globalData` removal,
`a45a9f590`, deleted the marker ladder that fed the split but kept the split itself, so the fold it asks
for is still owed and now has one fewer reader), R1198 (no tree names), R1200 (moved to §B.3 on 2026-12-07: R1125 was discarded into R876 and `graphitron_defect` answers its open question), and **R1201** (`outbox-events-are-schema-types`: its
`depends-on` edge to R1113 is live, and its unresolved names are Apollo grammar terms and proposals).
R1099, R1201 and the routine items that write `$source.<column>` in an `argMapping` are untouched by the
retirement of the `$source` *field* sigil (`f67e17b`), which was `@field(name: "$source")` on a payload's
data field. R505 (`tenant-index-parent-row-routing`) is current. R1181
(`infinity-in-a-date-or-timestamp-order-column`) names `ColumnValues.writtenByDatabase` and
`ConnectionHelper.cursorTexts`, both present. R1119 cites `TenantId`, `SessionState`, `mountCauseFinder`,
`rejectedIdentity`, `@defaultTenant`, the rest of its slice 8c removals and the field-level voucher marker
(`issuing_field`, `VOUCHER_FIELD_REPEATED`, `VOUCHER_ISSUE_ABSORBS_NOTHING`) only in its rulings, slice
table and retired-vocabulary list; R1131 and R876 cite `GraphCountGrowthGateTest` only in progress notes
recording its replacement; that is history, not drift.

**2026-12-10:** no item was filed. One note: **R619** (`emitted-carrier-binding-consumer-consolidation`, Backlog) says the emitted-carrier arms' provenance is consumed "only by `describe()` and the multi-producer rejection"; `1354769` deleted the walk's multi-producer rejection (`RecordBindingResolver` now leaves a disagreeing type unbound), so `describe()` is the one consumer left. Action: **drop the clause at next edit**; the consolidation itself still stands, `RecordBindingResolver` and `FieldBuilder.classifyChildFieldOnResultType` being in the tree. **R754** cites `SUBJECT_KIND`, which left the tree with `lint_violation`; its own `SUBJECT_KIND` is a consumer's jOOQ column in an example, so it is not drift.

**2026-12-11:** the window's eight new board items (R1246, R1248, R1251 to R1256, R1258) were read
against the tree; only R1252 is flagged (§B.3). R1256 (In Review) declares its retired vocabulary and its
DML deferral names the R1228 node that lifts it. R1248 now `depends-on` R1255, which is right: its own
measurement showed the in-memory store regressing on two of three subjects until a cold capture is cheap.
R1255 and R1248 both price capture cost beside R1131 (In Progress); both name it, and R1255 draws the
line explicitly (H2's cold planning statements stay R1131's; R1255 claims only what a warm store skips).

**2026-12-14:** the window's seven new board items (R1259 to R1265) were read against the tree and
are clean; every code name they cite either resolves or is one their own plan introduces (R1259's
`locatedOn`) or a consumer schema's (R1263's Opptak types). R1262 anticipates R1228's `47826d2`, which
landed `@tenant` routing for a Query-root `@routine` the same day, and keeps the `$tenant` retirement for
itself. Six carried or unflagged items cite a name that went this window; none of them loses its
substance, so each is a cite repair at next edit:

* **R662** (`routine-chain-ordering-spans-nodes`, Backlog, **new flag**): its "the emit side is
  already ready" paragraph names `RootLauncherRenderer.routineBody` as where the routine local and
  terminus alias are in scope; `00e4468` deleted that method, and R1228 now renders Query-root routine
  reads from the store (`7e96ee5`, `a56dac5`). Action: **repoint the emit-side claim at R1228's
  routine nodes**, which own the emission now; the design fork (how a column names its node) is
  untouched.
* **R720** (`routine-binding-prose-names-the-directive`, Backlog, in C.4): of the four stale `@table`
  passages it lists, the `RoutineResolution.java` javadoc is gone with its file (`RoutineResolution`
  deleted this window), and `GraphitronSchemaBuilder.unsupportedFacetCarrierReason`, cited as the
  precedent sweep, went with R1246's `c5ae1a8`. `QueryTableField` and `RoutineDirectiveResolver.bindReturn`
  still resolve. Action: **strike the `RoutineResolution` passage and the precedent clause**; the rest
  stands.
* **R66** (`rejection-string-carrier-widening`, Backlog, B.1): step 5 migrates `TypeBuilder`'s
  key-column misses onto `Rejection.unknownNodeIdKeyColumn`, which `0150330` deleted (the store's
  `NODE_ID_KEY_COLUMN_*` defects refuse those now). Adds to the B.1 re-spec: **drop step 5's first
  bullet** when re-baselining.
* **R454** (In Progress) and **R1113** (In Review): see their §C.5 rows.
* **R881** (`write-carriers-never-read-column-nullability`, Spec, B.3): its plan puts the not-null
  pre-step "the way `outboxHook` renders store-side outbox behaviour there" and says "the hook goes when
  DML emission reads the store"; `f6d5374` is that event, a DML write's transaction body emitted from
  the store. Action: **re-place the pre-step in the store-emitted body** in the same revision B.3 asks for.

**2026-12-17:** the window's six new board items (R1271 to R1276) were read against the tree. **R1271**
(`field-slot-fill-type-column-grain`) and **R1272** (`error-extra-fields-construct-prose`), filed by
R1266's Done, are clean. **R1273** (`defect-prune-by-stage-and-kind`, Spec) is clean: the one
unresolved name, `outbox/graphitron_outbox_configuration_defect_rule.sql`, is the file it creates.
**R1274** (`joined-table-interfaces-from-the-store`, In Progress) is clean: the participant codes and
relations it does not find are the ones it plans, the `sis` names are the consumer's, and its retired
vocabulary is declared. **R1275** (`vouched-for-shape-per-accepting-type`, Spec) is clean (the
unresolved names are consumer types and its proposal). **R1276** (`name-to-member-decided-once`,
Backlog) is clean, and its relationship to R876's new `graphitron_field_value_source` (`506e5a2`,
which settles name-to-member for output fields: a `LIFT` field is never a member read) is stated in
its reframe (`0ee1657`). **R1129** (In Review) cites `Row.onlyBegin` as "today", which its own
delivery removed; that is the reviewer's to judge.

**2026-12-15:** the window's three new board items (R1266 to R1268) were read against the tree and
are clean. R1266's `CONSTRUCT_SOURCE_UNSUPPORTED`, `ConstructEmission` and `ErrorFieldRead` resolve,
and `LITERAL_SITE_UNSUPPORTED` is a code its own plan introduces; it builds on `@construct`, which R1232
(In Progress) owns, and states its relation to R1228's error-wiring node, so the missing `depends-on`
edge to R1232 is a nicety, not a flag. R1267's `FACETED_CONNECTION_UNSUPPORTED`,
`FACETED_ROUTINE_CONNECTION_UNSUPPORTED` and its fact document resolve, and its `depends-on` R1246 is
right (R1246 is In Review). R1268 cites no code name; its first consumer overlaps R509, see R509's row in
§B.3. Cite repairs found by this window's name sweep are folded into the rows of the items they hit:
**R881** (§B.3) and **R1113** (§C.5) sharpen, **R420** moves to §B.3 with R419, and **R92**'s
`buildMutationInsertFetcher` / `buildMutationUpsertFetcher` cites are now gone too, which only confirms
its §B.3 row.

**C.7 Items no earlier audit mentioned (2026-12-22).** Substance intact in each; the cite is what drifted.

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R602** input-object-directive-locations | Backlog | Quotes the comment on `graphitron_table_entry` as the store's stance and names `graphitron_record_entry`; the first is now `graphitron_ast_table_entry`, and the second has no table of that shape. Both directives still declare `INPUT_OBJECT`, so the decision is still open. | Repoint the relation name and refresh the two line cites. |
| **R908** advisory-input-outside-the-store | Backlog | Says the session-state advisories read `store_graph_session_mount` and `_unmount`; both are gone, and that advisory is now the stored warning `SESSION_STATE_MISSING` (`bd4c183`). Its subject, the dependency-version advisory reading an input no relation holds, is unchanged. | Rewrite the "three of four producers" paragraph; the case is stronger for it. |
| **R968** partition-selectivity-declaration-has-no-instrument | Backlog | Its last remaining evidence, `RefreshPlanStatisticsTest`, is gone too. The declaration it questions still stands in `GraphitronModelStore`. | Say that no evidence is left, and measure once on a consumer-scale store; remove the declaration if nothing moves. |
| **R974** ordinals-follow-the-row-number | Backlog | Counts fourteen `.minus(inline(1))` calls across the capture classes; seven lines match now, all in `GraphQLAstCapture`. | Re-count, in the rule files as well as in Java, before specifying. |
| **R1037** reference-key-rides-inverted | Backlog | Says the store models the two directions as `sql_constraint_hop.fk_on_from`; that relation is gone. | Repoint at the relation that states a key's direction today. Read it with R1280, which is about the direction of a self-referencing step. |
| **R103** lift-jooq-column-defaults-onto-inputs | Backlog | Cites `buildPerCellValueList` and its sibling as the runtime half; both are gone, and an INSERT leaves an absent field out of its column list. | Restate the runtime sentence; the schema-side proposal is unaffected. |
| **R716** mcp-boundary-guard-generator-package-coverage | Backlog | Lists four generator packages outside `rewrite.`; `emit` is now a fifth, and `graphitron-lsp` has a guard of the same name and the same blind spot. | Add both; one fix should cover the two guards. |
| **R845** live-trigger-rows-become-worked-examples | Backlog | One of the rows it takes describes `@sourceRow`, a directive that is gone, and its sequencing waits on R682, discarded into R876. | Strike that row and repoint the sequencing at R1228; settle it with R842 (§B.3), which takes the other half of the same page. |

**C.8 First read 2026-12-23.** Substance intact in each; the cite is what drifted.

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R574** table-on-input-deprecation-sweep-residuals | Backlog | Its first bullet is done (the unused import is gone) and its last was already struck. | Strike the first bullet; the two documentation sentences remain. |
| **R1294** broken-one-row-condition-fails-the-field | Backlog | **Half delivered, 2026-12-30.** An inline read of one object now fails when its path gives two rows (`5b375cf`), as the batched reads already did. An inline **scalar** still answers any one of them: its subquery is capped at one row, and `Film.soleActorFirstName`'s test accepts either of two names. Its "Today" paragraph and its note on R1274's landing 7i (Done) are both out of date. | **Narrow to the inline scalar**, recording `5b375cf`, and check a one-row `@routine` child when R1228 takes that node. The open question of failing one field rather than the statement is now only about scalars. |
| **R631** graph-ownership-preamble-one-site | Backlog | Both classes it names moved to `graphitron-model`. The duplicate rule is still there. | Refresh the two paths. |

**C.9 First read 2026-12-28.** Substance intact in each; the cite is what drifted.

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R994** manual-nodeid-list-argument-at-service-parameter | Backlog | The list example it asks for is still missing from the section it names. But the rule it would document changed: a one-column key no longer lands as the column's own type, only as the node's record or a tuple, and one column is asked for through `argMapping`. The section also lists three refusals now, not two. | Rewrite the goal's rule sentence before writing the example, or the manual will contradict itself. |
| **R1276** name-to-member-decided-once | Backlog | Its list of readers was refreshed on 2026-12-27, and one of them, `graphitron_occurrence_producer_lift_candidate_rule.sql`, was renamed that evening (`fef1157`). | Rename it to the source key's candidate rule. The item already tells the implementer to search again. |
| **R657** list-cardinality-service-batch-key | Backlog | Says the walk rejects several keys per parent "at classify time" under a child `@service`. The store does it now, as `MANY_KEYS_INTO_ONE`. | Name the code; the missing design is unchanged. |
| **R1205** unrouted-nodeid-under-field-level-override-refused | Spec | **Confirmed open, 2026-12-28**: an `argMapping` spelling of its example is accepted by the store and refused by the walk, "no one foreign key joins 'film' and 'actor'". Its plan says the store's rule is "not yet a file of its stage"; it is one now, `graphitron_occurrence_node_id_landing_entry_defect_rule.sql`. The rule for an id of an interface or union already reads the override as the item proposes (`d4edad2`). | Fix the location, and name that sibling rule as the precedent. |
| **R359**, **R702** (`column-sqlname-comparison-case-guard`, `exact-catalog-name-comparisons`) | Backlog | Two items about the same comparisons with opposite defaults: R359 would make them all ignore case, R702 would make them all exact. The one case-sensitive line R359 calls the live defect has left `GraphitronSchemaValidator`. | **Discard R359 into R702.** Most of what R702 lists is walk code R1228 deletes, so count again after that. |
| **R586** exemption-taxonomy-arm-census | Backlog | The unused arm `HarnessSingleCatalog` is still there, but `RewriteContext`, whose slot was to fill it, is gone. | Delete the arm; the reason to keep it left with the class. |
| **R207** design-doc-implementation-conformance-audit | Backlog | Cites `docs/argument-resolution.adoc`, which moved to `docs/architecture/reference/`, and an example from code since rewritten. | Repoint it, and leave out pages about the walk. |

**C.10 From the 2026-12-29 and 2026-12-30 windows.** Substance intact in each; the cite is what drifted.

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R1110** single-field-over-to-many-path-returns-arbitrary-row | In Progress | **Planned twice since 2026-12-29.** Its second landing refuses, at build, a single field whose path reaches several rows (`SINGLE_VALUE_PATH_TO_MANY`). R1228 filed the node "A single child down a path that can reach two rows is refused at build" for the same refusal (`f4ca2e7`) without naming R1110, though another of its nodes does. The rules differ: R1110 accepts a field where the author wrote a `@condition`, by ruling, and the node's text accepts only a path to one row or identifying lookup keys. Also, its table of what a request answers today is out of date in four of five rows: an inline object fails, a union over several tables fails where two types have a row, and `LiftEmitter` and `buildTableInterfaceFieldFetcher` are deleted. Only the inline scalar still answers an arbitrary row. **2026-12-31:** the node is still open and still does not name the item. Of the tests its plan lists, `MultiTableChildReferenceForPipelineTest` and `MultiTableOrderingLoweringTest` are deleted, the second with the one field it says `DEFAULT_ORDER_ON_SINGLE_VALUE` meets. | **Make the R1228 node point at R1110**, which has the reviewed plan and the rulings, and hand it the node's one addition: moving `Film.soleInventory` and `soleInventoryInline` to a defect document. Rewrite the table, recording `fd9d8df`, `5b375cf` and `5d05444`. Drop the two tests from the plan. |
| **R1167** error-dispatch-matches-graphitron-9 | In Review | "The callers of `claim`" lists `ErrorDispatchFragments.outcomeArm`, reached through `ChannelCatchArmEmitter`. `2b5866b` deleted both, with the walk's write fetchers. **2026-12-31:** `ErrorTypeFetcherClassGenerator`, named three times, is `ErrorTypeEmitter` since `689c73d`. | The reviewer should read that paragraph as history: every caller is now an emitter of the store's. |
| **R1253** participant-one-hop-reference-special-case-retired | Backlog | Lists `DiscriminatedQuery.CrossField` and `StepColumn` among what goes. `0dd0885` deleted that class; the same columns are read by `DiscriminatedPageQuery.crossColumns` and carried by `RootQuery.Participant`. | Repoint the scope paragraph. The relation it retires is still there. |
| **R145** mutation-cardinality-safety-upsert | Backlog | Plans to lift a refusal in `MutationBulkDmlRecordField` and add an UPSERT branch to its emitter. `2b5866b` deleted both. | Rewrite as an UPSERT emitted from the store beside `InsertEmitter`; the design question, which unique key is the conflict target, stands. Read with R1000. |
| **R245** wire-condition-emit-on-mutations | Backlog | Its three write leaves are gone from the tree now, not only unreached. | See §C.1: restate as lifting `READ_SURFACE_ON_WRITE` in the store's UPDATE and DELETE. |
| **R1160** tests-read-shared-fact-stores | In Progress | Lists `LiftEmitterPipelineTest` among converted tests; it is deleted. Another window with no commit of its own. | Drop it from the count when next edited; the ownership question in §C.5 stands. |

| **R1242** vouched-read-of-polymorphic-and-service-fields | Backlog | **New, 2026-12-30.** Says a union's or interface's types each run a statement "which the walk does not yet run on the vouched key". Lists and single records are the store's load since `e07513b`; only connections are the walk's. | **2026-12-31:** connections are the store's too (`61a5c3b`) and `MultiTablePolymorphicEmitter` is deleted (`28f33cf`), so nothing here waits for the walk. Restate the Goal's second sentence for the store's load alone. The goal stands. |
| **R1119** signed-reference-entities-across-subgraphs | In Progress | **New cite, 2026-12-30.** Names `SERVICE_CONNECTION_UNSUPPORTED`; the code is `SERVICE_CONNECTION` since `0b6e2b5`, and is a rule, no longer a deferral. | Rename it with the §C.5 edits. |
| **R1232** construct-builds-a-type-from-the-current-context | In Progress | **New, 2026-12-30.** Its December count of what holds `Sak` back lists three `NARROWED_LIST` children. That reason is gone (`d0d9fa4`), as are the inline children joined by a condition. **2026-12-31:** it cites `projectionFlip().nesting(...)` and `ProjectionEmitter.nestingFetcher`; both are gone, and `NestingFetchers` renders those fields (`ad9278c`). The check that every construct is reached moved to `ConstructEmission` (`76fcf1b`). | Count again before the last step; the item already plans to for two other types. Repoint § Sequencing and § Emission at `NestingFetchers`. |
| **R521** generated-output-hygiene-sweep | Backlog | **New cite, 2026-12-30.** Its example `decodeCustomerKeysOrThrow` in `StoreFetchers` is in no source any more. **2026-12-31:** its bullet on `outerIdx` in polymorphic reads describes a deleted emitter. | Take a fresh example when the §C.1 bullets are struck. Strike that bullet. |

**C.11 From the 2026-12-31 window.** Substance intact in each; the cite is what drifted.

| Item | Status | Stale cite | Action |
|---|---|---|---|
| **R1279** long-lived-connection-cursors | Backlog | Its newest paragraph says a root connection over several tables keeps its own cursor and refuses a 9.4 one, and that this will be brought in line. That happened the same day (`28f33cf`): the root issues and reads 9.4's cursor, in 9.4's order. The paragraph before it, on the walk's order, describes deleted code. | Replace both with one sentence. What remains is a stated order over several tables, which has a cursor of its own, and the author's marker the item is about. |
| **R1205** unrouted-nodeid-under-field-level-override-refused | Spec | Two names in its plan are gone: `collectNestedNodeIdResolutions`, one of the resolver's five callers, and `firstMixedContract`, whose refusal it says must stay (`b13bc11`). The refusal the item removes still stands. | Count the callers again and strike the `firstMixedContract` bullet before the Spec review. Take the §C.9 edits with it. |
| **R1107** fk-ambiguity-resolved-by-node-key-columns | In Progress | Its walk-side guard, `NodeIdParticipantRoutePipelineTest`, "stays green unchanged"; it is deleted. | Point the guard at the fact document for `film` and `language` that the same section asks for. This is one more reason to land the rule in the store alone. |
| **R1111** routine-source-column-strips-generator | Backlog | The helper it would reuse, `MultiTablePolymorphicEmitter.buildWithoutGeneratorHelper`, is deleted. The faulty read in `RoutineCallEmitter` is still there. | Name the generated `ConnectionHelper.withoutGenerator`. The fix is smaller for it. |
| **R816** routine-write-reread-drops-first-hop-condition | Spec | It argues that two other sites already refuse this shape for good, so a routine write should too. The first of them, `FieldBuilder.classifyParticipantRoute`, is deleted, and the store's `PARTICIPANT_FIRST_HOP_FILTER_UNSUPPORTED` calls the shape there "not generated yet". | Drop that argument in the re-spec §B.2 asks for. The item's own reason, that the routine cannot be run a second time, stands without it. |
| **R447** routine-chain-fetch-form-breadth | Backlog | One of its four extensions names the `InterfaceField` seam, deleted by `e45f50c`. An inline child whose path calls a routine is rendered from the store since `a627268`. | Take both with the restatement §C.1 asks for. |


## D. Structural

- **New, 2026-12-31: three more breaking commits have no changelog line, all R1228's.** With the thirty-two
  carried below that makes thirty-five. Each has a `BREAKING-CHANGE:` footer to copy from:
  - `28f33cf`: a root connection over several tables no longer reads the cursors it issued before, and its rows
    come in another order. A single value over several tables fails on a second row. **This one matters
    most**: no build error warns of it.
  - `fef2ed1`: a path element whose key or table does not exist, or whose key does not lead to its table, is
    refused, where the contradicting name was ignored.
  - `f87bf1c`: a page of a global table below a tenant's row is read with no tenant, and two shapes are refused.

  The window's fourth from R1228, `cd674a4` (lookup keys), has a full line, but it does not begin with
  `Breaking:`. The fifth, R1302's `ea7b509`, owes its line at Done. Recommended action: **write the three
  with the ten below.**
- **New, 2026-12-31: a child connection's cursor changed with neither a `!` nor a line.** `61a5c3b` gives a child
  connection over several tables Graphitron 9.4's order and cursor. A cursor an earlier release candidate
  issued there may no longer read. Recommended action: say it in the same line as `28f33cf`.
- **Carried from 2026-12-30: ten more breaking commits have no changelog line, all R1228's.** With the twenty-two
  carried below that makes thirty-two. The window's eleventh, `5b375cf`, has a full line, but it does not begin
  with `Breaking:`. The ten:
  - `94307f1`: a payload `ID` with a path of its own is no longer answered as the written row's id.
  - `c6694b6`: a condition on the path, or `@lookupKey`, on a field read off a service's object is refused. Its
    filters now apply, where they were ignored.
  - `d0e067e`: four shapes that were read wrongly or ignored are refused.
  - `83e37be` and `c487fea`: two reads from a tenant's rows to a global table are refused.
  - `2fe77ae` and `ee7d249`: an order on a list a `@service` or an `@externalField` hands over is refused.
  - `a2de34d`: a `@mutation` outside the mutation root is refused.
  - `910d64d`: `@scalarType` on a built-in scalar, and a list bound to a child routine's single-value parameter,
    are refused.
  - `0b6e2b5`: `SERVICE_CONNECTION_UNSUPPORTED` is renamed `SERVICE_CONNECTION`.

  Six carry a `BREAKING-CHANGE:` note to copy from. `94307f1`, `d0e067e`, `83e37be` and `2fe77ae`
  have none, so their message body has to be read for it. Recommended action: **one R1228 commit writes the ten.**
- **Carried from 2026-12-30: three commits change what a request answers, with neither a `!` nor a line.** No build error
  warns of any of them. `e07513b`: a filter on a child over several tables now applies, where it was dropped.
  `d94cf09`: such a list is ordered by type name and then key. `5d05444`: a single record with rows of two types
  fails, where the first was answered. Recommended action: a `Breaking:` line for the three together.
- **Carried from 2026-12-30: R1274 left the board owing breaking lines.** Its Done line describes `dc5e57e` and
  `a675653`, but does not begin with `Breaking:`; `99f0c50` (a split child under a table with no primary key) is
  not in it. No item is left to write them. Recommended action: put them in the same commit as the ten.
- **Carried from 2026-12-30, minor: R1228 cites its largest landing by a hash that is not on trunk.** `e13b747abb`
  appears where the commit is `5b375cf30`, the same change after a rebase. Recommended action: replace it
  before the branch it came from is deleted.
- **Carried from 2026-12-29: two discards left no changelog line.** R1306 (`da2248b`) and R1300 (`f81ce68`) were
  deleted with a README change only; the changelog's one edit this window is its id counter. Recommended
  action: **add both Discarded lines**, R1306 naming R1228's node and R1300 naming `LIST_OVER_ONE_VALUE`,
  `MANY_KEYS_INTO_ONE` and `ROUTINE_READ_PAYLOAD_IN_A_LIST`. R1234, R1185 and R1189 are owed the same
  (below), so one commit can take all five.
- **Carried from 2026-12-29: twenty-two recent `!` commits have no `Breaking:` line.** Six of them, each with a
  `BREAKING-CHANGE:` footer to copy from:
  - **R1228:** `fd9d8df`: a single-valued child whose path reaches several rows for one parent fails instead of
    answering one of them. **This one matters most**: no build error warns of it. `865007e`: an id in a
    write's payload reached along a path is refused, where it answered null before.
  - **R1274:** `dc5e57e`: `$parentKeys` is refused where the path leaves the parent by another key than the
    primary one. `99f0c50`: a split child under a table with no primary key is refused where the path's first
    step carries a condition.
  - **R876:** `83e64aa`: `SESSION_BINDING_TYPE_MISMATCH` is retired for `PARAMETER_MISMATCH`. `5e4e6a5`: an
    input object taken as a `Map` or `Object` is refused at every `@condition` and `@service`; the commit
    counts three methods in FS main that must change.

  **Seven more commits refuse schemas that could build before, with neither a `!` nor a line**, though the
  convention marks a breaking change with one: `8183663` (a node whose own id reads a column), `4911df1`
  (a declared connection of another shape), `fdf1baa` and `4f0cb5a` (a primitive bound to a nullable value),
  `7c6e94a` and `e9175ea` (an argument, a condition or another claim beside `@pivot`) and `825e255` (a
  `@table` interface with a member on another table). Four of the messages report a scan of FS that found
  none affected; the two `@pivot` ones and `825e255` report no scan. Recommended action: a line for each at
  R876's and R1228's next roadmap commit, or a sentence in their bodies saying the lines come at Done.
- **Carried from 2026-12-28: six of R1228's breaking commits**, each with a `BREAKING-CHANGE:` footer to copy from:
  - `66c44a8`: an INSERT or UPDATE returning a payload must name its table.
  - `abc3243`: a write whose row is gone when it is read back answers null instead of failing.
  - `aa2ebd2`: a list a mutation or service answers holds null where an input missed. **This one matters
    too**: with a non-null element type the field now fails at that element, and no build error warns of it.
  - `e7ac8d0` and `efa14cb`: the same for a payload's list fields, and a connection along a path under several
    handed records is refused.
  - `611a85c`: a child field loaded by the store in one place and not in another is refused.

  Carried from before:
  - **R876:** `46a6836` (a value parameter is filled by name or `argMapping` only), `0d9f387` (a child
    list lookup answers one position per key; `ce62359`'s `ORDER_ON_LOOKUP` belongs in the same line)
    and `ccb2f43` (a type backed by more than one class is refused). Each hash appears in the changelog
    only inside another item's Discarded line.
  - **R1228:** `00cf55b`, `1bde037`, `bb797f8` (an owned mutation commits as soon as its write is done),
    `eb7ff5f` (what a DELETE cannot answer is refused), `59330d7` (a DELETE is emitted from the store) and
    `7aec586` (every published type is served; a customizer adding a type the schema already
    declares fails, and an unreached custom scalar needs `@scalarType`). `bb797f8` matters most: an error
    after a mutation's write no longer rolls the write back, and no build error announces it.
  - **R1274:** `a675653` (discriminated child connections are loaded by the store).

  Also without a line or a `!`: R876's `1b3af0c` refuses a union or interface with two members on one table
  that nothing tells apart, whether or not a field returns it. That is a new refusal of a schema that could
  build before.

  Recommended action: **R876 writes its three lines in its next roadmap commit; R1228 and R1274 either
  write theirs now or say in their body that they do so at Done.** Older gaps (`5fc05bd`, `19bc24d`,
  `148624f`, R1224's `932ee06`) are listed below. R1167's `1d1d604` owes its line at its Done gate.
- **Carried from 2026-12-24: two Done lines hide a breaking change.** R754's (`31360b4`) and R1188's (`6f106b4`)
  mention their footer but do not begin with `Breaking:`, so a release note built from those lines misses
  that a `String` field over an enum column answers differently, and that `nodes` refuses more than 1,000
  ids. Recommended action: add the prefix, together with R1245's below.
- **2026-12-23: R1245's break is in its Done line, not a `Breaking:` line.** `42a3851` changes which rows a
  list or connection over a self-referencing key reads, with no build error to announce it. The Done line
  explains the break and the way back, but it does not begin with `Breaking:`, so a release note built
  from those lines misses it. Recommended action: add the prefix.
- **Note, 2026-12-17: R467's breaking change is recorded in its Done line, not a `Breaking:` line.**
  `ed2ddb1` (`feat(R467)!`: a number past 100 digits is refused at the transport) carries its footer, and
  R467's Done line says "The transport's number bound moves from a thousand digits to 100", but there
  is no top-of-changelog `Breaking:` line as R1233, R876 and R1129's begin message have. Recommended
  action: add one, so a release note built from the `Breaking:` lines does not miss it.
- **R1228's carried note grows (below):** `d6bece1` changes a runtime answer (a lift with a filtered
  or to-many hop now answers the rows found, so `["mike", null]` becomes `["mike"]`, Filip's ruling)
  and `810f934`'s new UPDATE codes are refusals the walk already made. Beside it, R876's `c4722dc`
  (`SERVICE_REFERENCE_WITHOUT_TABLE` at a child scalar `@service` with a path, which "drew nothing"
  before) and R1274's `139ad77` (a filter on a field returning a joined-table interface) are new
  refusals of schemas that built before, all plain `feat`, no `!`, no changelog line.
- **`CLAUDE.md` names GraphQL-Java 25.0** in its technology constraints; R467 moved the build to 26.2
  (`cc109ec`). Still so on 2026-12-31, though R466 corrected the jOOQ version in the same line. Not a roadmap item, but it is the first file an agent reads; fix it
  in the next `docs` commit.

- **Withdrawn, 2026-12-15: "trunk's history was rewritten" (both flags, 2026-12-11 and 2026-12-14).**
  The two prior audits reported trunk starting at a parentless `0747eaa`, then at a parentless
  `1e95a7d`, and recommended finding what was squashing trunk and archiving side branches. Neither cut
  happened: both audits read a shallow clone, whose cut-off commit looks like a root. Unshallowed,
  trunk has 13,363 commits; `1e95a7d`'s parent is `197c727` and `0747eaa`'s is `99f8a6fa7`; `23261c5`,
  `e7c9486`, `2e9bcb4` and `c0661b3` are all ancestors of `160254a`. No action is owed: hashes in
  `changelog.md`, item bodies and earlier audits resolve on trunk, the Revive transition reads full
  history, and `a/r1232-plan`, `c-per-site`, `claude/focused-darwin-a8ryc1` and `c-capture-cost2` are
  ordinary branches again (reapable by `reap-merged-branches` when merged). The method fix is in the
  header: check `git rev-parse --is-shallow-repository` first, and run `git fetch --unshallow` before
  reasoning about any missing hash.
- **R901 `trailing-segments-is-a-boolean` is `status: Done` in `roadmap/*.md`** with a `depends-on:
  [derived-read-cost-is-a-shape-problem]` edge, last updated 2026-09-03, and has **no changelog entry**.
  The workflow deletes the file on Done and records it in `changelog.md`. Its body says "Resolved by R876: it
  was a count of nothing, and it is a name now". Recommended action: finish the transition (changelog
  entry, delete the file) or, if it is intentionally parked behind R876, say so in its body and move it
  back to a non-Done status.
- **`next-id` is consistent (resolved 2026-12-07, held through 2026-12-31).** **2026-12-31:** two filings (R1309, R1310) left it at **`R1311`**; both are on the board, and R466 has its changelog line. **2026-12-30:** no filing; still **`R1309`**, and both items that left have a changelog line. **2026-12-29:** two filings (R1307, R1308) left it at **`R1309`**; both are on the board. **2026-12-28:** six filings (R1301 to R1306) left it at **`R1307`**; five are on the board and R1301 has its Discarded line. **2026-12-25:** one filing (R1300, on the board) left it at **`R1301`**. **2026-12-24:** six filings (R1294 to R1299) left it at **`R1300`**; all six are on the board, and the five items that left each have a changelog line. **2026-12-23:** three filings (R1291 to R1293) left it at **`R1294`**, and each of the nine items that left has a changelog line. **2026-12-22:** three filings (R1288 to R1290) left it at **`R1291`**; all three are on the board, and each of the 35 items that left has a changelog line. **2026-12-20:** nine filings (R1279 to R1287) left it at **`R1288`**; eight are on the board and R1282 left the same commit it was filed in, with its line. The three items that left the board this window (R1248, R1273 Done; R1243 Discarded) each have a changelog line. **Earlier, 2026-12-17:** Six filings this window
  (R1271 to R1276) went through the allocator and left it at **`R1277`**, one past the highest id ever
  allocated; all six are on the board, and the ten items that left (three Done, seven Discarded) each
  have a changelog line except R1267, whose Done needed none (no author-visible change). The guard the
  prior audits suggested (a validator check that every board id is below `next-id`) is still not
  built. Closed as a flag; kept as a note.
- **Carried: R1234 left the board with no changelog line.** `6a6ba8f` (R1232's Ready -> Spec) filed R1234
  (`nesting-field-presence`, "Settle when a nullable nesting field is null") and advanced `next-id` to
  R1235; `b96dbc7` deleted it the same evening, the absence rule settled by Alf (`45d1c20`) and taken by
  R1228, with no "Discarded" line. R1232's body says "the separately filed R1234 is discarded", which is
  the only record. Compare R1183 this window, absorbed by R1233 with a proper line. Recommended action:
  **add a Discarded line for R1234** naming `45d1c20` and R1228. Still missing at `6ff6e03` and at
  `f6b45b7`; R1125's line
  this window (`d1dac93`) shows the form.
- **Carried: R1224's breaking change has no `Breaking:` line** (still missing at `1cd4fe0`). `932ee06` (`feat(R1224)!`) carries a
  `BREAKING-CHANGE:` footer (`$result` on a `SERVICE` field's `@outbox` refused as
  `ARGMAPPING_SOURCE_MISFIT`; a write outside a transaction gets no message), and its Done entry was
  written, but no top-of-changelog `Breaking:` line was, unlike R1233's `90a4483` in the same window.
  Recommended action: add the line with its consumer check. Still missing at `6ff6e03`.
- **Carried, a note, grown by one: R1228 is shipping refusals and a changed reading with no changelog line.** **2026-12-07:** a fifth, `5bb8c18` (`@asConnection` under a result graphitron was handed is refused), joined them, and R1228's body still does not say whether it records them at Done. **2026-12-08:** no `feat(R1228)` commit this window, so the count holds at five. Four
  `feat(R1228)` commits this window change what an author or consumer sees, none with `!`, a
  `BREAKING-CHANGE:` footer or a changelog line: `ac81ab0` refuses an order the model cannot state
  (`ORDER_INPUT_SHAPE` for a nullable sort field, `ORDER_SORT_FIELD_DEFAULT`, `ORDER_DEFAULTS_DISAGREE`);
  `f2cc0a6` refuses a second `@orderBy` argument (`ORDER_ARGUMENT_REPEATED`); `a6afd86` widens
  `READ_SURFACE_ON_WRITE` to an `@orderBy` on a `@mutation` write; and `ade5101` changes the runtime
  order a request's `DESC` gives any choice with a key written `DESC` (it used to be ignored). Each
  newly refuses or changes a schema that built and ran before, which is the shape R876 and R1169 record
  as a `Breaking:` line with an FS-plattform count when it ships. R1228 may mean to record them at its
  Done entry, as R1119 does; its body does not say so. Recommended action: **R1228 states which
  practice it follows, and if lines are owed now, writes them with an FS-plattform count**, the `DESC`
  change above all, since it moves rows a consumer already reads without a build error to warn them.
  **2026-12-14, grown by three:** `47826d2` refuses a Query-root `@routine` in a tenant graph that names
  no `@tenant` (`UNROUTED_ROUTINE_READ`), `7f20a67` refuses a Query-root routine read returning an
  interface or a union whatever its path, and `0150330` relaxes a refusal (a whole composite id handed
  to a parameter of the node's own record now lands; Alf's ruling, 2026-12-12). None carries `!`, a
  `BREAKING-CHANGE:` footer or a changelog line, and the first is a new refusal of a schema that built
  before. R1228's body still does not say which practice it follows.
- **Ids.** The board is consistent: every id from R1223 to R1240 except R1229, R1230, R1231, R1233,
  R1234 and R1238 has a file; R1229, R1230, R1231, R1233 and (this window) R1238 left as Done with
  changelog lines, R1183 as Discarded with one, and below the range R1125, R1192 (Done, this window) and
  R1208 (Discarded, this window) each with one. R1234 is the one recent gap with no line. The earlier recorded gaps (R1215, R1216, R1218, R1214, R1209, R1178, R1202, R1194, R1195, R1197,
  R1182) are unchanged and harmless.
- **Carried: two items left the board with no changelog line, still unwritten.** The workflow records
  every Done and every discard in `changelog.md`, and the changelog is the only place a removed item's
  outcome survives. The 2026-12-04 window wrote five lines (two Done, two `Breaking:`, one R1169 inference note);
  the 2026-12-03 window five and R1224's detailed entry; the 2026-12-02 window six; none backfilled
  these two:
  - **R1189** (`condition-directive-reading-consolidation`): `1b7287117` (`chore(R1189): Backlog -> Done`)
    deleted the file and regenerated the README, and nothing else. The delivery is `30600d073` (`feat!`: a
    `@condition` naming no class or no method fails the build at the directive). Compare R1190 and
    R1187, which also skipped the gates at the user's direction and do carry their lines.
  - **R1185** (`connection-hook-takes-the-key`): `a1d9bb43a` (`chore(R1119): the plan absorbs R1185 ...`)
    deleted the file and recorded the absorption in R1119's body, but wrote no "Discarded" line, unlike
    R1050, R1194 and R1195, each absorbed with one.

  Recommended action: **add the two missing changelog lines** in the next roadmap commit (a Done line for
  R1189 naming `30600d073` and noting the waived gates; a Discarded line for R1185 naming R1119).
- **Carried, a note: one of R876's breaking changes has no changelog line.** R876 records each breaking change
  as a `Breaking:` line when it ships (`bb949ea`, `f34cef0` and this window `b55da26` did), but `5fc05bd` (`feat!`: a
  root single read is `null` only where it finds no row, so a matched row of nulls now answers an
  object with null fields) carries a `BREAKING-CHANGE:` footer and no line. Recommended action: add the
  line with its migration in the next R876 roadmap commit. (R1119's `0c5ed78`, which deletes the
  generated `VouchedValueLimitExceededException`, follows R1119's own practice of recording breaking
  changes at its Done entry; that is consistent, not a gap.) Still missing at `1cd4fe0`. **A second is also missing (since the 2026-11-30 audit):** `19bc24df4`
  (`feat!`, 2026-11-28: an order's tiebreak is decided once per order and table; a node key no longer
  completes an order) carries a `BREAKING-CHANGE:` footer and no `Breaking:` line, though the footer
  says no FS order changes, so the line is short. The window's other two `feat!`s, `4279daaaf`
  (`ORDER_INPUT_LIST`) and `e938efdfd` (`SORT_KEY_METHOD`), have theirs with FS-plattform migrations, as
  does the 2026-11-27 audit window's `b55da26`. **A third, 2026-12-07:** `148624f` (`feat(R876)!`: every tenant value of an operation must name one tenant, a filter id included) carries a `BREAKING-CHANGE:` footer and an FS count of zero by construction in its body, and no `Breaking:` line; the line is one sentence. R1192's `25dc3c3` (`feat!`, a `ConnectionSource` may be asked for one key more than once in a request) is In Review and may record its line at Done, as R1119 does; its Done gate should check. **Resolved 2026-12-08:** R1192's Done entry (`e87d402`) is that `Breaking:` line, with the contract change and the `SCATTER` reading.
- **2026-12-09, clean:** both `!` commits of the window carry their `Breaking:` line: R876's `bd4c183` (`SESSION_STATE_MISSING` in place of `no-session-state`, with a migration note that the old id is now itself `DISABLED_RULE_UNKNOWN`) and R1207's `9286616`, folded into R1207's Done entry, which also answers the prior window's note that R1207's `a58fde8` and `6c65168` owed theirs at Done. `811f045` (`feat`, no `!`) makes `TENANT_COLUMN_AMBIGUOUS` an error where a table matching two tenant columns used to be served as global with no finding; a build that passed can now fail, and the `Breaking:` line for `bd4c183` names that code among the configuration defects, so it is covered. No `wip`, `draft` or `spike` subject reached trunk this window.
- **Carried, closed as a note: seven `wip(R876)` subjects reached trunk on 2026-11-18** (`37749f040` and
  six siblings). Trunk is fast-forward only, so they stay; each is a `feat` by content, which whoever
  writes R876's changelog entry should know. **No `wip`, `draft` or `spike` subject reached trunk in
  the 2026-12-08 window either**: all 90 subjects are Conventional Commits with a type, and all but one
  unscoped `docs` commit (`d1b9703`, `CLAUDE.md`) carry a scope; two carry `!` and a `BREAKING-CHANGE:`
  footer, both R1207's (`a58fde8`, `6c65168`), whose body says the change ships as one breaking release,
  so its Done gate is where the `Breaking:` line is owed. R876's `3dfdf27` (`feat`, no `!`) moves an
  application of `@notGenerated` or `@multitableReference` from a walk refusal to graphql-java's
  undeclared-directive error; a schema that failed still fails, so no line is owed. In the 2026-12-07
  window all 122 subjects are Conventional Commits with a type, and all but one
  unscoped `docs` ruling (`edf3b21`) carry a scope; two carry `!` (`148624f`, `25dc3c3`). In the 2026-12-04
  window all 69 did too. The window has no `!` and no `BREAKING-CHANGE:` footer (but see R1228's
  four `feat`s above). The 2026-12-03 window's two `!`s were R1233's `90a4483` (with its `Breaking:`
  line) and R1224's `932ee06` (without one, above).
- **Carried, a note: one breaking change shipped with its consumer check open.** The changelog line for
  `RESULT_SHAPES_CONFLICT` (`753df28`) says "FS-plattform impact is pending the six FS captures in the
  build slot". Its sibling `CLASS_SUPERTYPE_NOT_READ` names its impact (15 sites in one module).
  Still "pending" at `1cd4fe0`. Recommended action: whoever runs the captures amends the line with the
  count, so the changelog does not carry "pending" into a release note. **A second refusal with its FS
  count pending landed in the 2026-11-30 audit's window, still without a line:** `1f167fb8a` (a `@condition` parameter or built member the value
  does not fit is refused) says "FS count pending the capture on !7098's tip", and as a plain `feat` it
  has no changelog line yet; whoever writes it should carry the count.
- **Twenty items carry a non-empty `depends-on:` at `3d90dda`, all resolving to existing files.** The new one is R1310 on R776. R1275's Done commit dropped R1277's edge as asked. Earlier text: (R1192's edge to R1119 left with its file; R1232 depends on R1228; R1228 itself declares no edge to R876 in its front-matter although its review round 2 settled that "the dependency runs from this item to R876 only", a one-line fix when it is next edited), all resolving to existing files (R1201 has an edge to
  R1113, an item In Review; the edge stays valid until R1113's file is deleted on Done,
  when it should be dropped in the same commit).
  Six of them depend on R876 (`derived-read-cost-is-a-shape-problem`), which means **R876 is a
  single point of staleness**: any design change there cascades across R898, R851, R1099, R697, R1096,
  R901 and the §B.2 set. R857 depends on R872 (`warm-capture-empties-unpartitioned-catalog-relations`),
  which exists but is now a likely discard (§B.3); the edge goes with that decision. R1168 and R1171 on R1167, R98 on R92 and R170 on R98, R298 on R480
  (`oneof-augment-defeated-by-descriptions`), and R1131 on R1160 (an edge R1131's own lent-store migration now strains, §C.5). The edge the prior audit called missing (R1200 on R1125) is moot: R1125 was discarded into R876 with a line, and R1200's open question now reads against `graphitron_defect` (§B.3).
- Four legacy items still lack a `bucket:` key: R242, R109, R252, R180 (unchanged from the prior audit,
  harmless; fold in when next edited).
- Numbering gaps are harmless; numbers are never reused.

## Cross-cutting observations

**2026-12-31, the window in one paragraph.** One day and 86 commits, most of them R1228's. It finished two filed
items without naming them, and closed the node R24 was to be discarded into without its cases. Four specs were
written or rewritten with care, and none of them is flagged. The list for an owner is thirty-eight items that
need only a changelog line; it has grown in each of the last five audits, and nothing on it was taken.

1. **R876 is still the root cause of most of the board's staleness and is still In Progress.** It has
   dissolved the `intent_` family, the register, `CompletionData`, `@sourceRow`, the shadow tests, the
   monolithic entry-defect rule, `graphitron_node_type`, `SlotParse` and the argMapping call relations.
   Items filed Sep to Nov (R899 to R979 especially) were written against the `intent_`/register model
   that R876 then retired inside weeks; roughly forty items name relations that do not exist. Six items
   depend on it, and the staleness is concentrated, not diffuse. **It stales in three ways**: by removal
   (`@globalData`, the `$source` field sigil, the walk's `@service` path, and this window the walk's condition glue), by absorption into its own plan (R606 and
   R722, closed as it went; R234 and R1168's client exception still are not), and by plain delivery
   (R660, and now very likely R1139). **The 2026-11-20 window added a fourth, condemnation,
   and the 2026-11-23 window carried the sentence out.** The service flip (`6af820d`) had deleted almost nothing,
   so no cited name went dark while the walk's service classes became code a named node deletes. Three
   commits then deleted them (`4df4e92`, `93f8329`, `a5b3134`: over 7,000 main lines), and thirty-two
   item bodies cite a name that went. The lesson for the next flip is in the order of events: the
   prior audit could name four condemned items from the flip's commit message, and the deletion found
   another fifteen that only a name sweep could. **The condition flip came this window** (`f34cef0`),
   and the prior audit's forecast for it was half right. It named ten items standing on
   `ConditionResolver`, `ServiceCatalog`, `ArgmappingProjectionDefects` and `InputBeanResolver`; the
   flip was one of emission, all four classes survive, and of the ten only R1202 and R334 were hit, by
   way of `ConditionGlueRenderer`, which the forecast did not name. The name sweep found R862 and R1022
   besides. What went right is the other half: R876's sessions discarded the two items the flip emptied
   (R561, R903) **in the flip's own commit, with changelog lines**, and R677 the same way with
   `bb949ea`. That is the practice observation 8 has asked for since the 2026-11-18 window. The next
   boundary is the walk's condition *classification* (`ConditionResolver`, `FieldBuilder`'s condition
   arms, `ServiceCatalog`'s reflection), and the items standing on it are still R72, R654, R971, R1022,
   R1205 and R218 to R220. **The 2026-11-24 window staled by a fifth way, direction:** R454's slice 0
   unblocked R876's node folding `@externalField` into `@routine`, which a Ready item (R555) plans to fold
   into `@service`. No name went dark; two plans now disagree, and only a ruling settles it. **The
   2026-11-25 window staled by a sixth way, duplication:** R876's node list filed "The editor completes
   `argMapping` at a `@routine`" with R626's design and without its id, and already carried R935's
   lowering as "An inline list is emitted from the store in its stated or chosen order". When R876 files
   a node, a grep of Backlog for its subject (here `argMapping` and `@routine`, `@orderBy` and inline)
   is the cheap check; the node should name the item, and the item be discarded into it. **The
   2026-11-26 window staled by a seventh way, a race:** R1211 was filed into Spec from the sis RC58 port
   at 13:26 and R876's `2602e4e` fixed its subject at 16:54 the same day, in a commit that names neither
   the item nor the sis reproduction. Neither side read the other: the item names the R876 node it
   expected to coordinate with ("whichever lands second rebases"), and the fix landed without a grep of
   Spec for `decodeColumns` or tenant slot. The same port's other item, R1210, was not touched. When a
   consumer port files several items at once, an R876 session about to commit in the same seat should
   grep the new Spec items for its subject and close any it delivers in the same commit. **The
   2026-11-27 to 2026-11-30 window staled by duplication again and by a new way, method:** R876 filed
   "A store's fixed cost is its parsed views" without naming R938, whose title is that claim, and its
   rulings changed *how* a rule is written (a stage's file, not a schema view), which reaches every
   filed item that plans a new `_rule` view without any name going dark. R1212, filed hours before
   `19bc24df4` settled the fallback order for the store-emitted reads, is the race of 2026-11-26 that
   did not happen: the fix covers root and single-table reads, the item's walk-emitted multi-table child
   list is neither, so the item stays open and clean. **The 2026-12-01 window staled nothing new.** R876 worked on capture
   integrity (parse first, an unfinished or failed capture answered, a reused instant refused) and its
   own node list, deleted only `_rule` views whose rules live on as files of the same name, and the one
   bug it filed and fixed (R1215) it folded the same day with a changelog line. It is the first window in
   which R876 neither delivered nor emptied a filed item. **The 2026-12-02 window staled by finishing a
   method change and by a split.** Deleting the last rule views (`04ec85c`) took the subject from R942
   and R941 and most of R938's, with every rule name a filed item cites surviving as a file; and moving
   R876's emitter half into R1228 re-routed two of this audit's discard targets (R935, R562) without any
   name going dark. Its other staleness came from a ruling (R1137) and from two items filed on one
   subject from different ends (R1224 amending R1113's delivery without naming it).

2. **R1119 is now the second source of staleness, and it is the runtime's.** Its slice 8c retired the
   plugin `<mount>`/`<unmount>`, `SessionMountException`, `GraphitronSessionHook`, the default tenant and
   `@defaultTenant`, and its slice 8d replaced the entity decode path. R1119 itself handled this well: it
   declares retired vocabulary, it updated R505 in the same window, and it folded R1194, R1195 and R1197
   back with changelog lines. But five items written against the mount-era runtime were not swept (R1108,
   R468, R1159 in §B.3; R1113 and R1184 in §C.5), and one Spec item lost its emit seat (R1146). **R1119's
   retirement sweep at its Done gate should grep for `mount`, `SessionMountException`, `DataSource`,
   `Graphitron.runtime(` and `default tenant` across active bodies**, which would catch all five and
   R1129, a sixth this audit found by its `runtime(dataSource, ...)` example. **2026-12-08: R1207 now restates R1119's federation half.** It retired the voucher's key decode and lookup section that R1119's design sections still describe (§C.5), absorbed R1208 properly, and left R1225 open on a mechanism it deleted (§A). The voucher vocabulary sits in four active items only (R1119, R1207, R1239, R1225), so R1207's Done-gate retirement sweep is cheap: grep those for `graphitron_accept_key`, `lookup section`, `@accept(key:` and `VoucherMembers`.

3. **R934 (`roadmap-bodies-cite-unchecked-store-names`) is the board diagnosing itself.** The cheapest fix
   to this audit's biggest cluster is mechanical: a gate (or a `check-` step in the roadmap-tool) that fails
   when an item body backticks an `intent_`/`graphitron_`/`meta_` relation name that
   `graphitron-model.sql` does not define. Run as part of the build it would have prevented most of §B.2
   from drifting silently. Recommend promoting R934 to Spec. Its limit is still visible: R730, R1108 and R1159
   are stale on build mechanisms and runtime classes, and R660, R1139, R509 and now R695 and R655 are stale on
   *behaviour* (a delivered goal, a ruling), with every name they cite still resolving. A name gate
   catches none of those; only a read of what landed against what is filed does.

4. **A discard-and-absorb pattern keeps leaving stale `depends-on`/trigger text behind.** R682 was
   discarded into R876, and active bodies still name it. A sweep for `R682`, `R333`, `R222`, `R462`, `R972`, `R1174`, `R1050`, `R1185`
   and now `R722` in active item bodies would find them (today `R722` is named by no active body, and
   R1194, R1195 and R1197 only by their absorbing items, which is correct).

5. **The overdue mechanical closes keep surviving.** R193 and R213 (subsumed by R649; R585 and R589) have
   now survived thirteen audits, and R193's residue check is no longer needed (§B.1); R209 went on 2026-12-21. Together with R1189 and R1185's missing changelog
   lines this is perhaps ten minutes of bookkeeping that would remove five recurring lines from this report.

6. **The Ready set is where stale prose bites soonest, and a new Ready item went stale on arrival again.**
   Of the eleven Ready items, **R427, R555, R684, R730, R838, R1167, R1168, R1184 and R1206 carry stale
   cites**, and R427 also carries an undecided question; only R467 and R1137 are clean. Three should go
   back to Spec rather than be refreshed in place: **R555** (its classifier fold is written into
   `ServiceDirectiveResolver`, and R876 now plans the opposite fold), **R1168** (two plan sections
   delivered, a third an R876 node, a fourth half done by deletion) and **R730** (the gate it extends
   moved into javac). **R1206** repeats last window's R1202 pattern at a smaller scale: promoted at 08:13
   on a "today" that R454's slice 0 changed at 11:11, by a sibling session working the same gatherer. The
   lesson stands and widens: a Spec -> Ready review should ask the In Progress items that touch the same
   seat (here `CodeCapture`) what they are about to land. **The gates moved well again:** R1199 went
   Spec -> Done inside a day with its splits filed (R1207, R1208), R454 reached In Progress, and R1202
   reached In Review on a plan edit that made Filip's call explicit in the body rather than silently
   working around a stale plan. **The 2026-11-25 window touched no Ready item, and the 2026-11-26 window
   only carried R1209 through Ready to Done inside a day**, a small item with a ruling (Filip's
   `630a668`) written in before review, which is the gates working as intended. The In Review queue is
   three again: R1113 (eight days at 2026-11-27, three dead cites, still no review commit), R534 (four
   days) and R1169 (no commit in the 2026-11-26 window), whose path through the gates (round-1 Spec revisions, a Done-gate round that sent it back to
   Ready, a third round answered by a test commit) is the gates doing their job on a large item.
   **2026-11-30:** the Ready set is twelve; its one newcomer, R1217, went from filing to Ready in
   sixteen minutes with a review round and a revision in between, the review and the promotion from a
   session other than the author's, which is fast and within the rule. R1214 shows the waiver path
   working: Alf waived the Spec review for a critical regression, the changelog says so, and the
   Done gate still sent it back once. None of the three Ready items this audit sends back to Spec moved,
   and the In Review queue is unchanged at three, R1113 now eleven days old. **2026-12-01:** the gates
   moved fast and by the rule again. R1213 went Spec (round 2) -> Ready -> In Progress -> In Review in
   one day, each gate from a session other than the previous step's author, and landed in the rule-file
   form its last audit note asked for; R1220 went from filing to Ready in eight minutes over one review
   round. But the In Review queue grew to four and none of the older three moved: R1113 (twelve days),
   R534 (eight) and R1169 (five, its second attempt). The Done gate is now the board's slowest step. **2026-12-02:** the gates cleared four items in a
   day (R1210, R1211, R1213, R1220), each approved by a session other than the implementer's, and
   R1213's first Done attempt was sent back and fixed by a test commit, the gate doing its job. R1212 and
   R1224 each crossed Spec -> Ready through three sessions. But the four new Done entries were all filed
   in the last five days; the three oldest In Review items (R1113 thirteen days, R534 nine, R1169 six)
   again did not move, and R1212 joined them. The Done gate is picking the newest work first. **2026-12-04:** the gate cleared R1169 (eight days at it) and R1231 (one day); R1113
   (fifteen days) and R534 (eleven) again did not move, and R1230 joined them. Two Ready promotions
   (R1107, R1232) each went through a second session the same day they were revised, and both arrived
   in the store's current form (staged relations, rule files), so the Ready set's stale prose is the
   older ten, untouched for another window.

7. **A reachable baseline makes the audit cheap, and the two sweeps take turns.** Each run diffs
   against the prior audit's commit; this run had to deepen a shallow clone to reach it (below). In the 2026-11-20 window the removed-names test found one nit and the `feat`/`fix` subject
   sweep found the rest; the 2026-11-23 window it was the reverse. The removed-names test found all fourteen new flags and both moves into §A, because the
   window's main event was a deletion, while the subject sweep found only sharpenings (R762 through
   the supertype capture, R1099 through the `$context` pair, R592 and R881 through the second drained
   lint, R92 through the stored `validates`). Two cautions from doing it. The removed set was 1,694
   names and most are test methods and prose words, so the hits need reading, not counting. And a
   cited class can vanish while a same-named mention survives elsewhere: `JooqRecordServiceParamPipelineTest`
   still `grep`s in two test javadocs although the class R707 is about was deleted. Runs should keep
   doing both sweeps, occasionally read Ready bodies end to end, and when a new defect code lands,
   grep Backlog for the item that asked for it as a lint. **This window the two sweeps split the yield**:
   the removed-names test found R1202, R862 and R1022 (all through `ConditionGlueRenderer` and its
   registries), the subject sweep found R85 (a `contextArguments` condition now stored), R1188 and R1191
   (number bounds and the `fromWire` convention) and R1205's stale premise, none of which cite a
   removed name. **The 2026-11-24 window was all subject sweep**: 32 removed names, none cited outside a
   retired-vocabulary section, while the `feat`/`fix` and docs subjects found R776 (a `fix(dev)` with no
   item), R1206 and R762 (a `feat` reading more classes), R555 (a refactor unblocking a node) and R1188 (a
   ruling on a sibling's cap). Two of those five came from commits with no item or another item's scope,
   which a name gate would never see. **The 2026-11-25 window was subject sweep again** (14 removed
   names, none cited), and two of its four new flags came from reading R876's *open nodes* rather than
   its commits (R626, R935), and one from a store relation landing ahead of the item that proposed it
   (R1114). One procedural caution: this session's clone was shallow, cut at `29c56d5`, so the prior
   audit's baseline `c514f01` and every hash it cites looked unresolvable until the run deepened the
   clone (`git fetch --deepen`). A run that finds a cited hash missing should check
   `git rev-parse --is-shallow-repository` before concluding history was rewritten. **The 2026-11-26
   window was subject sweep a fourth time** (34 removed names, none cited by an active item): the `fix`
   subjects found R1211 (`2602e4e`) and R1205 (`f50625c`), the `feat!` and the deleted
   `NodeIdDecodedType` found R1205 again and R411, and R876's new nodes found R1160 and R411's site C.
   R411 had been stale since the 2026-11-23 deletion of the walk's service path and no name sweep could
   find it, since every class it names still exists; only its subject did. **The 2026-11-30 window
   was subject sweep a fifth time**, on the largest removed set yet (164 names, a whole relation family
   and the walk's root lookup chain among them): the name test found one new stale cite outside R876's
   own body (R669) and two half-edited ones (R857, R872), while the subject sweep found R938 and R801
   (an R876 node and a test tool on their subjects), R181 (the order subject reaching an item last
   edited in July), R798 (R1214's lock), R550 and R944 (a retired CI job) and the rule-form note. Two of
   those, R181 and R1121, had been stale for weeks and were found only because this window's commits
   happened to touch their subject. **The 2026-12-01 window found no new flag by either sweep**: the 80
   removed names were `_rule` view constants whose rules survive as files (so a cited rule name is only
   stale if neither a view nor a rule file of that name exists: check both), test methods and two test
   classes; the subject sweep sharpened R938, R801 and R1160 and cleared R757 and R766 on a read. The
   clone was shallow again (50 commits); `git fetch --deepen=300` reached `f737c8f`. **The 2026-12-02
   window: the subject sweep found everything again.** The removed-names test (296 names, 71 after
   setting aside the generated constants of rule views whose rules survive as files) found one stale cite
   outside R876 and R1131 (R1160's batch list); the subject sweep found R1137 through a docs ruling, R1226
   through another, R557 through a `feat`, R1113 through a new item on its subject, and R938/R942/R941/R801
   through a `refactor` whose removed names no item cites. The clone was shallow at `bd0eda0`, which makes
   the prior baseline look unrelated to trunk; `git fetch --unshallow` reached it. **2026-12-04:** the removed-names
   sweep found eleven bodies citing a name that went, and, because the live-name set is now measured
   with binary files excluded (a first pass that read the store's binary resources produced over a
   thousand false "gone" names), one item stale since October that every prior pass missed (R895). The
   subject sweep found nothing new: the window's refusals (R1228) and `EXPLAIN` ruling touch no filed
   item.

8. **R876 delivers or overturns Backlog items without closing them.** R898 was the clear case four audits
   ago (`431e604`); R852, R902, R1033, R562, R1034 and R931 followed. The 2026-11-18 window added **R234**
   (embeddable input binding, now an R876 node) and the second half of **R1168** (the client exception,
   now an R876 node); the 2026-11-19 window added **R660** (delivered) and **R1139**, which the next window's
   `540f078` all but closed; the 2026-11-20 window added **R695** (the store refuses what it wanted linted); the 2026-11-23 window added six by deletion (R655, R536, R665, R274, R402, R707). The
   contrast is **R722** and **R606**, each discarded with a changelog line as R876 took its subject:
   that is the pattern that keeps the board honest, and it is the practice for absorptions by ruling
   but not yet for deliveries by commit. **This window it became the practice for deliveries too**:
   R677, R561 and R903 were discarded in the commits that delivered or deleted their subjects. The
   older backlog of delivered-but-open items did not move. **This window R1178 was discarded the
   day the ruling answered it, in its own commit with a changelog line**, which is the practice working
   for a question item too. The discard set this audit recommends (R209, R899, R761, R861,
   R758, R1033, R1034, R562, R898, R1109, R660, R193, R213 after a residue check, R931, R1139 and R695
   after a one-case check, R655, R536, R665, R274, R402 and R707, and now possibly R85 and R1191 after
   one compile or execution case each) is **twenty-two items, twenty-four with the conditional pair**,
   that each need one changelog line and a file deletion; with this window's two discards into R876
   nodes (R935, R626) it is **twenty-four, twenty-six with the pair**. The six new ones can share one roadmap commit that
   names `93f8329`, `a5b3134` and `4df4e92`, and that commit is best written by R876's own sessions,
   who know which fact document now pins each case. **The 2026-11-26 window adds R1211** (delivered by
   `2602e4e`), so the discard set stands at **twenty-five, twenty-seven with the pair**, and actioned
   none of it. **The 2026-11-30 window adds R938** (retargeted from R1131 to R876's parsed-views node)
   **and R942** (its rule views leaving the schema), with R181 and R801 as conditional discards: **twenty-seven,
   thirty-one with the conditionals**, none actioned. The cheapest moment for R938 is the commit that
   claims R876's parsed-views node. **2026-12-01:** unchanged at twenty-seven, thirty-one with the
   conditionals, none actioned; the window's three in-window withdrawals (R1215, R1216, R1218) show the
   practice working for new items while the older set waits. **2026-12-02:** R1211 left the set by being
   finished as a test-only item (the audit's second option), so it stands at **twenty-six, thirty with
   the conditionals**; R941 firms from a conditional discard to a plain one now that no rule is a view,
   and R935's target moved to R1228. None of the older set was actioned. **2026-12-04:** the pattern
   repeated in its mildest form: `4a8a433` emptied R963's last subject and **wrote a dated note into
   R963 saying so**, but left it on the board; `2749d1a` did the same for R697's dependency, which is the
   right edit for an item that stays. R924 and R872 firm to plain discards, and R963 joins the set; none
   of it was actioned.

9. **Gate-waived work is now recording itself properly.** The 2026-11-17 audit found R1189 and R1188 half
   recorded. R1187 (gate-waived, 2026-11-17) carries its changelog line and says the gates were
   waived, and the same-day filing-and-folding episodes (R1194, R1195, R1197) left changelog lines. The
   two older gaps (R1189's line, R1188's narrowed Goal) are still owed.

10. **Rulings are landing as docs and store facts the same day, and filed items are not being read against
    them.** The 2026-11-19 window's docs diff added fifteen dated Alf rulings (input order, fan-out,
    `@globalData`); the 2026-11-20 window added more dated 2026-11-19 (a field nothing reaches has no fetcher; a
    redundant `@splitQuery` is admitted with a warning; a record component no field fills is refused,
    not defaulted; a `@service` may hand back any `Iterable`; the node fetcher's argument is ruled by
    name; a store refusal keeps the fix its walk message suggested). R509, R1110 and R242 are still
    Backlog and Spec items whose open questions the earlier rulings answer in part, and R319, R557,
    R695 and R881's question 3 stand in the same relation to those. The 2026-11-30 audit's window had five, listed in that audit; R1146 and R1202 were each rewritten against theirs the day it was given, which is
    the practice working, and observation 12 names the one that filed items have yet to meet. A ruling's author is
    best placed to grep active bodies for its subject when writing the docs commit; this audit is the
    backstop. The 2026-11-24 window's docs commits and rulings reached three filed items they do not
    name: `f68eef2` (another corpus decides what a capture reads) is R762's thesis, Filip's
    `VouchedValueLimit` ruling is R1188's open configuration question, and `bd232ad` replaced the
    one-row-routine ruling the prior audit recorded, which only R454 (its author's own item) cites. The
    2026-11-25 window's rulings reached two filed items they do not name: the deep-union ban
    (`e12c5b4`) settles R938's cost question by trading view count for union depth on purpose, and the
    child-connection ruling (`7545b38`) gives R557 a third `@splitQuery` position with a stored verdict.
    Both rulings were also written into the items that asked for them (R1131, R1169, R1178) the same
    day. The 2026-11-30 window's rulings (Alf, 2026-11-27 to 2026-11-29: the list-typed `@orderBy` and
    `method:` refusals, an order's tiebreak per order and table, a condition parameter judged as a
    service's, and the rule-file shape of observation 13) reached R935 (edited the same day, the practice
    working), and R181, R938, R942, R1210 and R1213, which nobody edited. The 2026-12-01 window's
    rulings (Alf: an input's comparison and its own condition hold on one row, `0ef32153`, written into
    R1213 the same day; a reader never reads a graph mid-capture and a broken capture stores a failure
    state; a writing test is lent a pool store) reached one filed item they do not name, R1160 (§C.5). The 2026-12-02 window's seven rulings reached
    R1137 (a second defect for one mistake, `182fe42`) and R1226 ("frame" is not graphitron vocabulary,
    `d96d1ff`), neither named, and R1113 by way of R1224, whose own rulings (`cb2cbfe`, `c229d35`) were
    written into R1224 the same day, the practice working on the item that asked.

11. **The lint channel is draining into the store, and four items still plan around `LintRule`.**
    `e38c49c` moved the first walk lint to a stored warning and named two more to follow; `5e2ab52`
    made stored warnings suppressible from the lint configuration; `8d41905` logs them in the build.
    This window a second went, `validation-column-unchecked` to `VALIDATION_COLUMN_UNCHECKED`
    (`8fffe9c`), again as a breaking change with a footer, leaving 21 ids in `LintRule`.
    R695 (a new `LintRule` arm), R509 (a `BuildWarning.LintFinding` slug in the `LintRule` registry),
    R592 (a page for the `LintRule` set) and R881 (question 3) were all written when a warning could
    only be a lint. Each should say "warning-severity defect" where it says "lint rule" unless there
    is a reason it must be computed in Java. R555 renders its deprecation through
    `no-deprecated-directive-usage`, an `ENGINE` rule read off the AST, which is the kind that looks
    set to stay; confirm that when it is re-specified.

12. **The plain-join ruling now has its second half.** `db54d97` ruled that a fact that is a plain
    join and filter over stored relations is stated in the query that asks it, not stored; this window
    `9786bbf` (Alf, 2026-11-23) added that a join several rules and readers each build on is stored
    once, so its readers cannot drift apart, and `aa923ad` and `83034e2` are the first relations
    stored under it. The test for a proposed relation is therefore "how many readers build on it", not
    "is it a plain join". R319's reach anti-join and R588's pre-empting rule each have one reader and
    stay queries; R1125's graph-grain problem relation, which several defects would build on (R1200 is the
    latest consumer), is the kind the second half stores. R1146 shipped its served-by-id
    predicate before the refinement, so there is nothing to revisit there.

13. **A rule is now a file.** Dropped as the 2026-12-02 audit asked: the change finished at `04ec85c`, and
    a filed item that says "rule view" now means a rule file.

14. **R876 is now two items, and recommendations that route into it must say which.** Alf
    (2026-12-01) moved R876's emission destination, critical path and emitter branches verbatim into
    R1228 (`emitters-read-the-store`, Spec); R876 keeps the store facts the emitters wait on. Of this
    audit's recommendations, two named a node that moved (R935's inline-list lowering, R562's `@asFacet`
    note) and are re-pointed; those naming R876's store-side nodes (R938's parsed views, R555's
    "`@externalField` is `@routine`", R626's `argMapping` completion, R234's embeddable, R1168's client
    exception, R1160's store-factory sites) stay with R876. The emit-side items carried in §C (R85, R334,
    R476, R521, R669, R688/R1109, R862, R1022) asked to hold for or hand to "R876's root flip" or its
    emitters; read that as R1228 from now on. R1228 stripped its own session claims at review round 1;
    references into R876's titles keep R876's spelling, claims included, so a discard line that quotes an
    R876 node title should quote it without the claim. **2026-12-03:** R1228 is In Progress, and R1232
    is the first item with a `depends-on` edge to it. The pending fetcher rename (`f14011c`, `38d01f7`: the
    store's fetcher classes may take the walk's `FetcherEmitter` name) will make thirteen item bodies
    that cite `FetcherEmitter` or `FrameEmitter` ambiguous on the day it lands; the renaming commit is the
    cheap place to grep for them. **2026-12-04:** R1228's plan adds a second planned rename (`24436c0`:
    the child producer's lift is called **Load**, a Fetcher calls a Load, then a Service call or a Query
    from the Load's batch). Item bodies that say "lift" for the walk's source lift are not wrong today;
    the grep belongs in the same renaming commit.

15. **The store is staged, and no relation carries `touched_at`.** R876's staging pass (2026-12-02,
    22 `perf` commits ending at `acd160fc6` and `cb07a66f8`) has each owning stage compute its rows into
    a stage table, prune its own slice per source and merge only what differs, with in-family foreign
    keys `ON DELETE CASCADE`. On 2026-12-03 `fb8172b` dissolved the last relation stamped by a reading's
    instant (`graphql_ast_touched_coordinate`) and the refusal that guarded it: **no relation carries
    `touched_at`**, and the column survives in one test comment. Consequences for the board. **R872's
    goal was delivered by another route, and R924's with it**: both are now plain discards (§B.2,
    §B.3), the close that R876 did not make (observation 8). **Every filed plan that promises a new
    relation "a `touched_at` mark and a sweep"** (R1184, Ready; R1099, Spec; R1168, Ready, already
    headed back to Spec; R1113's shipped `@outbox` description, In Review) now names a column the store
    has nowhere; a re-spec or implementation should state the relation as staged and pruned by its
    owner, as R1107 and R1232 did this window. **The `CLAUDE.md` sentence has an owner, now R1236:** on 2026-12-04 R1235 split its prune passages
    into **R1236** (`docs-state-the-prune-as-the-one-write-mechanism`, Backlog), which lists the "Adding a relation" paragraph's "a mark and a sweep" among the edits its clean makes
    ("becomes a prune of the owner's own slice"), with `modeling-discipline.adoc` § "What a stored relation
    owes" as the one owning page. The 2026-12-02 window deleted `GraphitronFactCapture` and `FactWrites`
    and the 2026-12-03 window `FactSink`, `SdlFactCapture` and `ClassificationDomainCapture`; between
    them they reach twelve Spec and Backlog bodies (R609, R697, R730, R733, R736, R762, R857, R872, R877,
    R923, R924, R963) and one In Progress plan (R1119), each noted in its row.

16. **R876 now stores every fact two readers computed, and the board's plans should say so.** The
    unscoped ruling `edf3b21` (Alf, 2026-12-04: "If two readers compute the same fact then this is a
    missing fact. We store it and we use FKs") and the gate `d586a95` (a rule file holding `WITH` fails
    the build) mean a plan that writes a new rule with a common table expression will not land as
    written. Of the filed plans that propose rule files, R1107 already says "with no CTE"; R1099's
    recursive-CTE navigation and R861's promotion of a carrier's `producer` CTE describe shapes the gate
    now refuses or the ruling already settles, and each should be restated as stored facts when next
    edited. The same window deleted the derivation gatherer (`6da16dc`), so "derivation" as an owner
    or a stage (R877, R1184, R963, R899) is now retired vocabulary in the same way `intent_` is; the
    corpus-less owner the declaration gate uses is the report gatherer.
17. **The walk is now only what the store does not yet state, and it is no longer invested in.** The
    2026-12-08 window deleted every walk refusal the store already makes (nine families, `a468ae9` to
    `cf46a2b`), and `1d995ad` records, with Alf's agreement, that the walk's classifier gets no further
    investment; its routes are deleted with the walk by R1228's "The generator builds no schema". Two
    consequences for the board. First, an item whose subject is a walk refusal's wording or placement is
    now either delivered by deletion (R679) or describes code that is gone (R1074, R842, R816's and
    R660's test names); the next sweep should grep active bodies for `GraphitronSchemaValidator`,
    `FieldBuilder` and `LookupKeyDirectiveResolver` refusal sites, since this audit's name test only
    catches identifiers that left the tree outright. Second, an item that plans an interim fix inside
    the walk (R1107, Ready; R1205, Spec) should say why the fix is worth landing before the walk goes,
    or be restated against the store. And the window's two modelling rulings (a union of sources is a
    missing supertype; a kind's null columns are a subtype) are the first doctrine to reach a filed
    item's own subject before the item did (R698, §B.2).
18. **R876's test commits are now the main thing staling the board's test-shaped items.** Fifteen of
    its 34 commits this window were `test`, each moving a module's tests onto fact documents or deleting
    a class whose checks a document, a key or execution already pins (`CapturedGraphInvariantsTest`,
    `GraphitronSchemaClassGeneratorTest`, `LintSuppressionDiagnosticsParityTest`,
    `PagedTotalOverBuildTest`, two `discriminatedSource_*` pins). That is R1160's migration done from
    another scope (R1160 has had no commit for eleven windows), and it reaches items that plan test
    work: R774 lost half its subject, R1175 its landing place, R1167 a step, R1168 and R598 their test
    seats. The next sweep should grep active bodies for `*Test` names deleted in the window as a class of
    its own, and R1160's owner should decide whether R1160 records these batches or is closed into R876.
    The window's two modelling commits (`97ad6b2`, `811f045`) are the 2026-12-07 rulings applied to
    R876's own relations; the first item they staled by name is R1217, a Ready item, which says the
    rulings now reach Ready plans within a day of landing.
19. **A walk retirement now leaves a two-step residue the board does not carry.** `1354769` kept
    `Rejection.AuthorError.RecordBindingMultiProducer` declared "because graphitron-lsp's
    `RejectionSeverityCoverageTest` still constructs it. It goes once that reader does." Ten hours later
    `f35bcf5` moved that test into graphitron-model as `RejectionResidueCoverageTest`, which still writes
    a row per permit, so the record is now produced by nothing and kept by a coverage test alone. The
    commit body is the only place that promise lives. When R876 retires a walk refusal, its Mikado should
    carry the residue as a node (or the commit should delete the permit outright) so the next audit can
    check it rather than read it out of a commit message. The same window shows the pace at which store
    defects overtake filed walk-cleanup items: R532 (filed 2026-07-24, priority 5) was made moot by a
    one-day ruling-to-defect cycle (`ccb2f43`, Alf 2026-12-08/09), which is the pattern behind most of §A.
    Separately, R1129's Backlog -> Spec move answered the design question the audit carried and left the
    one-line cite fix it also carried: a promotion is the cheapest moment to apply an audit's cite
    repairs, and the next promotion of a flagged item should check this file first.

20. **A Spec item's plan can be overtaken by a sibling's implementation in the same day.** R1256 was
    filed, specified, reviewed three times and implemented inside this window, and its `feat!` replaced
    the provider step that R1129 and R1252, both in Spec review at the same time, plan to extend. All
    three items name each other, so nothing was hidden; what was missing is an ordering edge. When two
    Spec items change the same runtime class, the one that lands first should, in its In Review
    handover, name the sibling plans it invalidates, and the siblings' authors should revise before
    their next review round rather than after.
21. **Withdrawn, 2026-12-15: "the rewritten trunk changes how this audit can work".** It rested on the
    shallow-clone misreading corrected in the header and §D; `e7c9486..HEAD` and `f6b45b7..HEAD` diff
    normally, and commit attribution is never lost.
22. **Withdrawn, 2026-12-15: "a squashed trunk is now a recurring event".** Same cause. What *is*
    recurring is the shallow clone: three audit runs have now hit it (observation 7 recorded the first,
    the 2026-12-11 and 2026-12-14 runs did not catch it). The routine's first step should unshallow.
23. **The `intent_` family is the first retired vocabulary to reach zero, and the board has not caught
    up.** `0150330` removed the last five views; §B.2 still holds about thirty items whose motivating
    claim names an `intent_*` relation, and R812 is the first of them whose subject was not just
    renamed but deleted. Expect more §B.2 items to resolve the same way as R1228 finishes: re-deriving
    one now means asking whether the store's entry defects already do the job, not which `graphitron_`
    relation replaced which `intent_` one.
24. **A verb moving to the store sweeps the July-era write items.** R1228's INSERT flip deleted the
    walk path that R419 and R420, filed 2026-07-02 and never touched since, both describe; no name sweep
    caught them before because their cites (`admitMutationInputFields`, `classifyInputField`) still
    resolve for other verbs. UPDATE and DELETE will flip the same way. Before each flip lands, the
    implementer should grep the board for items naming that verb's walk emitter or validator
    (`TypeFetcherGenerator.build*`, `MutationInputResolver`) and say in the In Review handover which
    of them the flip delivers, refuses or leaves open. **2026-12-16:** DELETE flipped (`59330d7`) and
    its handover did not name the items it touched; this audit found R509's DELETE stance answered and
    R242's and R245's DELETE seats moved. UPDATE is the last verb; its implementer should run the grep
    (R509, R242, R245, R881's UPDATE half are the known readers).
25. **Deleting dead code empties items about dead code, and that is the cheapest staleness to clear.**
    R876's reachability sweep (ProGuard over every entry point, confirmed by grep) deleted classes no
    generator behaviour reached, and four filed items lost their whole subject at once (R471, R736,
    R282, R694) with a fifth (R703) losing its emitter. None of the deleting commits named the items,
    though each item's subject is named in the commit body. Unlike a flip, there is nothing to
    re-derive: code nothing reached cannot have carried behaviour an item wanted kept. A sweep commit
    that deletes a class should grep `roadmap/*.md` for it and either discard the item it empties in the
    same commit (with a changelog line) or name it in the body, as R876's 2026-11-24 condition flip did
    for R677, R561 and R903.

26. **A ruling can stale items no commit touches.** `f3ee516` changed no code: it replaced one
    bullet in R1228's body with Alf's ruling that every interface reads a page then batched lookups.
    That moves the ground under every item about the walk's polymorphic emitter (R487, R1012, R1074)
    and leaves R1228's own L5 node describing the replaced design. The symbol diff this audit runs
    cannot see it, because no name went. A session that records a ruling replacing an earlier one
    should grep the board for the earlier ruling's vocabulary (here "one load", `UNION ALL`,
    `MultiTablePolymorphicEmitter`) and name the items it moves in the same commit, the way
    `1d995ad` repointed R1107 and R1205. The leaf-coverage deletion shows the other half: its
    owners discarded the five items named after it the same day, which is observation 25 followed,
    and missed the two that cite its classes without naming it (R604, R302), which is why a symbol
    grep belongs beside the slug grep.

27. **A refusal moved into the store can deliver or shrink a filed item, and its ruling travels with
    the commit, not with the item.** This window's eight R876 refusals each quote Alf's ruling in the
    commit message. Two of them answered filed Backlog items no commit named: R692 asked for exactly
    `REFERENCE_PATH_EMPTY` and got it whole, and R1172's compatibility check lost its input half to a
    ruling that the form is invalid there. Neither the symbol diff nor the slug grep finds these,
    because the item names a shape (`path: []`, `@field` beside `@nodeId`), not a symbol that went; the
    subject sweep this audit ran (each new defect code's shape grepped against the board) found them.
    A session moving a walk refusal into the store should grep `roadmap/*.md` for the shape it refuses,
    not only for the walk method it deletes, and close or narrow what it finds in the same commit. The
    same holds for a widened plan: R1274's landing 7 took every batched child on a ruling, and with it
    R288's N+1, without naming the item.

28. **A name that resolves is not a name that runs.** The walk's UPDATE methods stayed in the tree after
    `9f16248` stopped calling them, so every name check since passed and six rows here said UPDATE was
    still to come. When a flip lands, its old seats should be read as gone at once, and the carried-row
    check should ask who calls a method, not only whether it exists. The flip's commit subject said it
    plainly ("an UPDATE's fetcher is emitted from the store"); reading subjects against this file's own
    "until X flips" sentences would have caught it the same day.

29. **An owed check is cheaper to run than to carry.** The three §A rows waiting on "one check first"
    took one planted link and one small test. A row that asks for a one-case check should have it run by
    the next audit, in a scratch worktree, and the answer written into the row.

30. **Two sessions can work one goal a day apart without meeting.** R1293 was filed on 2026-12-22 from
    R1285's review. R876's session delivered it the next day (`b6998d9`) on a ruling of its own, dated five
    days earlier, and named neither the item nor its fixture. Searching the board for the ruling's subject
    ("root types by name") before committing would have closed the item in the same commit.

31. **Probe carried rows together.** One temporary fact document can hold a dozen cases, and
    `-Dfacts=<path without extension>` captures it alone in about fifteen seconds. A claim that is wrong on
    purpose prints every row the store holds. **2026-12-25:** the nine
    rows listed here as owing a check have been run. What a fact document cannot show, the sakila example
    can: add a field to its schema and run `mvnd compile -pl :graphitron-sakila-example -Plocal-db`, which
    takes about half a minute for a refusal and two minutes for a full compile.

32. **Check a refusal through the real build, not only in a fact document.** Two notes here were wrong in
    opposite directions. R419's said that nothing refuses the shape, and the build refuses it; R1137's said
    that the store judges the handler, and it does not. Both were caught by generating the example schema
    and reading what an author would see.

33. **An unmentioned item is not a clean one.** The prior audit named about 270 of 378 items, and nothing
    in it said whether the rest had been read. Of the 109 read here, fourteen were stale. The next audit should
    treat the items named in neither its tables nor this list as read on 2026-12-28 and clean, and start with
    whatever has been filed or edited since.

34. **Filing a node or an item still skips the search.** R1306 repeats a landing of R1274, and R1228's new
    node repeats R24, both filed within a day of each other by sessions that work next to those plans.
    Searching `roadmap/` for the exclusion or refusal by name (`TABLE_PARTICIPANTS`) finds the first at once.

35. **Run one Maven probe at a time.** Two at once in this sandbox killed the Maven daemon, and the lost run
    looked like a test failure.

36. **An absorption should carry the items that pointed at what it absorbed.** R1228 took five landings of
    R1274 with their rulings, and named only R752 of the items waiting on them. R288, R1012 and R487 wait on
    the same nodes, and R1306's one extra case was lost when it was discarded there. Searching `roadmap/` for
    the landing's name (`7j`, `7k`) before moving it finds them.

37. **A deletion commit is the cheapest place to close items.** `2b5866b` lists every class it removed and swept
    the docs and the tests, but not the board, where R257 names the deleted class in its title. This is
    observation 25 again: the sweep is one search of `roadmap/*.md` for the names in the commit's own list.

38. **The items this audit does not name are clean.** They were read on 2026-12-28 or filed since, and on
    2026-12-31 their openings and their cited names were checked again. The next audit should start with what has been filed or
    edited after this date.

39. **A node should be searched for before it is filed, and this time it matters.** R1228's build refusal of a
    single child repeats R1110's, which is reviewed, ruled on and In Progress. Searching `roadmap/` for the fixture
    or for "several rows" finds it. Observations 30, 34 and 36 are the same slip; this is the first where the two
    plans disagree on what is refused.

40. **A refusal can deliver an item that asked for a feature or an error.** R627 and R1179 both said "refuse it or
    generate it". The commit that refused the shapes lists them by what crashed, not by item. When a commit adds
    a defect code, searching `roadmap/` for the directive and the word "crash" or "accepted" finds such items.

41. **A node marked done should say what it left, by item.** R1228's node for a node id down a path landed what
    the examples need and recorded the rest as staying refused. R24 is that rest, and the node never named it, so
    this audit's own advice to discard R24 there would have lost two cases. Before discarding an item into a node,
    read what the node delivered and not only its title.

42. **A plan's list of tests goes stale as fast as its list of classes.** R1107 and R1110, both In Progress, each
    lean on a test the window deleted. A commit that deletes a test class should search `roadmap/` for its name,
    as observation 18 says.

---

_Review date: 2026-12-31._
