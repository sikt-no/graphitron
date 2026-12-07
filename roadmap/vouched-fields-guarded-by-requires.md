---
id: R1207
title: "A field marked @requiresVoucher is guarded by @requires, so an issuer can be an ordinary entity"
status: Spec
bucket: feature
priority: 3
theme: service
depends-on: []
created: 2026-11-23
last-updated: 2026-12-07
---

# A field marked @requiresVoucher is guarded by @requires, so an issuer can be an ordinary entity

## Goal

An issuing subgraph (A, the one that signs a *voucher*: a token saying "this caller may see the rows of
these owners") can put `@issue` on an ordinary entity, a type keyed by its id and returned by root
fields, instead of on a dedicated type that absorbs and withholds every field it carries. The accepting
subgraph (B, the one whose database turns the voucher into access) marks each field the voucher guards
with `@requiresVoucher`, and Graphitron mints federation's `@requires` on it, so the router fetches the
voucher from A and hands it to B whenever a client asks for that field, whichever key it jumped by. A
client then reads `sak { tittel hendelser { ... } }` with no hop through an issuing type. There is one
form: the first form's absorbing, withholding and voucher keys go in the same breaking release, with a
migration section in the voucher how-to.

What an author writes today (the first form, with R1199's set key as shipped, `vouchesFor` naming B's
key field):

```graphql
# Subgraph A: a dedicated issuing type. Every field is absorbed into the voucher and withheld; it may be
# no node, carry no @key and be returned by no root field. A publishes `internalGraphitronVoucher` alone,
# keyed by it, resolvable: false.
type Sak @table(name: "sak") @issue(scope: "sakshendelser", ttl: "PT5M", vouchesFor: "id") {
  id: ID! @field(name: "sak_id")
}

# Subgraph B: reached only through the voucher key Graphitron mints, @key(fields: "internalGraphitronVoucher").
type Sak @table(name: "sak") @key(fields: "id")
    @accept(scope: "sakshendelser", vouchesFor: "id") {
  id: ID!
  status: String!
  hendelser: [Sakshendelse!]! @reference(path: [{key: "sakshendelse_sak_fkey"}])
}
```

What an author writes after this item:

```graphql
# Subgraph A: an ordinary entity, keyed by the id it shares with B and returned by a root field.
type Query { sak(id: ID!): Sak }
type Sak @table(name: "sak") @key(fields: "id")
    @issue(scope: "sakshendelser", ttl: "PT5M", vouchesFor: "id") {
  id: ID! @field(name: "sak_id")
  tittel: String!
  # minted: internalGraphitronVoucher: String @inaccessible
}

# Subgraph B: reached by its own key; the field the voucher guards says so.
type Sak @table(name: "sak") @key(fields: "id")
    @accept(scope: "sakshendelser", vouchesFor: "id") {
  id: ID!
  status: String!                     # unguarded: read under the caller's own row-level security
  hendelser: [Sakshendelse!]!
    @reference(path: [{key: "sakshendelse_sak_fkey"}])
    @requiresVoucher
  # minted: internalGraphitronVoucher: String @external @inaccessible,
  #         and @requires(fields: "internalGraphitronVoucher") on hendelser
}
```

`@accept` loses its `key:` argument, and a voucher no longer carries a *lookup part* (the fields that
found one row in B): it carries only the *vouched-for values* (the access decision, here the sak's id),
and the representation's own key finds the row. A guarded field reached with a key and a `null` voucher
answers `null`. Everything below a guarded field reads on the *vouched connection* (the connection B's
connection source leases for the vouched-for values), as it does today.

R1199 (Done) is the base: its set key lets the vouchers in one `_entities` call carry many vouched-for
values and still resolve on one connection, which is what makes a list of saker resolve. R1208 is
absorbed here (see *Absorbed R1208*).

## Rulings this plan rests on

* 2026-11-23, Alf: correctness comes from `@requires` in B, not from the shape of A. R1119's refusals
  of `@issue` on a keyed type, a node and a type a root field returns, and its absorbing and withholding
  every authored field, were scoping for the first iteration.
* 2026-12-07, Alf, on the field marker: "Helt ok med `@requiresVoucher` i første versjon. Vi kan utvide
  dette senere om samme type kan akseptere flere vouchers." B marks each guarded field with an
  argument-less `@requiresVoucher`; `scope` and `vouchesFor` stay once on the type, in
  `@accept(scope:, vouchesFor:)` without `key:`. One voucher per type.
* 2026-12-07, Alf, on one form: "Ok med en form uten mellomperiode." Absorbing, withholding, A's minted
  `resolvable: false` key, B's voucher key and the three `VOUCHER_ISSUE_ON_*` refusals retire in one
  `feat!`.
* 2026-12-07, Alf, on the lookup part (`@accept(key:)`, `graphitron_accept_key`): "Enig, vi fjerner
  den." A voucher is no longer bound to one row.
* 2026-12-07, Alf, on a representation carrying a key and a `null` voucher at a guarded field: "Enig,
  da blir det null." Access never depends on the router's query plan.
* 2026-12-07, Alf: "Vi absorberer R1208."
* 2026-12-07, Alf, on Filip's 2026-11-24 ruling on which voucher section supplies each key field, which
  retires with the lookup section: "Jeg er ikke kjent med at vi trenger dette enda og vi går bort i fra
  bruk av @key for kommunikasjon av vouchers, så dette er trolig ikke lenger relevant."
* 2026-12-07, Alf, on the dispatch not comparing the vouched-for values with the representation's key,
  B's policies alone deciding which rows the values admit: "Jeg tror dette er ok, antagelsen om at det
  er `id` som blir vouchet holder ikke uansett."

The rulings entered `docs/architecture/explanation/fact-model.adoc` (the voucher passages) in this
item's `docs(R1207)` commit. This item supersedes R1119's rejection of `@requires` (R1119's *Other
solutions we've considered* and its round 1 response): that rejection rested on A's issuing type being
unreachable, which is the shape this item retires.

## Why `@requires` is correct

Verified in Apollo Router's source (`apollo-federation`, branch `dev`, read 2026-11-23):

* For a field carrying `@requires`, the planner builds the `_entities` input from the required fields plus
  a key of the type that selects no `@external` field (`inputs_for_require` and `locally_satisfiable_key`,
  the first such key in declaration order, `resolvable:` not consulted). So B's representation for
  `hendelser` is `{__typename, id, internalGraphitronVoucher}`, whichever key the router jumped by.
* B's `_entities` dispatch looks for a voucher before it chooses a key alternative (*Dispatch* below), so
  that representation is verified and read on the vouched connection with its subtree.
* A jump by another key reaches only fields without `@requires`, under the caller's own row-level
  security: a quiet `null` at worst, never more access.
* A field that is `null` in A's response is copied into the representation as `null`
  (`execute_selection_set` in `selection.rs`). A's voucher field is `String` on both sides since R1119's
  slice 8h, and A answers `null` for a row it cannot sign, so B may see a `null` voucher. A `null`
  voucher is no voucher: the guarded field answers `null`, and the request is not rejected.

## Store shape

* *Capture.* `@requiresVoucher` is captured as an `_entry` at the application's position, like every
  directive application.
* *The guard.* A stored `graphitron_voucher_guard` at field-definition grain, one row per field an
  accepting type guards, keyed `(graph_name, type_name, field_name)`, with foreign keys to
  `graphitron_field` and to `graphitron_voucher_field`. Written by the stage that writes
  `graphitron_voucher_field`; both are needed before the directive-applications stage, and
  `StageRosterGateTest` holds that order.
* *Refusals*, at the marker (names to settle at implementation):
  * a guard on a type without `@accept`;
  * a guard on a key field (a key field carries no `@requires`);
  * an `@accept` on a type with no resolvable authored key, which is what `VOUCHER_ACCEPT_WITHOUT_KEY`
    becomes: the router needs a key of B's own to jump by;
  * an `@accept` with no guarded field, which would publish an `@external` field nothing requires
    (Federation's `EXTERNAL_UNUSED`; confirmed in the router proof).
* *A side.* `graphitron_voucher_vouched_for` gets a foreign key to `graphitron_field` instead of to a
  member, and reads the column from `graphitron_occurrence_column`, as `EntityKeyQuery` does for
  `@accept`. `graphitron_voucher_component` loses its column resolution with the members. The
  `VOUCHER_MEMBER_*` refusals fold into `VOUCHER_VOUCHED_FOR_NOT_A_FIELD` and
  `VOUCHER_VOUCHED_FOR_NOT_A_COLUMN`, which A now raises as B does.
* *Component order.* The store states the `VouchedFor` component order once: `graphitron_accept_shape`
  gains a position, and every reader building or reading a vouched-for row reads it (*Absorbed R1208*).

## Minting

No new arms in `graphitron_directive_application_minted`: the fact model's grain rule bans deep unions.
A stage-written table of the voucher's minted applications holds one row per application:
`@inaccessible` on the voucher field in both roles, `@external` on B's voucher field, and
`@requires(fields: "internalGraphitronVoucher")` on each guarded field, read off
`graphitron_voucher_guard`. One arm of `graphitron_directive_application_minted` reads that table and
replaces today's `@inaccessible` arm. The federation `@link` imports widen to `@requires` and
`@external`.

`@requires` sits only on the accepting type's own guarded fields. Fields below a guarded field already
read on the vouched connection through the key their entity row hands down (R1119's slices 8e.1 to
8e.3), so nothing below needs a guard, and `graphitron_accept_reach` stays deleted.

`graphitron_minted_key` loses its `ISSUE` and `ACCEPT` roles; its CHECK narrows to `NODE`. The
`ACCEPT` arm of `graphitron_key_field_binding_rule.sql` goes with it.

## Dispatch

The voucher leaves the key alternatives. The entity carries an accepting fact beside its alternatives
(scope, voucher field, vouched-for fields in component order), and the dispatch reads:

1. if the representation carries a voucher, verify it and admit its vouched-for values; a `null`
   voucher is none, and a voucher that fails any check rejects the request as today;
2. pick the key alternative from the representation's key fields, as for any entity;
3. read the entity on the vouched connection where a voucher was admitted, on the request's own
   connection otherwise.

The dispatch does not compare the voucher's vouched-for values with the representation's key: with the
lookup part gone, the voucher decides the connection, and B's policies decide what it reads there.

Deleted: `EntityKeyQuery.Alternative.Voucher`, `EntityKeyQuery.KeySource`, `keySources`,
`RawAccept.decodesOnto`, the `vouchedForField` EXISTS in `EntityKeyQuery`;
`EntityKeys.voucherHasNoSelect`; the voucher-first comparator in `HandleMethodBody.priorityOrder`; the
`KeySource` switch in `EntityFetcherDispatchClassGenerator.emitVoucherArm` and its
`instanceof Voucher` skips. The codec's lookup section in `VoucherRuntime` goes: a token carries its
vouched-for section only. B's voucher field keeps its `VOUCHER` binding, so the walk's stand-down is
unchanged.

Built on store-side emitters only; nothing new enters the walk. R1228's nodes touch
`EntityFetcherDispatchClassGenerator` too: whoever takes this up claims the overlap on R1228's graph
before starting.

## A side

`@issue` may sit on any table-bound type: a node, a keyed type and a root-returned type included. The
voucher carries the `vouchesFor` fields' values, read off the row; the type's fields publish as usual,
and A writes its own `@key` (resolvable or not) where it shares the entity with B. `graphitron_voucher_member`,
its rule and the member anti-join that withheld absorbed fields go. `VoucherIssueQuery` and
`VoucherBindingQuery` lose their member joins; `VoucherBindingQuery.Rows` keeps its shape, so
`ProjectionCommands` is untouched.

## Absorbed R1208

R1208 asked that a generated accepting dispatch never put one vouched-for value into another field's
slot of the connection key. Today `emitVoucherArm` builds `new ConnectionKey.VouchedFor(vouched0,
vouched1, ...)` in the order `EntityKeyQuery` reads the vouched-for fields, by field name, while the
record's components come from `ConnectionKeyShape.vouchedFor()`, which `AcceptVouchedForQuery` builds,
also by field name. They agree only because both sort by name; two components of one Java type swapped
would compile, and only an execution test whose policy tests the pair would notice. The principles
architect raised it at R1199's review handover.

Here the order is stated once in the store, as a position on `graphitron_accept_shape`, and the
dispatch's vouched-for row and `ConnectionKeyShape.vouchedFor()` both read it. `emitVoucherArm`'s
name-order construction is replaced with the arm rather than fixed in place.

## Migration

The first form is in use: in fs-plattform, opptak issues from a dedicated type
(`VgsKompetanseoppnaelserForSokerGittNasjonalId`, every field absorbed and withheld) and kreg accepts
representations carrying only `{__typename, internalGraphitronVoucher}`. The order below is the only
one that composes at every step, and the router proof checks it:

1. kreg moves to R1199's shape on the current Graphitron: `vouchesFor` names the key, the lookup part is
   empty. A `VouchedFor` component is named for its vouched-for field
   (`ConnectionKeyShape.VouchedForPart.name`), so kreg's connection source changes with it, once.
2. opptak upgrades: its issuing type becomes an ordinary entity publishing the shared key and the voucher
   field. The old kreg is still keyed by the voucher, which the new opptak publishes.
3. kreg upgrades: adds `@requiresVoucher` to its guarded fields and drops the voucher key.

The reverse order cannot compose: a new kreg needs a key it shares with A, which the old opptak
withholds. `docs/manual/how-to/voucher-handover.adoc` carries this as its migration section, and the
`feat!` commit's `BREAKING-CHANGE:` footer says what each side changes.

## R1119's remaining work

R1119 is In Progress; before its Done it lists the composition check against the fixture's two served
SDLs and the first-client docs move into `federation-keys.adoc` and the security guide. Both would
describe the form this item retires. This item takes them over: one real-router harness serves as R1119's
composition check and this item's router proof, and the docs move lands in this item's prose. R1119
keeps the issue-side audit line and the tenant-part ruling, and its body is updated to say so when this
item is taken up.

## Router proof

Before implementation starts, two small subgraphs composed and served by a real router (Rover and the
router cannot be downloaded in the agent sandbox, so this runs in CI or on a developer machine):

* the two subgraphs compose, and the composition's behaviour on an `@external` field nothing requires
  (`EXTERNAL_UNUSED`) is checked, which settles the refusal above;
* for `sak { hendelser }`, one sak and a list, B receives `{__typename, id, internalGraphitronVoucher}`;
* an unguarded field reached by `id` receives no voucher, and reads under the caller's own row-level
  security;
* whether an unguarded field can ride in the fetch carrying the voucher (it would then read on the
  vouched connection with the entity);
* the three migration steps compose in order.

## Tests

* The `VOUCHER_ISSUE_ON_*` defect documents become valid schemas and move to `facts/scenarios/`. A
  branch about to land adds a `VOUCHER_ISSUE_ON_ROOT_TYPE` case for root connections; that code retires
  here too.
* Each new refusal gets a `facts/defects/` document.
* The dispatch's voucher-before-key check gets a unit-tier test calling the compiled dispatch directly,
  for a representation with `id` and a voucher, `id` alone, and `id` with a `null` voucher.
* Execution tests in `VoucherIssueExecutionTest` and `VoucherAcceptExecutionTest` for the new form: A
  issuing from a root-returned keyed entity; B reading a guarded list field for one and several saker on
  one vouched connection; an unguarded field under the caller's own access; a `null` voucher answering
  `null` at the guarded field.

## Prose owed in the implementing change

* `docs/manual/reference/directives/issue.adoc` and `accept.adoc`, and a reference entry for
  `@requiresVoucher`;
* `docs/manual/how-to/voucher-handover.adoc`, with the migration section;
* the directive descriptions in `graphitron-model/src/main/resources/no/sikt/graphitron/model/schema/directives.graphqls` (`@issue`, `@accept`,
  the new `@requiresVoucher`);
* `docs/architecture/explanation/fact-model.adoc`, if the shipped shape differs from the voucher
  passages updated in the `docs(R1207)` commit;
* `docs/architecture/explanation/defects-as-facts.adoc` § the voucher field name refusal;
* `docs/architecture/reference/code-generation-triggers.adoc`, where an entrance is "the one graphitron
  mints for a node or an accepting type": an accepting type is reached by its authored key;
* the retired codes' defect `.adoc` fragments;
* R1119's docs move (*R1119's remaining work*).

## Other solutions we've considered

* *A self-contained field directive*, `@requiresVoucher(scope:, vouchesFor:)` on each guarded field,
  `@accept` gone. It reads like the `@requires` it is, but scope and vouched-for fields are properties of
  the type's vouched connection, so two guarded fields of one type that disagree would need a refusal of
  their own, and the same arguments would be repeated on every guarded field. One statement on the type
  is simpler for one voucher per type; several vouchers per type can be added later.
* *Guarding every non-key field of the accepting type.* No author statement to capture, but a type could
  not mix public and vouched fields, and the guard would be a derivation rather than a captured fact.
* *Two forms with a transition release.* B is built without A's schema, so every reader would fork on a
  form it cannot see; and the three-step migration composes without one.
* *Keeping the lookup part as a check* against the representation's key. It repeats the navigation the
  key already does, keeps `graphitron_accept_key`, the key refusals and the codec's lookup section, and
  the access decision is the vouched-for values either way.
* *Reading a guarded field reached with a `null` voucher under the caller's own access.* What a caller
  could read would then depend on the router's query plan and on whether A could sign a row.

## Retired vocabulary

Directive surface: `@accept(key:)`; absorbed field, absorbing, withholding; the voucher key
`@key(fields: "internalGraphitronVoucher")` on either side; the lookup part, lookup section.

Store: `graphitron_voucher_member` (and its rule, and the member anti-join); `graphitron_accept_key`,
`graphitron_accept_key_rule.sql`; `graphitron_ast_accept_key_entry`; `graphitron_ast_accept_entry.key_fields`;
the `ISSUE` and `ACCEPT` roles of `graphitron_minted_key`; the `ACCEPT` arm of
`graphitron_key_field_binding_rule.sql`; the column resolution in `graphitron_voucher_component`.

Code: `EntityKeyQuery.Alternative.Voucher`, `EntityKeyQuery.KeySource` (`VouchedFor`, `Lookup`),
`keySources`, `RawAccept.decodesOnto`; `EntityKeys.voucherHasNoSelect`; the voucher-first comparator in
`HandleMethodBody.priorityOrder`; the `KeySource` switch in
`EntityFetcherDispatchClassGenerator.emitVoucherArm`; the codec's lookup section in `VoucherRuntime`;
the member joins in `VoucherIssueQuery` and `VoucherBindingQuery`.

Defect codes: `VOUCHER_ISSUE_ON_KEYED_TYPE`, `VOUCHER_ISSUE_ON_NODE`, `VOUCHER_ISSUE_ON_ROOT_TYPE`;
`VOUCHER_MEMBER_NOT_SCALAR`, `VOUCHER_MEMBER_COMPUTED`, `VOUCHER_MEMBER_COLUMN_UNRESOLVED`;
`VOUCHER_VOUCHED_FOR_NOT_ABSORBED`; `VOUCHER_ACCEPT_KEY_AMBIGUOUS`, `VOUCHER_ACCEPT_KEY_NESTED`,
`VOUCHER_ACCEPT_KEY_UNKNOWN`.

## Reviewer findings

### Round 1: Spec → Ready, request revisions (session_01WkW2JGrf27ThBhCLpdX5nu, 2026-12-07)

The goal is well communicated and, as far as the tree can check it, viable: an issuer becomes an ordinary
entity, B marks the fields the voucher guards, and a client reads them without a hop through an issuing
type. Every code symbol, table, rule file and defect code the spec names exists under that name, apart
from the new `graphitron_voucher_guard` and the already-deleted `graphitron_accept_reach`, which the spec
names as such. Two points fail question 2. In each, an implementer following the plan as written would
have to redesign it partway.

1. **The dispatch reads a null voucher in the way the rulings reject.** The Goal, *Why `@requires` is
   correct* and Alf's ruling say that a guarded field reached with a key and a `null` voucher answers
   `null`. *Other solutions we've considered* rejects reading such a field under the caller's own access.
   But *Dispatch* says "a `null` voucher is none" (step 1), picks the key alternative (step 2), and reads
   "on the request's own connection otherwise" (step 3). Followed literally, that is the rejected
   alternative: `hendelser` resolves under the caller's own row-level security. The plan never says where
   the `null` is produced. The dispatch only sees a representation, not the field the router wants. One
   option is to tell a representation whose voucher field is present but `null` (a `@requires` fetch)
   apart from one without the field (a plain key jump), and answer the first with a `null` entity as
   today's `emitVoucherArm` does. Another is to have the guarded field's own fetcher answer `null` when its
   entity was not admitted. The open router-proof question, whether an unguarded field can ride in the
   fetch that carries the voucher, decides which of these is correct: a `null` entity would also null any
   unguarded field in that fetch. The unit test "`id` with a `null` voucher" names no expected outcome.
   *Satisfied by:* a Dispatch section that says how a null voucher at a guarded field becomes `null`, and
   which representation shape triggers it. It should hold for either outcome of the ride-along question,
   or say which outcome it depends on. The unit test should state the expected result.

2. **Two store relations read from stages that run after them.** By `meta_gatherer`'s roster,
   `graphitron_voucher_field` is written by `voucher-members` (ordinal 1), and `graphitron_field` by
   `macro-expansion` (ordinal 2). So `graphitron_voucher_guard` cannot be written by "the stage that
   writes `graphitron_voucher_field`" and also carry a foreign key to `graphitron_field`: the referenced
   rows do not exist yet when that stage runs. In the same way, `graphitron_voucher_vouched_for` is
   written by `vouchers` (ordinal 9), but the A side says it "reads the column from
   `graphitron_occurrence_column`", which `occurrence-bindings` writes at ordinal 39. `EntityKeyQuery`
   can read that relation only because it is an emit-side reader that runs after every stage. B's
   `VOUCHER_VOUCHED_FOR_NOT_A_COLUMN` is raised in `entity-key-alternatives` (ordinal 48) for the same
   reason, so "which A now raises as B does" needs a stage too. CLAUDE.md's modeling discipline is that
   reads go upstream only. *Satisfied by:* naming the stage that writes the guard (it must come after
   `graphitron_field`'s writer and before `directive-applications`, which reads it for the minted
   `@requires`). Also say where A's vouched-for column is resolved and refused: either a stored relation
   in a stage downstream of `occurrence-bindings`, or the emit-side reader alone, with
   `graphitron_voucher_vouched_for` keeping only the field reference. Once members retire, also say
   whether `voucher-members` still has a reason to run before `macro-expansion`.

Non-blocking:

* The A side says A writes its own `@key` "(resolvable or not)". If B has a root field returning `Sak`, a
  guarded field reached from it needs the router to jump to A for the voucher. With A's key
  `resolvable: false`, that jump does not exist and composition will likely refuse the supergraph as
  unsatisfiable. That is worth adding to the router proof and to the how-to, since Graphitron cannot see
  across subgraphs to refuse it.
* `graphitron_key_field_binding`'s `kind` CHECK keeps `'VOUCHER'` only for the `ACCEPT` arm that retires.
  It could join the retired vocabulary.
