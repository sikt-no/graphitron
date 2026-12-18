---
id: R1275
title: "Accepting types in one graph may vouch for differently shaped values"
status: In Review
bucket: feature
theme: service
depends-on: []
created: 2026-12-16
last-updated: 2026-12-18
---

# Accepting types in one graph may vouch for differently shaped values

## Goal

Two `@accept` types in one accepting subgraph may vouch for differently shaped values: a different set of vouched-for field names, or the same names over columns of different Java types. Today every `@accept` in a graph must vouch for one shape (`VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS`), because the generated `ConnectionKey` (the value the consumer's `ConnectionSource.acquire` is asked to lease a connection for) has one set of `VouchedFor` rows with one component per vouched-for field. When this lands the refusal is gone, and the vouched set an operation admits belongs to the accepting type that admitted it: a vouched key names its accepting type, its rows have that type's own vouched-for fields in that type's own `vouchesFor` order, so a connection source sets, and a type's policies test, only the values vouched for that type, under the names it chose. A request presenting vouchers for two accepting types is read under one set per type, each capped on its own, as two aliased `_entities` fields already are. Origin: [issue 602](https://github.com/sikt-no/graphitron/issues/602). This is a breaking change to the connection contract for every build that accepts vouchers, one shape or several; the migration is mechanical (*Migration* below).

## Motivating case

The issue's event-log subgraph accepts a voucher on a case (`Sak`) vouching for `sokerId opptakKode organisasjonskode opptakEier`, and its policies decide access from those four values. It now wants data that belongs to the applicant rather than to one case (the applicant's activity sessions, later the applicant's own event log), on a field of the applicant type vouched by the subgraph that owns applicants. An applicant has no single admission, organisation or admission owner, so its voucher vouches for other values. That second `@accept` is refused today, and the workaround exposes the applicant's data on every case (`Sak.sokersesjoner`), repeating the same answer on each of the applicant's cases.

What this item does not lift: a vouched-for field still reads one column of the accepting type's own table (`VOUCHER_VOUCHED_FOR_NOT_A_COLUMN`). The issue's example applicant shape, `sokerId` "plus the organisations allowed to see the applicant", is a list per applicant and stays refused; an applicant voucher vouching for `sokerId` alone, or for scalar columns of the applicant's table, is what this item makes buildable. Vouching for a list of values per entity, flattened into one row per element, is R1277, which comes after this item.

## Terms

* *Accepting type*: an object type marked `@accept(scope:, vouchesFor:)`, whose `_entities` representations carry a voucher.
* *Shape*: the vouched-for fields of one `@accept`, each with the Java type of the column it reads; stored per accepting type in `graphitron_accept_shape`.
* *Vouched set*: the distinct vouched-for rows one operation admitted into one connection key, capped by the runtime's `VouchedValueLimit` (1000 by default).
* *Lane*: the root field (by result key) a set is admitted under; today's sets are keyed by lane alone (`OwnedConnections.vouchedSetsByLane`).

## Design

### The set is per accepting type

Three forks were weighed (*Other solutions we've considered*): a set per distinct shape, a set per accepting type, and the key's form. This plan takes **a set per accepting type, in a sealed key**:

* A vouched key names the accepting type that admitted its set. Two accepting types never share a set, even where their shapes agree: two types vouching for `eierId` over the same column type are read on two keys, two leases, in one fetch. Today they share one.
* That reverses the ruling "The set is type-blind" (Filip, 2026-11-24, in `docs/architecture/reference/runtime-extension-points.adoc`, and stated in `docs/manual/how-to/voucher-handover.adoc` § 4 and the generated `ConnectionKey` javadoc). The ruling accepted sharing because "there is no known case of an issuing subgraph vouching for a value to a caller for one accepting type and not for the other"; the issue is the case against keying by values alone, since two types with different shapes cannot share a row type at all, and a set per shape would still let a type's policies see values vouched for another type that happened to share its shape. **Amended, signed off by Filip (2026-12-18).**
* What it deletes: the "first accepting type by name" every reader works out for itself (`AcceptVouchedForQuery`'s `min(type_name)`, `EntityAcceptQuery`'s `heldPosition` reordering, the defect rule's `fa` subquery), the `VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS` arm of `graphitron_entity_key_vouched_for_entry_defect_rule.sql`, its registration in `graphitron-model.sql`, and `AcceptVouchedForQuery`'s hand-written join, which restates the stored `graphitron_accept_shape` rule; that relation becomes the query's source instead of the deleted arm's. No shape-class or graph-grain order relation is needed: each type's order is the `position` of its own vouched-for fields as written, which the store already holds at the grain the fact is about (`graphitron_voucher_vouched_for.position`, copied into `graphitron_accept_shape.position`).

### The generated key

In a build that accepts vouchers, `ConnectionKey` becomes a sealed interface, its arms records nested in it:

```java
public sealed interface ConnectionKey permits ConnectionKey.Own, ConnectionKey.VouchedSak, ConnectionKey.VouchedSoker {
    /** The request's own key: no vouched value. */
    record Own() implements ConnectionKey {}
    /** Values vouched for Sak, admitted by one operation under one root field. */
    record VouchedSak(Set<Row> vouchedFor) implements ConnectionKey {
        public record Row(Integer sokerId, String opptakKode, String organisasjonskode, String opptakEier) {}
        // compact constructor: non-empty, no null row, unmodifiable copy in admission order
    }
    record VouchedSoker(Set<Row> vouchedFor) implements ConnectionKey {
        public record Row(Integer sokerId) {}
    }
    record Carried(ConnectionKey key, Object voucher) {}   // unchanged, not an arm
    static ConnectionKey defaultSource() { return new Own(); }
    static ConnectionKey keyIn(Object localContext) { ... }  // unchanged
}
```

* One arm per accepting type, named `Vouched<Type>`, emitted in type-name order (emission order only; nothing reads it as a choice). The prefix keeps an arm from colliding with `Own`, `Carried` or `ConnectionKey`, and the row is `Row` so no type name can collide with it.
* `Row`'s components are the type's vouched-for fields in its own `vouchesFor` order, each typed by the column it reads, boxed.
* Every string names fields and never a value or a count, as the key's and `VouchedFor`'s do today: `Own` prints `ConnectionKey.Own[]`; an arm prints `ConnectionKey.VouchedSak[sokerId, opptakKode, organisasjonskode, opptakEier]`, its components' names in `Row` order, whatever its set holds; a `Row` prints `ConnectionKey.VouchedSak.Row[sokerId, opptakKode, organisasjonskode, opptakEier]`. Each is an override, since a record's default would print the set, one row per admitted value, and so disclose how many values were vouched for.
* The arm's accessor stays `vouchedFor()`, so a source's body changes from `key.vouchedFor()` to the arm's.
* `forVouchedFor(Set)` and `hasVouchedFor()` go: an arm's canonical constructor is the factory and refuses an empty set, and "has vouched values" is `!(key instanceof Own)`.
* The arms are a sum, not R1119's rejected cross product: a set is admitted under exactly one accepting type, and a build that accepts vouchers has no tenant column (`VOUCHER_ACCEPT_WITH_TENANT_COLUMN`). Tenant pairing, when it comes, adds a tenant component inside each arm and multiplies nothing. R1119's *Other solutions* entry rejecting a sealed key, and its ruling "`ConnectionKey` is a record with one `Optional` per part", **are amended for builds that accept vouchers, signed off by Filip (2026-12-18)**; tenant and no-part builds keep today's record.
* Consumers on Java 17 have no pattern `switch`: the manual's sources are written as an `instanceof` chain, ending in the own key.

One contract whatever the number of accepting types: a build with one accepting type gets one `Vouched<Type>` arm beside `Own`, not today's record. Special-casing one shape would put two contracts in the emitter and make adding a second `@accept` the breaking change instead.

### What changes in the emitter

`ConnectionKeyShape` stays the one decision, read from the store by `ConnectionKeyShape.read`, never through `GraphitronSchema`:

* `vouchedFor: List<VouchedForPart>` becomes `accepting: List<AcceptingKey>`, one per accepting type, `AcceptingKey(String typeName, List<VouchedForPart> parts)`. `hasParts()` reads the tenant or a non-empty `accepting`; the constructor's tenant-or-vouchers exclusion and the `vouchedRoutes` precondition carry over against `accepting`.
* `AcceptVouchedForQuery.read` reads `graphitron_accept_shape`, grouped by `type_name`, each type's rows in its own `position` order, `field_name` and `binding_type` as stored. Its hand-written join (vouched-for field, `@accept` application, field, table type, occurrence column, `sql_column`) goes, since it restates `graphitron_accept_shape_rule.sql`, and the `first` subquery goes with it. It adds no `binding_type IS NOT NULL` filter: a NULL is refused upstream (`VOUCHER_VOUCHED_FOR_NOT_A_COLUMN`), a graph with a defect reaches no emitter, and `Field`'s `requireNonNull` stays as the loud check on that guarantee, where today's inner joins drop such a row silently. `@accept` is non-repeatable on an object, so one type is one shape.
* `EntityAcceptQuery.read` orders each type's `vouchedFor` by its own `av.POSITION`; `heldPosition` goes. It stays on `graphitron_voucher_vouched_for`, since it needs the column's name, jOOQ name and database type, which `graphitron_accept_shape` does not carry, and its `position` is the one `graphitron_accept_shape.position` copies, so the two readers cannot disagree on order. `EntityKeyQuery` inherits the change with no edit.
* `ConnectionRuntimeClassGenerator.connectionKey` emits the sealed interface above where `accepting` is non-empty (today's `vouchedFor().isEmpty()` branch); tenant and no-part builds are untouched. The `accepts` gate (`!shape.vouchedFor().isEmpty()`, line ~365) and `GraphQLRewriteGenerator`'s gate to the facade (~852) read `accepting`.
* The acquisition guard in `OwnedConnections` (`if (key.hasVouchedFor() && !vouchedKeys.contains(key))`, emitted where `accepts`) becomes `if (!(key instanceof ConnectionKey.Own) && !vouchedKeys.contains(key))`, with its comment and message unchanged: any arm is a vouched key and must be one the operation closed.

### Admission, sets and the cap

* The carrier's open set is keyed by lane **and accepting type**: `vouchedSetsByLane` becomes a map keyed by (lane, type). A representation of a second accepting type under the same root field opens that type's own set; one fetch presenting both types closes two sets on two keys.
* `VouchedSet` holds the rows of one arm and closes into that arm's key (`closeVouched` builds `new Vouched<Type>(admitted)`); `admitVouched` takes the accepting type with the row. Whether that is a generic set with a per-type key builder or one generated admission per type is the implementer's; the per-type `admit<Type>Voucher` the dispatch already emits (`EntityFetcherDispatchClassGenerator.admitVoucher`) constructs the type's own `Vouched<Type>.Row` in place of the graph's `VouchedFor`.
* The cap: each set, and so each key, is capped on its own, by the one answer `VouchedValueLimit` gives per operation, asked once, with the environment of the first field presenting a value, as today. Two accepting types under one root field may so admit up to twice the cap between them, as two aliased root fields may today.
* Field markers: a field the voucher routes admits its parent's voucher through its parent type's `admit<ParentType>Voucher` (`TenantDslEmitter.voucherAdmission`), so it already knows its type; it joins that type's set in its lane. `vouchedRoutes` stays a set of coordinates; a route's shape is its parent type's, reached by join, not restated per occurrence.
* The verifier is untouched: `VoucherRuntime.Verifier.verify` already checks the signed type, the scope and the vouched-for names per call.

### Store

* Delete the `VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS` arm of `graphitron_entity_key_vouched_for_entry_defect_rule.sql` and its row in the defect registry in `graphitron-model.sql`, with its comment.
* `graphitron_accept_shape` keeps its rows and gains its reader, `ConnectionKeyShape.read` through `AcceptVouchedForQuery`, in place of the defect arm that goes. No DDL change; its comments are rewritten to name that reader: the `meta_relation` reason (today "The vouched-for defect rule asks it four times in one arm…") says it states each accepting type's shape for the key's arm; the `field_name` comment drops "by which two shapes are compared" (the key holds without the comparison, a field being unique per application); the `type_name` and `position` comments stop saying the row is held to the first accepting type, `position` being the field's place in its own `@accept`, which its type's `Row` takes.
* No new relation. The architect suggested a stored shape-class representative per accepting type; under a set per type nothing reads one (see *Other solutions*).

### Absorbs R1243

R1243 ("The vouched-for order is stored once, at graph grain") exists because `AcceptVouchedForQuery` and `EntityAcceptQuery` each derive the first accepting type's order and could drift. Under this plan there is no graph-grain order to store: each reader reads the type's own `position`. Its acceptance test carries over as this item's (the generated `Row` and the dispatch's construction agree on `scenarios/voucher-accept-two-orders`, each type in its own order). **Proposed:** R1243 is discarded as absorbed in the Spec → Ready sign-off commit, its `Discarded:` changelog line naming R1275.

## Migration

For a consumer of a build that accepts vouchers:

* `ConnectionSource.acquire` tests the key's arm: `if (key instanceof ConnectionKey.VouchedSak sak) { ... sak.vouchedFor() ... }`, one branch per accepting type, the own key last. A row's components are read off `ConnectionKey.VouchedSak.Row` in place of `ConnectionKey.VouchedFor`.
* A build whose accepting types share one shape and whose policies read one session setting may set the same setting in each branch, keeping its policies; it is read on one connection per type now, not one for both.
* `ConnectionKey.forVouchedFor(set)` in tests becomes the arm's constructor; `hasVouchedFor()` becomes `!(key instanceof ConnectionKey.Own)`.
* SDL is unchanged. Both subgraphs need not deploy together: the voucher's format does not change.

The commit that lands it carries `feat(R1275)!:` and a `BREAKING-CHANGE:` footer stating the first bullet.

## Docs

* `docs/manual/reference/directives/accept.adoc`: drop the `VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS` row; *How a voucher is read* step 4 (admission into a `ConnectionKey.VouchedFor` row) names the type's own set and `Row` (the example's `ConnectionKey.VouchedVgsResultat.Row::eierId`), and step 5 ("the generated `ConnectionKey` whose `vouchedFor()` is the whole admitted set") the type's `Vouched<Type>` arm; the paragraph after the steps ("for the key whose set is empty it returns the request's own connection") says the source tests the arm and returns the request's own connection for `Own`; the cap paragraph says a set per root field per accepting type; *Migrating from the voucher key* step 5 (`ConnectionKey.vouchedFor()` as `ConnectionKey.VouchedFor` rows) reads the arm's `vouchedFor()` and its `Row`; a migration subsection for this change.
* `docs/manual/how-to/voucher-handover.adoc`: § 4's source and "The set is type-blind" paragraph rewritten (a set belongs to its accepting type); § 5's cap bullet ("One request can hold several sets side by side") names the per-type sets; § 6's third bullet ("It is in practice the build's one accepting type") goes, since a second per-entity type with a key of its own is now valid; § 6's source uses the arm; *Migrating from the voucher key* step 2 ("A `ConnectionSource` reads `ConnectionKey.vouchedFor()` as rows…") reads the arm's `vouchedFor()`, and the migration section for this change uses the arm. The included `examples/voucher-handover.graphqls` keeps compiling as it is.
* `docs/architecture/reference/runtime-extension-points.adoc`: the type-blind ruling restated as amended; the contract bullet "Tenancy is not a mode" says a build that accepts vouchers has a sealed key, an arm per accepting type; the paragraph on per-root-field sets ("Each root field of an operation admits into sets of its own") adds the accepting type to what a set is keyed by. `VouchedFor` is named only in the two manual pages above.
* The generated `ConnectionKey` javadoc stops saying the set is type-blind.

## Tests

* **Store (fact documents, `graphitron-model`).** `defects/voucher-accept-shapes.graphqls` becomes a valid schema: moved to `scenarios/` (renamed for what it now shows, e.g. `voucher-accept-shapes.graphqls`), asserting no `graphitron_entry_defect_site` row and `graphitron_accept_shape` rows per type in each type's own order, the rows `AcceptVouchedForQuery` now reads. `defects/voucher-accept.graphqls` drops the `Store` row of `VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS` from both claims, keeping `VOUCHER_ACCEPT_UNGUARDED`. `scenarios/voucher-accept-two-orders.graphqls`'s description stops saying Registration is held to Enrolment's order.
* **Emitter queries (`graphitron`, unit tier).** `EntityKeyQueryTest.aSecondAcceptingTypesFieldsAreInTheFirstTypesOrder` flips to "each accepting type's fields are in its own order" over the two-orders scenario; `VoucherRuntimeGateTest.anAcceptingGraphsConnectionKeyHasOneVouchedForPartPerFieldTypedByItsColumn`, the existing `ConnectionKeyShape.read` test, is reworked to read `accepting()` (one `AcceptingKey` for `VgsResultat` with its `eierId` part), and a second case over the shapes scenario returns one `AcceptingKey` per type, each with its own parts in its own order.
* **Generated key (`graphitron`, compiles and calls the output).** `RequestRejectionCarrierTest` moves to a two-type shape: per-(lane, type) sets, each capped on its own; a second type under the same lane opening its own set; the strings pinned as *The generated key* states them, replacing today's `ConnectionKey[eierId, orgId]` and `ConnectionKey[]` assertions (`ConnectionKey.Own[]`, an arm naming its components and not its set's size, `Row` naming no value); the acquisition guard refusing an arm the operation did not close; an arm refusing an empty set; `defaultSource()` the own key; reflection on `ConnectionKey$VouchedSak$Row` in place of `ConnectionKey$VouchedFor`. `VoucherDispatchTest`, `VoucherFieldDispatchTest` and `VoucherKeyFieldExecutionTest` read the arm.
* **Execution (`graphitron-sakila-example`, PostgreSQL).** A second accepting type of a different shape beside `VgsResultat`: a new table in `graphitron-sakila-db`'s `init.sql` (e.g. `vouched_applicant`, keyed by an `INTEGER` applicant id, its policy reading its own session setting), an accepting type vouching for that key in `accepting.graphqls`, and its issuing type in `issuing.graphqls` so the two fixtures still compose in CI. `VoucherAcceptExecutionTest` gains: one `_entities` request presenting vouchers for both types reads two leases, each key the type's own arm with only its own values; each set capped on its own; a policy on one table admits nothing vouched for the other. The existing tests keep their assertions: `VgsResultat` (type-marked) and `VgsRapport` (field-marked) share the shape `eierId` but are already read in two sets (`oneFetchHoldingATypeMarkedAndAFieldMarkedEntityAnswersBoth_theFieldStartingTheNextVouchedSet`); they now also differ by arm.

## Retired vocabulary

Swept at the Done gate across javadoc, comments, `.adoc`, fixture prose and test names:

* `ConnectionKey.VouchedFor` (the generated row nested in the key), `VouchedFor::` method references, and `VouchedFor` as a generated name; the row is now `ConnectionKey.Vouched<Type>.Row`.
* `forVouchedFor`, `hasVouchedFor`: the arm's constructor and `!(key instanceof ConnectionKey.Own)` replace them.
* `ConnectionKeyShape.VOUCHED_FOR_CLASS_NAME`, `vouchedForClassName`, `VouchedForPart`, `ConnectionKeyShape.vouchedFor(...)` (the accessor and the factories); now `accepting()`, `AcceptingKey`, `AcceptingKey.Part`, `vouchedClassName`, `rowClassName`.
* `VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS` (the code, its registry row, its defect page), surviving only in the two manual migration sections that name what changed.
* "type-blind", for the vouched set; "the first accepting type" (by name), and the paraphrase "held to the first's shape" or order.
* `vouchedSetsByLane` (now `vouchedSetsByLaneAndType`) and "one vouched key" of the operation.

Intended survivors: `AcceptVouchedForQuery`, `graphitron_voucher_vouched_for` and the `vouchedFor()` accessor, which each arm keeps by design.

## Signed off

Filip signed off 1, 2 and 4 on 2026-12-18; 3 follows from 1 and lands with the Spec → Ready commit.

1. "The set is type-blind" (Filip, 2026-11-24) is amended: a vouched set belongs to the accepting type that admitted it. The ruling "A set of vouched-for values shares one vouched connection" (Filip, 2026-11-23) stands: the leases one fetch takes grow with the accepting types it presents, which the schema bounds, not with the length of a list.
2. R1119's rejection of a sealed `ConnectionKey` is amended for builds that accept vouchers: the key is sealed, `Own` and an arm per accepting type, and the break is taken once, a build with one accepting type included. Tenant and no-part builds keep the record.
3. R1243 is discarded as absorbed (*Absorbs R1243*).
4. Arms are named `Vouched<Type>` from the accepting type's name, each with a nested `Row`; no authored name.

## Other solutions we've considered

* **A set per distinct shape** (types whose shapes agree share a set, today's sharing kept). Keeps the type-blind ruling and today's one lease for same-shape types, but: a shape has no author-given name, so the arm's name would come from the first type by name (adding an unrelated type that sorts first renames another type's arm, a breaking change caused by an addition) or from the field names (colliding on same names over different column types); it needs a stored shape-class relation and keeps "first by name" alive as R1243 at shape grain; and the goal's "a type's policies see only the values vouched for that type" is false for types sharing a shape.
* **One key record with an optional set per shape or type** (R1119's record form, extended). Admits 2^N states where N+1 occur, since a set is admitted under one type; the compact constructor would refuse at runtime what the sealed form makes unrepresentable.
* **Keep today's record for a build with one accepting type**, the sealed form only from the second. No break for single-shape consumers now, but two contracts in the emitter, and the break lands on whoever adds the second `@accept`.
* From the issue: reuse the case shape for the applicant with only `sokerId` filled (not possible: each vouched-for field must read a column of the accepting type's own table); carry the applicant id in the token instead (covers the applicant's own access, not staff access, which must follow the owning subgraph's decision).

## Architect consultation (take-up)

Raised, and what this plan did with it:

* The store decides none of the forks; store a shape-class representative per type if sets are shared. Taken as framing; under a set per type no reader needs a representative, so no relation is added.
* Absorb R1243 rather than build it at graph grain. Taken (*Absorbs R1243*), proposed for sign-off.
* No consumer-visible name from "first by name"; the model names no generated class. Taken: arms are named by the authored type name in the emitter.
* The arms are a sum, so R1119's case against a sealed key does not carry over; state it as an amendment. Taken (*Signed off* 2).
* One contract whatever the shape count; take the break once. Taken.
* The goal sentence contradicted a set per shape. Resolved by choosing a set per type.
* Routed fields reach their shape by join. Taken.
* Prose beyond the first list (§ 6's third bullet, § 5's cap bullet, `runtime-extension-points.adoc`, `emitter-conventions.adoc`). Taken (*Docs*), except `emitter-conventions.adoc`, which names no voucher type.
* Test the emitted key by compiling and calling it, and move the refusal's fact documents to where their claim now holds. Taken (*Tests*).

## Architect consultation (review round 2, the store fork)

Asked whether `graphitron_accept_shape` should gain a reader or be retired once the defect arm goes:

* Give it the reader: `AcceptVouchedForQuery` rebuilds the relation's own rule by hand, and a relation that already holds the fact at the reader's grain is extended, not shadowed (`modeling-discipline.adoc`, "A missing fact is a capture question first"). Taken (*What changes in the emitter*).
* Its stated purpose changes with its reader: the `meta_relation` reason and the column comments name the defect comparison and must name the new reader. Taken (*Store*).
* `EntityAcceptQuery` reading `position` off `graphitron_voucher_vouched_for` is two readers of one base fact, which is fine; do not widen `graphitron_accept_shape` with more `sql_column` attributes. Taken. The architect noted the field-to-column join is spelled in three places and that carrying the column's key would be the stronger shape; no page rules on it and this item does not need it, so it is left as a candidate ruling, not taken here.
* No `binding_type IS NOT NULL` filter: a defective graph reaches no emitter, and the reader's `requireNonNull` is the loud check. Taken.

## Implementation notes (handover)

Landed in `d000835` (the feature), `ae1d2d0`, `89c12df` and `027f7d4`. Round 3's two non-blocking notes are taken: *Retired vocabulary* lists what the sweep greps for, and `EntityKeyQueryTest.theKeysRowAndTheDispatchsConstructionAgreeOnEachTypesOrder` pins the key's `Row` order against the dispatch's construction on `scenarios/voucher-accept-two-orders`. The sakila fixtures gain a second accepting type of another shape, `Soker` on `vouched_applicant`, with its own policy; `VoucherAcceptExecutionTest` reads two leases in one fetch, caps each type's set on its own, and shows each type's policy admitting nothing of the other's. Rover composition of the two voucher fixtures runs in CI only and was not run here.

## Architect consultation (pre-handover)

Raised, and what was done with it:

* The cast reading an open set back from its slot was sound only by a comment: the slot was keyed by the accepting type's name, so a caller naming one type with another's row would compile and fail at runtime (`development-principles.adoc`, "Every invariant has an enforcer"). Taken (`ae1d2d0`): `admitVouched` takes the row's class, and the slot is keyed by it, so the class, the value and the arm agree on `R` at every caller.
* `VoucherDispatchTest`'s class javadoc kept the retired "one vouched key". Taken (`ae1d2d0`).
* The agreement test compares field names, not types. Left as is: a type disagreement fails the generated code's compile, which is an enforcer already.
* Checked clean: the defect rule carries only `VOUCHER_VOUCHED_FOR_NOT_A_COLUMN`; the arm and row names are formed in one place in `ConnectionKeyShape`; no JavaPoet type reaches the Query rows; the three pages describe the sealed key and the per-type set.

The verification build also asked the amended rulings in `runtime-extension-points.adoc` to be stated in the page's own voice (`check-dated-attributions`); the record of Filip's 2026-12-18 sign-off is in `89c12df`'s message.

## Reviewer findings

### Round 1: Spec → Ready (session_01FY5Uvuk2PQmCCRibWnzz4o, 2026-12-17)

Verdict: sign-off withheld. The goal is clear and reachable: a consumer can say what changes (a sealed key with an arm per accepting type, the refusal gone, a mechanical migration), and the set-per-type choice dissolves the "first accepting type by name" every reader derives today. The findings are one store question the plan leaves open, one gap in the generated contract, and the rulings the plan needs before it is Ready.

1. **`graphitron_accept_shape` loses its only reader (gate question 2).** Its one production reader is the `VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS` arm this plan deletes. `AcceptVouchedForQuery` and `EntityAcceptQuery` read `graphitron_voucher_vouched_for.position`, not `graphitron_accept_shape`, so *Design*'s "each type's order is its own `position` in `graphitron_accept_shape`" names a relation no reader of the order reads, and *Store*'s "No DDL change" leaves a stored relation with an owner and no consumer. Its `meta_relation` note ("The vouched-for defect rule asks it four times in one arm…") turns false, and the *Tests* bullet asserting its rows pins a fact nothing uses. The plan owes a choice: give it the reader, `AcceptVouchedForQuery` reading `graphitron_accept_shape` grouped by `type_name` in `position` order (its rule already is that query's join: the `@accept` application, the field, the table type, the occurrence column and the column's binding type, without the first-type filter, so the query's own join dissolves into it); or retire it (DDL, `graphitron_accept_shape_rule.sql`, its staging in `EntityKeyAlternatives`, its `meta_relation` and gatherer rows, its `RelationRegistrationGateTest` registration, the two-orders document's claim on it). The first extends a relation already stored at the grain the reader wants, so it looks like the better fit, but the plan should say which and name what it deletes.

2. **The arms' `toString` is unspecified (gate question 1).** Today the key's string is a pinned contract that names fields and never values or their count: `RequestRejectionCarrierTest` asserts `ConnectionKey[eierId, orgId]` and `ConnectionKey[]`. The plan specifies `Row`'s `toString` only. A record arm's default `toString` renders its set, one `Row` per admitted value, so the key's string grows with, and discloses, how many values were vouched for, and `Own`'s default reads `Own[]`. State each arm's `toString` (the arm and its components, no value, no count) and pin it in *Tests* beside `Row`'s.

3. **The open sign-offs block Ready.** Items 1 and 2 of *Open for sign-off* amend rulings, which is Alf's or Filip's to sign off, not the reviewer's, and item 4 is a fork the plan answers but leaves open. Record each decision in the body once made, as *Capturing a ruling is a decision* in `roadmap/workflow.adoc` asks. For item 1, say how a set per type sits beside the ruling "A set of vouched-for values shares one vouched connection" (Filip, 2026-11-23, `runtime-extension-points.adoc`): the leases one fetch takes now grow with the number of accepting types it presents, which the schema bounds, not with the length of a list, which was that ruling's reason. Stated, the amendment can be signed off as narrow; unstated, a reader may take it as reopening that ruling too. Item 3 (discarding R1243) follows from items 1 and 4 and needs no separate decision.

4. **Sites the plan does not name (gate question 2, small).** Each reads the record form the plan removes:
   * The acquisition guard in `OwnedConnections` (`ConnectionRuntimeClassGenerator`, the `key.hasVouchedFor() && !vouchedKeys.contains(key)` check) calls `hasVouchedFor()`, which *The generated key* deletes; name its replacement.
   * `VoucherRuntimeGateTest.anAcceptingGraphsConnectionKeyHasOneVouchedForPartPerFieldTypedByItsColumn` is the existing `ConnectionKeyShape.read` test and reads `shape.vouchedFor()`; *Tests* asks for "a `ConnectionKeyShape.read` test" as though new. Rework this one.
   * `accept.adoc`: besides step 4, step 5 ("the generated `ConnectionKey` whose `vouchedFor()` is the whole admitted set"), the paragraph "for the key whose set is empty it returns the request's own connection", and step 5 of *Migrating from the voucher key* (`ConnectionKey.VouchedFor` rows). `voucher-handover.adoc`'s *Migrating from the voucher key* step 2 likewise reads `ConnectionKey.vouchedFor()`.

### Round 2: Spec → Ready (session_01FY5Uvvqv7mub3Rvc64kxqJ, 2026-12-18)

Verdict: sign-off withheld. Question 1 passes: a consumer of a build that accepts vouchers gets a sealed `ConnectionKey` with `Own` and one `Vouched<Type>` arm per accepting type, each arm's rows holding only the values vouched for that type in its own `vouchesFor` order, and may now declare a second `@accept` of a different shape; every code, test and fact-document name in the plan exists as given. Round 1's finding 3 is resolved by *Signed off*. Findings 1, 2 and 4 are unchanged in the body since round 1 (the sign-off commit says as much), and each still holds against the tree, so the plan is not yet one an implementer can take as-is (question 2 for 1 and 4, question 1 for 2).

1. **Round 1, finding 1 stands: name the reader of the per-type order.** `AcceptVouchedForQuery` and `EntityAcceptQuery` still read `graphitron_voucher_vouched_for.position`; `graphitron_accept_shape`'s only production reader is the defect rule's `VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS` arm, which this plan deletes. *Design* ("each type's order is its own `position` in `graphitron_accept_shape`"), *Store* ("No DDL change") and the shapes-scenario claim on `graphitron_accept_shape` rows in *Tests* therefore describe a relation nobody will read. Satisfied by the plan choosing, and naming what goes: either `AcceptVouchedForQuery` (and, if it applies, `EntityAcceptQuery`) reads `graphitron_accept_shape`, its join dissolving into the relation's rule; or the relation is retired with its DDL, `graphitron_accept_shape_rule.sql`, its staging in `EntityKeyAlternatives`, its `meta_relation` and gatherer rows, its `RelationRegistrationGateTest` registration and the two-orders document's claim.

2. **Round 1, finding 2 stands: specify the arms' and `Own`'s `toString`.** Today `connectionKey` overrides the key's `toString` to `ConnectionKey[]` or `ConnectionKey[eierId, ...]`, a pinned contract that names fields and never values or their count. The plan specifies only `Row`'s. A record arm's default renders its whole set, which discloses how many values were vouched for, and `Own`'s default reads `Own[]`. Satisfied by stating each arm's string (arm and component names, no value, no count) and `Own`'s, and pinning both in *Tests* beside `Row`'s.

3. **Round 1, finding 4 stands: name the record-form sites still unnamed.** The `OwnedConnections` acquisition guard `key.hasVouchedFor() && !vouchedKeys.contains(key)` (emitted by `ConnectionRuntimeClassGenerator`) calls the method *The generated key* removes; `VoucherRuntimeGateTest.anAcceptingGraphsConnectionKeyHasOneVouchedForPartPerFieldTypedByItsColumn` is the existing `ConnectionKeyShape.read` test and reads `shape.vouchedFor()`, so *Tests* should rework it rather than ask for a new one; `accept.adoc` step 5 (`vouchedFor()` is the whole admitted set), the paragraph on the empty set returning the own connection, and step 5 of *Migrating from the voucher key*, plus `voucher-handover.adoc`'s *Migrating from the voucher key* step 2, all read the record form and are missing from *Docs*.

Corrected in this commit: `GraphQLRewriteGenerator`'s facade gate is at line ~852, not ~826.

### Round 3: Spec → Ready (session_01FY5UvsnzgDyhYorKtpDdRo, 2026-12-18)

Verdict: signed off. Question 1: a consumer of a build that accepts vouchers gets a sealed `ConnectionKey`, `Own` and one `Vouched<Type>` arm per accepting type, each arm's `Row` holding only that type's vouched-for values in its own `vouchesFor` order, its source branching by `instanceof`; a second `@accept` of a different shape builds. Question 2: the plan extends what is there (the carrier's per-lane sets gain the type, the dispatch's per-load set and per-type `admit<Type>Voucher` already carry it, `graphitron_accept_shape` gains the reader its rule already restates), and round 2's three findings are answered in the body. R1243 is discarded in this commit, per *Signed off* 3.

Non-blocking, for the implementer:

* The item retires vocabulary (`ConnectionKey.VouchedFor`, `forVouchedFor`, `hasVouchedFor`, `VOUCHED_FOR_CLASS_NAME`/`vouchedForClassName`, `VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS`, "type-blind", "first accepting type by name") but has no `## Retired vocabulary` section, which the Done gate's sweep greps from (`roadmap/workflow.adoc`, Item file conventions). Add it before In Review. The sweep would catch passages *Docs* does not name: `voucher-handover.adoc` § 4's opening ("a set of `ConnectionKey.VouchedFor` rows") and "The key whose set is empty is the request's own connection", § 6's fourth bullet (`VouchedFor::nasjonalId`), and the comment above `defects/voucher-accept.graphqls`'s claim ("held to the first's shape").
* *Absorbs R1243* carries over R1243's acceptance test, the shape and the dispatch agreeing on `scenarios/voucher-accept-two-orders`, but *Tests* checks each side on its own: the dispatch's order on two-orders, the shape's on the shapes scenario. Pin the agreement directly (both columns are `Int`, so a disagreement would swap values silently rather than fail to compile).
