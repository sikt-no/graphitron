---
id: R1207
title: "@requiresVoucher marks a type or a field as read with the voucher's access, and a minted @requires carries the voucher to it, so an issuer can be an ordinary entity"
status: In Progress
bucket: feature
priority: 3
theme: service
depends-on: []
created: 2026-11-23
last-updated: 2026-12-08
---

# @requiresVoucher marks a type or a field as read with the voucher's access, and a minted @requires carries the voucher to it, so an issuer can be an ordinary entity

## Goal

An issuing subgraph (A, the one that signs a *voucher*: a token saying "this caller may see the rows of
these owners") can put `@issue` on an ordinary entity, a type keyed by its id and returned by root
fields, instead of on a dedicated type that absorbs and withholds every field it carries. The accepting
subgraph (B, the one whose database turns the voucher into access) marks what needs the voucher's
access with `@requiresVoucher`: the accepting type itself, when its row may be seen only with the
voucher, or one of its fields, when only that field may. A client then reads
`sak { tittel hendelser { ... } }` with no hop through an issuing type. There is one form:
the first form's absorbing, withholding and voucher keys go in the same breaking release, with a
migration section in the voucher how-to.

Two facts are kept apart. The *guard* is where the author wrote `@requiresVoucher`, and says what is
read with the voucher's access. The *transport* is which fields of the entity graphitron mints
federation's `@requires(fields: "internalGraphitronVoucher")` on, so the router fetches the voucher from
A and hands it to B in the representation, whichever key it jumped by. The transport is derived from
the guard and is not the guard: a field marker mints `@requires` on the marked field, a type marker on
every field outside the type's resolvable keys.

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

What an author writes after this item, A first:

```graphql
# Subgraph A: an ordinary entity, keyed by the id it shares with B and returned by a root field.
type Query { sak(id: ID!): Sak }
type Sak @table(name: "sak") @key(fields: "id")
    @issue(scope: "sakshendelser", ttl: "PT5M", vouchesFor: "id") {
  id: ID! @field(name: "sak_id")
  tittel: String!
  # minted: internalGraphitronVoucher: String @inaccessible
}
```

B with a *field marker*, on a field of the accepting type itself (the sakila fixture's
`VgsRapport.entries` in `accepting.graphqls`, issued by `issuing.graphqls`):

```graphql
type Sak @table(name: "sak") @key(fields: "id")
    @accept(scope: "sakshendelser", vouchesFor: "id") {
  id: ID!
  status: String!                     # read under the caller's own row-level security
  hendelser: [Sakshendelse!]          # nullable: a guarded field answers null without a voucher
    @reference(path: [{key: "sakshendelse_sak_fkey"}])
    @requiresVoucher                  # the guard: read in a split, on the vouched connection
  # minted: internalGraphitronVoucher: String @external,
  #         and @requires(fields: "internalGraphitronVoucher") on hendelser
}
```

A marker on a field of a type the entity reaches is scoped out; filed as R1241.

B with a *type marker*, when the row itself may be seen only with the voucher:

```graphql
type Sak @table(name: "sak") @key(fields: "id")
    @accept(scope: "sakshendelser", vouchesFor: "id") @requiresVoucher {
  id: ID!
  status: String!
  hendelser: [Sakshendelse!]! @reference(path: [{key: "sakshendelse_sak_fkey"}])
  # minted: internalGraphitronVoucher: String @external,
  #         and @requires(fields: "internalGraphitronVoucher") on status and hendelser,
  #         every field outside the type's resolvable keys
}
```

`@accept` loses its `key:` argument, and a voucher no longer carries a *lookup part* (the fields that
found one row in B): it carries only the *vouched-for values* (the access decision, here the sak's id),
and the representation's own key finds the row.

* Under a type marker the `_entities` dispatch picks the key alternative as for any entity, then
  verifies the voucher and reads the row on the *vouched connection* (the connection B's connection
  source leases for the vouched-for values), and everything below the row inherits it: what R1119's
  slices 8e.1 to 8e.3 built below an accepting type. A representation with a `null` voucher, or none,
  answers a `null` entity. No field of the type reads under the caller's own access.
* Under a field marker the entity's row is read like any entity's, on the caller's own connection. The
  dispatch carries the representation's voucher onto the slot it answers, and the marked field is read
  in a query of its own (a *split*, what `@splitQuery` asks for) that verifies the voucher and reads,
  with everything below it, on the vouched connection. A marked field whose parent carries a `null`
  voucher answers `null`.

R1199 (Done) is the base: its set key lets the vouchers of many representations or parents carry many
vouched-for values and still resolve on one connection, which is what makes a list of saker resolve.
R1208 is absorbed here (see *Absorbed R1208*).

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
* 2026-12-07, Alf, on review round 1's first finding, where the dispatch read a `null` voucher: "Kan det
  tenkes at dispatch-avsnittet gjør en antagelse om at vi bruker @key for oversending av voucher? Dette
  gjør vi ikke lenger. Ved bruk av `@requires` betyr en null voucher at vi ikke har verdien som trengs.
  Jeg er altså enig med b." The guarded field's own fetcher answers `null` where its parent carries no
  verified voucher; the entity and its unguarded fields are read as usual.
* 2026-12-07, Alf, on where the entity's row is read: "Feltet med @requiresVoucher skal leses med
  voucherens tilgang. Entitetens rad skal ikke leses med voucherens tilgang. Dette betyr at
  @requiresVoucher i praksis innfører en @splitQuery og dermed en ny lift producer som får en vouched
  connection. Jeg er altså enig med (ii)." The guarded field is a split, and its producer, not the
  dispatch, holds the vouched connection. (*Lift producer* is Alf's word here; in
  `code-generation-triggers.adoc`'s vocabulary the split's restart from its parents' keys is the
  producer's *load*, and this item uses that.)
* 2026-12-07, Alf, after round 1, on guarding the entity itself: "Hva om jeg trenger en voucher for å i
  det hele tatt kunne se entiteten?" He first proposed the marker on the key field, and after
  discussion: "Enig med @requiresVoucher på typen." `@requiresVoucher` is allowed on an object type as
  well as on a field: the row itself is read with the voucher's access (*Type marker* below).
* 2026-12-07, Alf, on the marker and the transport: "La oss ha i bakhodet at `@requires` er en mekanisme
  vi bruker for å få hentet voucher-informasjon fra issuing subgraph. Det at vi setter @requiresVoucher
  på et felt betyr ikke at vi setter @requires på dette feltet!" The guard is where the marker sits;
  which entity fields carry the minted `@requires` is a separate, derived fact (*Store shape*).
* 2026-12-07, Alf, on walk or wait: "Vi bruker walken med mindre dette fører til vesentlig merarbeid.
  Funksjonaliteten her haster mer enn flippen. Så vidt jeg kan skjønne bør det være mulig å gjøre mye
  her med store-emitters uavhengig av walk-flip." This item goes ahead of the flip: where a split
  child's fetcher is still the walk's, the walk reads the stored guard and route and decides nothing;
  everything else is on store-side emitters (*Emission*).
* 2026-12-07, Alf, on a stored "taken out of its parent's statement" relation: "Forklar uenigheten. Kan
  godt scopes ut til en node under R876 eller R1228 dersom det er forsvarlig." It is scoped out to
  R876's node "A field taken out of its parent's statement is stated once, with its reason", and this
  item joins the guard into the three rules meanwhile (*Where the split is decided*).
* 2026-12-07, Alf, on keeping `VOUCHER_VOUCHED_FOR_NOT_A_COLUMN` in `entity-key-alternatives` (48):
  "Ok".
* 2026-12-07, Alf, on the `_entities` entrance's connection under a type marker: "`_entities` skal i
  utgangspunktet ikke trenge en connection, connection-behovet kommer basert vel først basert på hva
  som etterspørres? Dette er uansett nødvendig mtp multi tenant etc?" Under a field marker `_entities`
  needs no vouched connection; under a type marker the dispatch's own per-representation choice of
  connection, the one its tenant routing takes, reads the voucher, and no occurrence row is written for
  the entrance (*Type marker*).
* 2026-12-07, Alf, on minting the federation-only applications after `occurrences` so the reach
  dissolves: "Kan lages som en node i R876 eller R1228". It is R876's node
  "Federation-only applications are minted after the occurrences, so the voucher reach dissolves".
* 2026-12-07, Alf, on refusing in this first version a field marker on a type reached from two
  accepting types, and on an accepting type reached inside B other than through `_entities` answering
  `null` at its marked fields: "Ja til begge."

The rulings entered `docs/architecture/explanation/fact-model.adoc` (the voucher passages) in this
item's `docs(R1207)` commits. This item supersedes R1119's rejection of `@requires` (R1119's *Other
solutions we've considered* and its round 1 response): that rejection rested on A's issuing type being
unreachable, which is the shape this item retires.

## Why `@requires` is correct

Verified in Apollo Router's source (`apollo-federation`, branch `dev`, read 2026-11-23):

* For a field carrying `@requires`, the planner builds the `_entities` input from the required fields plus
  a key of the type that selects no `@external` field (`inputs_for_require` and `locally_satisfiable_key`,
  the first such key in declaration order, `resolvable:` not consulted). So B's representation for
  `hendelser` (field marker) or for `status` (type marker) is
  `{__typename, id, internalGraphitronVoucher}`, whichever key the router jumped by.
* `@requires` is honoured on an entity's own fields only, which is why a field marker sits on one. A
  minted `@requires` on a field the router never reaches through `_entities` costs at most a fetch
  from A.
* Under a field marker, B's `_entities` dispatch reads the entity by its key on the caller's own
  connection and carries the voucher onto the slot it answers; the marked field's split verifies it and
  reads the field and its subtree on the vouched connection (*The guarded field's split*). A jump by
  another key reaches only fields without `@requires`, under the caller's own row-level security: a
  quiet `null` at worst, never more access. A field the router puts in the same fetch as a transported
  one is read with the row, on the caller's own connection, so which fetch it rides in changes nothing.
* Under a type marker every field outside the type's keys carries `@requires`, so every fetch from B
  that selects anything but key fields carries the voucher, and the dispatch reads the row on the
  vouched connection (*Type marker*). A fetch that selects only key fields is answered by the router
  from what it already holds and never reaches B's `_entities`.
* A field that is `null` in A's response is copied into the representation as `null`
  (`execute_selection_set` in `selection.rs`). A's voucher field is `String` on both sides since R1119's
  slice 8h, and A answers `null` for a row it cannot sign, so B may see a `null` voucher. Under
  `@requires` a `null` voucher means the value the guard requires is missing: a marked field answers
  `null`, and under a type marker the entity answers `null`; the request is not rejected.

## Store shape

* *Capture.* `@requiresVoucher` is captured as an `_entry` at the application's position, like every
  directive application.
* *The guard* (authored). A stored `graphitron_voucher_guard`, one row per type or field the author
  marked `@requiresVoucher`, keyed `(graph_name, coordinate)` with a foreign key to
  `graphitron_element`, whose `element_kind` says which of the two a row is; the guard repeats no kind
  column. Grain: "the author marked this type or field as read only with a voucher's access". A marked
  field sits on the accepting type itself, so the type it sits on names its voucher. Written by the
  `vouchers` stage (ordinal 11 in `meta_stage`), which runs after `macro-expansion` (2), the writer of
  `graphitron_element` and `graphitron_field`, and before `directive-applications` (12). Its readers are
  all downstream: `directive-applications` for the transport (*Minting*), `producer-claims` (22),
  `fetchers` (32) and `occurrence-depth-defects` (45) for the split, and `occurrence-routes` (44) for
  the marked field's connection (*The guarded field's split*); the entity dispatch's emitter, which
  runs after every stage, reads its type rows (*Type marker*).
  `StageRosterGateTest` holds the order.
* *The transport* (derived). Which fields of the entity carry the minted `@requires`: under a type
  marker every field of the accepting type outside its resolvable keys, the voucher field excluded;
  under field markers each marked field. It is not a relation of its own: its one reader is the
  minting, and its stored form is the `@requires` rows of `graphitron_directive_application_minted`,
  at application grain, written by `directive-applications` (12) from the guard (*Minting*). A second reader
  (an editor's hover asking why a field carries `@requires`, say) would read those rows, or split them
  out as a relation that names the guard each row comes from; none asks today. Grain of those rows:
  "graphitron mints `@requires(fields: "internalGraphitronVoucher")` on this field of an accepting type".
* *`voucher-members` keeps its place.* With the members gone it still writes `graphitron_voucher_field`
  and `graphitron_voucher_marker`, and the first must precede `macro-expansion`: `graphitron_field_minted`,
  one of the two sets `graphitron_field` unions, adds every `graphitron_voucher_field` row as a minted
  field, so the voucher field is part of the population macro expansion states. The macro-expansion
  rules read neither relation otherwise, and `graphitron_voucher_marker` is read only by the `vouchers`
  stage's refusals, so it could move into `vouchers`; it stays beside the voucher field, both being read
  off the transcription alone. The stage's name, which named the members, is to settle at
  implementation (`voucher-fields`).
* *Refusals*, at the marker, in `vouchers` unless another stage is named:
  * `VOUCHER_GUARD_WITHOUT_ACCEPT`: a type marker on a type without `@accept`, or a field marker on a
    field of one;
  * `VOUCHER_GUARD_BOTH_MODES`: a type marker on an accepting type with a field marker on one of its
    fields, which adds nothing;
  * `VOUCHER_GUARD_ONLY_KEY_FIELDS`, in `directive-applications`: a type marker on a type whose every field is a key field, which
    guards nothing and would mint an unused `@external`;
  * `VOUCHER_GUARD_ON_KEY_FIELD`: a field marker on a field of a resolvable key (its value is already
    in the representation);
  * `VOUCHER_GUARD_REQUIRES_WRITTEN`, in `directive-applications`: an authored `@requires` on a guarded field, which already gets a
    minted one;
  * `VOUCHER_GUARD_NON_NULL`: a field marker on a non-null field, off `graphitron_field.non_null`: the
    field answers `null` without a voucher, and a non-null field would carry that `null` up to the
    entity, and in the router to whatever holds it. A type marker has no such refusal: `_entities`
    answers a nullable list element;
  * `VOUCHER_GUARD_NOT_SPLITTABLE`, in `fetchers` beside the split decision: a field marker on a scalar
    read off the entity's own row, whose value would have to come from the row the caller's own
    connection read. Under a type marker such a field is covered, being read with the row on the
    vouched connection;
  * `VOUCHER_GUARD_TARGET_UNSUPPORTED`, in `fetchers`, basis `UNSUPPORTED`: a field marker on a field
    returning a union or an interface, or one a `@service` answers, which this first version cannot read
    with the voucher; filed for support as R1242;
  * `VOUCHER_ACCEPT_WITHOUT_KEY`, in `entity-key-alternatives`: an `@accept` on a type with no resolvable authored key, since the
    router needs a key of B's own to jump by;
  * `VOUCHER_ACCEPT_UNGUARDED`: an `@accept` with no guard, type or field, which would publish an
    `@external` field nothing requires (Federation's `EXTERNAL_UNUSED`; confirmed by the composition
    check).
* *A side.* `graphitron_voucher_vouched_for` keeps only the field reference: a foreign key to
  `graphitron_field` (written at ordinal 2, upstream of `vouchers`) instead of to a member, and no
  column. A vouched-for field now publishes like any field, so it has an occurrence and a binding, and
  its column is resolved by the emit-side readers, `VoucherIssueQuery` and
  `VoucherBindingQuery`, from `graphitron_occurrence_column`, as `AcceptVouchedForQuery` and
  `EntityKeyQuery` resolve B's today; they run after every stage. `graphitron_voucher_component`, whose
  rows were the members' column resolution and scalar, retires with them. The `VOUCHER_MEMBER_*`
  refusals fold into `VOUCHER_VOUCHED_FOR_NOT_A_FIELD`, raised in `vouchers` as today, and
  `VOUCHER_VOUCHED_FOR_NOT_A_COLUMN`, which A now raises in `entity-key-alternatives` (48) beside B's
  arm in `graphitron_entity_key_vouched_for_entry_defect_rule.sql`, by the same test against
  `graphitron_occurrence_binding` (kind `COLUMN` on the type's own table), which `occurrence-bindings`
  (39) writes upstream of it. With the voucher alternative gone, `entity-key-alternatives` holds no
  other voucher fact; the principles architect suggested a stage after `occurrence-bindings` that owns
  voucher facts as the more natural home for both arms, and Alf kept the existing owner (2026-12-07):
  one test in one place.
* *Component order.* `graphitron_accept_shape` gains a position, and every reader building or reading
  a vouched-for row follows the first accepting type's order (*Absorbed R1208*).

## Minting

The voucher's minted applications are arms of `graphitron_directive_application_minted`, derived from
`graphitron_voucher_field` and `graphitron_voucher_guard` and written by `directive-applications`:
`@inaccessible` on A's voucher field, `@external` on B's, and
`@requires(fields: "internalGraphitronVoucher")` on each field the transport names (*Store shape*).
The federation `@link` imports widen to `@requires` and `@external`.

`@requires` sits only on the accepting type's own fields, the only place federation honours it. Fields
below a marked field, and below an entity-guarded type, read on the vouched connection through the key
handed down (the mechanism R1119's slices 8e.1 to 8e.3 built), so nothing below needs a guard of its
own.

`graphitron_minted_key` loses its `ISSUE` and `ACCEPT` roles; its CHECK narrows to `NODE`. The
`ACCEPT` arm of `graphitron_key_field_binding_rule.sql` goes with it, and with that arm the `VOUCHER`
kind of `graphitron_key_field_binding`, which only it wrote: the `kind` CHECK narrows to `COLUMN` and
`NODE_ID`, and the sole-field CHECK to `NODE_ID`. B's voucher field keeps its `VOUCHER` occurrence
binding (`graphitron_binding_claim_rule.sql`), which is a different relation.

## The entity dispatch

The voucher leaves the key: no key alternative is a voucher, and the dispatch picks the alternative from
the representation's key fields for an accepting type as for any entity. What it does with the voucher
after that depends on the guard.

*Under field markers* (or none on the type), the dispatch reads the row on the caller's own connection
and hands no vouched key down. It verifies nothing and admits nothing. What it keeps is federation's
ordinary duty toward a field `@requires` names: it carries the representation's
`internalGraphitronVoucher` value, with the representation's `__typename`, onto the slot it answers, so
a marked field of the entity can read it (*The guarded field's split*). The value belongs to
the slot and not to the row, because the loader answers two representations with one key from one row
while their vouchers may differ; the slot's local context, which in an accepting build carries the key
the row was read on today, is the carrier, its exact shape to settle at implementation. A
representation with no voucher field, or a `null` one, carries none. B's voucher field keeps its
`VOUCHER` binding, so the walk's stand-down is unchanged.

A consequence the first form did not have: under field markers the voucher grants nothing to the row,
so a caller whose own row-level security does not admit B's row gets no entity, and none of its marked
fields. Where that is not what the author wants, the type marker is the answer; the migration section
of the how-to says which to choose, and kreg's accepting type is checked against it when it moves
(*Migration*).

### Type marker

*Under a type marker* the row itself is read with the voucher's access. The dispatch picks the key
alternative as above and only then reads the voucher, for an entity-guarded type alone; the voucher
never selects an alternative. For each representation it verifies the voucher
(`VoucherCodec.Verifier.verify`: format, signature over the token and the `__typename`, expiry, scope,
the vouched-for section's fields), coerces each vouched-for value to its column's `DataType`, builds the
`VouchedFor` row in the first accepting type's `vouchesFor` order (*Absorbed R1208*) and admits it into the
operation's set (`OwnedConnections.admitVouched`), and registers a pending load in the chosen
alternative's loader. Once every representation is admitted, `fetchEntities` closes the set and the
pending loads read on the operation's vouched key: N representations, one connection, R1199's set key.
The rows hand the vouched key down through the local context, as 8e.1 has them do today, so every
field of the type and everything below it reads on it by `INHERIT`; no field of the type reads under
the caller's own access. A representation with no voucher, or a `null` one, answers a `null` entity and
acquires nothing; a voucher that fails a check rejects the request through `rejectVoucher`, logged to
`VOUCHER_AUDIT` as today; a value past the cap fails that representation's slot alone. The cap bounds
what one vouched-for set admits, that is one `ConnectionKey` (Alf, *Rulings on round 3*): two aliased
`_entities` fields lease a key each, and each takes the full cap.

*Where the connection is chosen.* The dispatch already chooses, per representation, the connection
a representation is read on. In a multi-tenant build `EntityTenantRouting` names, per key
alternative, where a representation's tenant is read (`Source.KeyColumn`), and
`HandleMethodBody.TenantRouting` groups the representations per tenant and stamps the tenant onto each
slot for the entity's subtree; in a build without a tenant column the loader is named per type,
alternative and connection key (`OwnedConnections.entityLoaderName`), and the pending loads of
today's voucher arm register under the vouched key. A type marker makes the voucher one more input to
that choice: the routing gains a source reading the representation's voucher, beside
`Source.KeyColumn`, for the types the guard marks, and the key it chooses is the vouched key the
pending loads register under. No occurrence row is written for the `_entities` entrance, and none is
needed (Alf, 2026-12-07): the need for a connection follows what is asked for, and under a type
marker the entrance asks for the row. The tenant routing is filled from the walk's tenant fold today,
and from the store once R1228's node "The entity dispatch's tenant routing is read from the store"
lands; the guard's type rows are read from the store from the start, by the emit-side reader beside
`EntityKeyQuery`, the one reader of the guard outside the stages. Under a field marker the choice is
the caller's own connection, as for any entity, and `_entities` needs no vouched connection: the need
arises at the marked field's split.

So the voucher handling of today's `emitVoucherArm` survives for this mode, rebuilt as a step inside
the chosen alternative's arm rather than as an alternative of its own: the verification, the
`VouchedFor` built in shape order, `rejectVoucher` and the audit, the `PendingLoads` holder,
`loadKeyedPending`, `loadSlotPending` and the pending registration in `fetchEntities`, and the handed-down
key. What goes is everything that made the voucher a key: the lookup section's columns, the
`KeySource` that told the two sections apart, and the voucher-first order.

A field of B that returns an entity-guarded type other than through `_entities` (a root field of B, or
a field of another type) reads the row on the caller's own connection, as a plain entity would; its
non-key fields carry `@requires`, so the router reaches them through `_entities` with the voucher. A
caller querying B directly gets no more than their own access, the same answer a voucher-less
representation would give for the row's key.

### What is deleted

Deleted from the dispatch: `EntityKeyQuery.Alternative.Voucher`, `EntityKeyQuery.KeySource`,
`keySources`, `RawAccept.decodesOnto`, the `vouchedForField` EXISTS in `EntityKeyQuery`;
`EntityKeys.voucherHasNoSelect` and the voucher check in `SelectMethodBody`; in `HandleMethodBody`, the
voucher-first comparator in `priorityOrder`, `VoucherArm`, `NO_VOUCHERS` and the voucher-arm overload of
`emitAlternativeCascade`; in `emitVoucherArm`, the lookup section and the `cols` filled from it. The
entity-guard step keeps the rest of `emitVoucherArm`, under a name to settle at implementation, and the
pending loads with it. `rejectVoucher` and `VOUCHER_AUDIT` stay in the dispatch and are shared with the
marked field's producer (below), unchanged in what they log and how they reject. The codec's lookup
section in `VoucherRuntime` goes: a token carries its vouched-for section only.

## The guarded field's split

Under a field marker, the marked field is read in a query of its own: its producer is a split child
producer, whose *load* restarts from its parents' keys (`code-generation-triggers.adoc` § Producer), and
that producer, not the dispatch, holds the vouched connection.

*Where the split is decided.* No relation states "this field is split" today; the
`fetchers` stage (32) decides it in `graphitron_producer_candidate_rule.sql`, whose arm for a field
"taken out of the parent's statement" reads an authored `@splitQuery` or `@tenantFanOut`, a child
connection, or a `graphitron_field_tenant_fan_out` row, the field routed by its parent row's tenant
"written split or not". The guard joins that arm as one more `EXISTS` on `graphitron_voucher_guard`'s
field rows, on
the tenant fan-out's precedent: the fact that routes the field is what splits it, and no `@splitQuery`
application is minted, which would state an authorship nobody wrote. The other reader that asks whether a
field is split, the `@lookupKey` arm of `graphitron_producer_claim_rule.sql` (`producer-claims`, 22),
reads the guard beside `@splitQuery` too. An authored `@splitQuery` on a guarded field is redundant and
draws `SPLIT_QUERY_REDUNDANT`, as on a child connection, which is fetched in a query of its own whether
the directive is written or not (a new arm of `graphitron_occurrence_split_query_entry_defect_rule.sql`).
A child `@routine` on a guarded field is the first step of the split's join path, as under any split.
So the guard joins all three rules that ask whether a field is split, and they already disagree today:
the candidate rule counts an authored `@splitQuery` or `@tenantFanOut`, a child connection and a
tenant fan-out row; the `@lookupKey` arm counts a `@splitQuery` application alone; and the
redundancy rule calls `@splitQuery` redundant on a child connection and on the re-read of a handed
record, which the candidate rule reaches by a `LOOKUP` arm of its own rather than its split arm. The
walk's classifier is a fourth spelling: `FieldBuilder`'s split arms read the authored markers off
`DeliveryFacts` and the connection wrapper. A stored field-grain relation "taken out of its parent's
statement", its reason a column, is scoped out to R876's node
"A field taken out of its parent's statement is stated once, with its reason" (Alf, 2026-12-07),
whose first step checks whether the disagreement misbehaves today, a `@lookupKey` child connection
without `@splitQuery` say, a regression fixed first if it does. Until it lands this item joins the
guard into the three rules; if it lands first, the guard writes into it as one more reason. The tenant
fan-out row is written by `path-claims` (30), after `producer-claims` (22) reads, which is why the
`@lookupKey` arm cannot count it today and why that node settles where the relation is written.

*Its connection.* `occurrence-routes` (44) writes the guarded producer's row of
`graphitron_occurrence_connection` as `ROUTED`, with a part of a new kind in
`graphitron_occurrence_connection_part`: `VOUCHED_FOR`, read off the parent's voucher, beside
`TENANT` (the part `CHECK` widens). This is the shape a child routed by its parent row's tenant already
has, its `TENANT` part read off the parent's column. A parent carrying no voucher names no vouched-for
values; the part's `when_empty` gains `NULL` for that case, the field answering `null` without a
connection, which the nullable-guard refusal makes a legal answer. The accepting arm of
`graphitron_occurrence_connection_rule.sql` keeps `INHERIT` for every other child producer of the graph
and excludes the field-guarded ones; its comment, that a vouched key is only ever handed down by
`_entities`, changes to name the two places that mint one: the dispatch for an entity-guarded type and
the marked field's producer.

*How the voucher reaches the marked field.* Directly from the `_entities` slot, the marked field being
one of the entity's own; a marked field reached any other way (from a root of B, say) finds no voucher
and answers `null`. A marker on a type the entity reaches, which would need the voucher handed through
intermediate fetchers, is scoped out; filed as R1241.

*At run time*, for one batch of parents:

1. The fetcher, once per parent, reads the voucher off the parent's local context. No voucher, or a
   `null` one, answers `null` and loads nothing. Otherwise it verifies the voucher as the dispatch does
   today (`VoucherCodec.Verifier.verify`: format, signature over the token and the entity's
   `__typename`, carried with it, expiry, the scope of the accepting type the field sits on,
   the vouched-for section's fields); a voucher that fails any check rejects the request through
   `rejectVoucher` as today, the carrier remembering the first rejection and acquiring nothing after it.
   It coerces each vouched-for value to its column's `DataType`, builds the `VouchedFor` row in
   the first accepting type's `vouchesFor` order (*Absorbed R1208*), and admits it into the operation's set
   (`OwnedConnections.admitVouched`); a value past the cap of that set, the cap bounding one
   `ConnectionKey`, fails this parent's field alone, with the client exception naming the limit. Then it loads under the parent's key.
2. The batch closes the set, acquires once on the operation's vouched key
   (`OwnedConnections.dslForIfPermitted`), and reads every admitted parent's rows of the field on it, as
   any split's load does. N parents present N vouched-for values and read on one connection, R1199's
   set key. A second guarded field over the same parents admits values already in the set and reads on
   the same key.
3. Once the load completes, the field's rows hand down the key of the set the parent's value joined
   (`OwnedConnections.vouchedSet()`, taken right after admission) through the local context, as 8e.1
   has entity rows do, so every producer below reads on it by `INHERIT`: a split query, a `@service`, a routine, a
   polymorphic field (8e.2), and a connection's page, count and facets (8e.3).

Verification and admission sit in the fetcher rather than in the batch because the set must be whole
before any batch acquires: a `BatchSizeLimit` may cut one field's loads into several batches sharing
one set, and a level's fetchers all run before its loaders dispatch, as `fetchEntities` today admits
every representation before it registers a load. The producer does not compare the vouched-for values
with the parent's key (Alf's ruling above): the voucher decides the connection, and B's policies decide
what it reads there.

So what 8e.1 to 8e.3 built "below an accepting type" holds below an entity-guarded type as it does
today, and "below a marked field" under field markers: the handed-down key, the `INHERIT` rows and the
walk's reads of the key are unchanged, and only who mints the key with a vouched-for part moves under
field markers, from `_entities` to the marked field's producer. An unmarked field is handed the key
with no parts and reads on the caller's own connection, the rule 8e.1 states for a field reached with
no vouched key.

*Emission.* This item goes ahead of the flip (Alf, 2026-12-07). The guarded producer's fetcher is a
batched child's fetcher, which R1228's node
"A batched child's fetcher is emitted from the store, on its stated connection" emits from the store,
blocked on L3 and L4 today. Until it lands split child fetchers are the walk's, and the walk reads the
stored guard and `VOUCHED_FOR` route as it reads a child routed by its parent row's tenant from
`graphitron_field_tenant_fan_out` (`RowTenantsQuery`), as 8e.3 shipped ahead on the walk. Where the
walk is touched:

* `GraphQLRewriteGenerator.runPipeline` reads the guarded field coordinates and their routes once,
  through an emit-side query beside `RowTenantsQuery.read`, and hands them through
  `GraphitronSchemaBuilder.buildBundle` onto `BuildContext`, as `rowTenants` travels.
* `FieldBuilder`'s split arms, the table-bound child's (`forcesSplitDelivery`, beside the child
  connection) and the routine-chain child's (`hasSplitQuery`), count a guarded coordinate as split, so
  it classifies as a `ChildField.BatchedTableField` with no `@splitQuery` written.
* `TypeFetcherGenerator.buildBatchedDataFetcher`, at the fork where `TenantDslEmitter.parentRowBinding`
  routes a child by its parent row's tenant, emits the voucher step for a guarded coordinate (*At run
  time*, step 1); the rows method acquires on the vouched key through `TenantDslEmitter`'s non-routing
  branch (`readsHandedDownKey`, `loaderNameDeclaration`, the carrier's `handedDownLoaderName`), which
  already reads a handed-down key.
* The hand-down: `ConnectionKeyHandDown`, the one writer of `localContext`, and the carrier's
  `handedDownKey` in `ConnectionRuntimeClassGenerator`, which reads the key back, widen so the slot
  carries the voucher beside the key. This seam is shared with the store's emitters (`FrameEmitter`),
  not the walk's alone.

Generation fails if a routed field classifies to any leaf but `ChildField.BatchedTableField`, the one
the voucher step is emitted for (`GraphitronSchemaBuilder.requireVouchedRoutesBatched`).

Each is read-only consumption of stored facts: the walk reads which coordinates are guarded and how
they route, and decides neither. Everything else, the guard, the transport, the split
decision, the connection rows and the entity dispatch, is on store-side emitters. When R1228's node
lands it takes the voucher route over with the rest of the batched child, and the walk's reads go with
the walk. R1228's nodes touch `EntityFetcherDispatchClassGenerator` too: whoever takes this up claims
the overlap on R1228's graph before starting.

## A side

`@issue` may sit on any table-bound type: a node, a keyed type and a root-returned type included. The
voucher carries the `vouchesFor` fields' values, read off the row; the type's fields publish as usual,
and A writes its own `@key` where it shares the entity with B. That key must be resolvable: every
field the voucher guards carries `@requires` on the voucher, which the router fetches from A by that
key, and with A's key `resolvable: false` composition refuses each such field as unsatisfiable. Graphitron builds each side alone and cannot refuse it; the
composition check confirmed it and the how-to says it. `graphitron_voucher_member`,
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

Here `graphitron_accept_shape` gains a position, and every place that builds or names a `VouchedFor`
row follows one order, the first accepting type's `vouchesFor` position, matching its own fields by
name: the dispatch's entity-guard step under a type marker (*Type marker*), the marked field's fetcher
under a field marker (*The guarded field's split*, step 1), and `ConnectionKeyShape.vouchedFor()`.
Neither builder builds by name order, and `emitVoucherArm`'s name-order construction is replaced, not
patched. Each reader still derives "the first accepting type" itself; storing the order once, at graph
grain, is filed as R1243.

## Migration

The two subgraphs move together, in one deploy. The voucher no longer keys B's entity, so an old B
cannot reach the row by a new A's representation, and the token loses its lookup section, so neither
side's codec reads the other's vouchers. A split deploy fails every request presenting a voucher for
as long as a voucher lives, its `ttl`. The first form has no production use (Alf, 2026-12-07), so no
ordering that composes step by step is owed; the order that would have been, with B moving to an empty
lookup part first, is not kept, since it would hold the lookup section on the wire for one migration.

What each side changes is in `docs/manual/how-to/voucher-handover.adoc`'s migration section, and the
`feat!` commit's `BREAKING-CHANGE:` footer says the same. kreg chooses its marker against the how-to's
guidance on type and field markers when it moves.

## R1119's remaining work

R1119's composition check and first-client docs move would have described the form this item retires,
so this item took them over and delivered both: one composition check (*Composition check*) serves as
R1119's and this item's, and the docs move is the voucher how-to (`voucher-handover.adoc`), a section of
`federation-keys.adoc`, and `docs/security.adoc` § Vouchers across subgraphs. R1119 keeps the
issue-side audit line and the tenant-part ruling.

## Composition check

What Graphitron publishes is checked against the federation spec, not against a router: the issuing
and accepting fixtures in `graphitron-sakila-example` are two subgraphs of one supergraph, and CI
composes the federation service SDL the build writes for each with `rover supergraph compose`
(`src/test/composition/supergraph.yaml`). A router run would test the router's query
planning, which is the router's to get right (Alf, 2026-12-07: "We program against the spec. The
router should handle the rest."). What composition settled:

* the two fixtures compose, a type marker and a field marker side by side;
* an `@external` field nothing requires is refused (`EXTERNAL_UNUSED`), which settles
  `VOUCHER_ACCEPT_UNGUARDED`;
* `@inaccessible` on the accepting side's `@external` voucher field is refused
  (`MERGED_DIRECTIVE_APPLICATION_ON_EXTERNAL`): only the issuing side's voucher field is marked, and
  that hides the field from the supergraph;
* the link must import every federation directive Graphitron mints: the composed import list was lost
  on the way to the emitted schema, and is now carried through;
* a vouched-for field both subgraphs publish outside the key, and a `PageInfo` both page connections
  with, are `@shareable` on both sides (`INVALID_FIELD_SHARING`); the first is the author's, the how-to
  says it, and the second is R1240's;
* `@requires` on a field only a `resolvable: false` key selects composes, so such a field takes the
  voucher like any other;
* with A's key `resolvable: false`, every guarded field is unsatisfiable, from B's root fields and from
  A's alike (`SATISFIABILITY_ERROR`): A's key is resolvable, as the how-to says.

What a router does at query time, which representation carries the voucher, is federation's
`@requires` contract and not tested here. The fetchers that read the voucher are tested under the
compiled engine with `_entities` driven directly, and a token of another format version is refused
(`UNKNOWN_VERSION`), which is what a split deploy meets (*Migration*).

## Tests

* The `VOUCHER_ISSUE_ON_*` defect documents become valid schemas and move to `facts/scenarios/`. A
  branch about to land adds a `VOUCHER_ISSUE_ON_ROOT_TYPE` case for root connections; that code retires
  here too.
* Each new refusal gets a `facts/defects/` document.
* A fact document claims the guard and the transport for both modes: a type marker's guard row and the
  minted `@requires` on every field outside the resolvable keys; a field marker's guard row and
  `@requires` on the marked field alone; `@external` on the voucher field.
* A fact document claims the store side of the split: the marked field's producer candidate, its
  `ROUTED` connection with a `VOUCHED_FOR` part and `when_empty` `NULL`, `INHERIT` on the producers below
  it, and an unmarked sibling with no vouched part; and `SPLIT_QUERY_REDUNDANT` on an authored
  `@splitQuery` beside the guard.
  Under a type marker, every producer of the type and below is `INHERIT`.
* The marked field's fetcher gets unit-tier tests calling the compiled fetcher directly, as
  `testing.adoc` § Unit tier asks for generated code: a parent with a valid voucher loads under the
  vouched key; a parent with a `null` voucher, and one with none, answers `null` and loads nothing; a
  voucher that fails a check rejects the request and acquires nothing; a value past the cap fails that
  parent's field alone.
* The dispatch's unit tests. Under field markers: a representation with `id` and a `null` voucher reads
  the entity on the caller's own connection and its slot carries no voucher; with a voucher, the slot
  carries it unverified. Under a type marker: `id` and a valid voucher reads the row on the vouched
  connection and hands the vouched key down; `id` and a `null` voucher, or none, answers a `null`
  entity and acquires nothing; N representations read on one connection; a voucher failing a check
  rejects the request.
* Execution tests in `VoucherIssueExecutionTest` and `VoucherAcceptExecutionTest` for the new form: A
  issuing from a root-returned keyed entity, and A's `_entities` answering the voucher beside the key;
  B reading a marked list field (`VgsRapport.entries`) with vouchers A issued, for one and for N
  entities on one vouched connection, a split child and a page with its count below it included; a
  `null` voucher answering `null` at the marked field while the entity and its unmarked fields resolve
  under the caller's own access; under a type marker, a row the caller's own access does not admit
  read with a voucher, and a `null` entity without one; a voucher failing verification rejecting the
  request; an unmarked field in the same request reading under the caller's own access; with a cap of
  one, two aliased `_entities` fields, and a type-marked and a field-marked entity in one fetch, each
  taking a set of its own.
* The token's format version: `VoucherCodecTest` hands the compiled verifier a token whose version
  byte is 2, a token an issuing side of the previous format signs, and asserts `UNKNOWN_VERSION`, which
  is what a split deploy meets (*Migration*).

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
  mints for a node or an accepting type": an accepting type is reached by its authored key; and its
  paragraph on a child's connection, where a child routed by its parent's voucher sits beside one
  routed by its parent row's tenant;
* `docs/architecture/reference/runtime-extension-points.adoc`, whose voucher passages describe the
  check in the entity dispatch, a `null` voucher's `null` slot and the limit hook taking the `_entities`
  field's environment: under a type marker the check stays in the dispatch, after the key alternative
  is chosen, and a `null` voucher nulls the entity; under a field marker it moves to the marked field,
  where a `null` voucher nulls the field and not the entity, and the limit hook takes that field's
  environment;
* the retired codes' defect `.adoc` fragments;
* R1119's docs move (*R1119's remaining work*).

## Other solutions we've considered

* *A self-contained field directive*, `@requiresVoucher(scope:, vouchesFor:)` on each guarded field,
  `@accept` gone. It reads like the `@requires` it is, but scope and vouched-for fields are properties of
  the type's vouched connection, so two guarded fields of one type that disagree would need a refusal of
  their own, and the same arguments would be repeated on every guarded field. One statement on the type
  is simpler for one voucher per type; several vouchers per type can be added later.
* *Guarding every non-key field of every accepting type, with no marker.* No author statement to
  capture, but a type could not mix public and vouched fields, and the guard would be a derivation
  rather than a captured fact. The type marker gives the same reach where the author asks for it.
* *The marker on the key field* (Alf's first form for guarding the entity), `id: ID! @requiresVoucher`.
  What is guarded is the row, not a field: a key field is never read through `@requires` and its value
  is already in the representation. A composite key would make it ambiguous whether one key field's
  marker guards the row, and two keys would let the row be guarded under one and not the other. The
  type marker states the row's guard once, where the row is.
* *The marker and the transport as one fact*, the author writing `@requires` where the marker goes.
  They coincide for a field marker today, but a type marker mints on every field outside the keys, and
  a marker on a type the entity reaches (R1241) would mint on the entity field it is reached through.
  The marker says what is read with the voucher's access; `@requires` is how the voucher is fetched
  from A, and is derived from it.
* *Type marker and field markers together* on one accepting type. The field markers would
  add nothing, everything below the row already reading on the vouched connection; the combination is
  refused so the schema states one mode per type.
* *Two forms with a transition release.* B is built without A's schema, so every reader would fork on a
  form it cannot see; and with no production use, the two sides move together without one.
* *Keeping the lookup part as a check* against the representation's key. It repeats the navigation the
  key already does, keeps `graphitron_accept_key`, the key refusals and the codec's lookup section, and
  the access decision is the vouched-for values either way.
* *Reading a guarded field reached with a `null` voucher under the caller's own access.* What a caller
  could read would then depend on the router's query plan and on whether A could sign a row.
* *Under field markers, a `null` entity at the dispatch*, telling a representation whose voucher field
  is present and `null` (a `@requires` fetch) from one without it (a key jump) and answering the first
  `null`, as `emitVoucherArm` does today. It keeps the voucher in the dispatch, an assumption left from
  the voucher travelling with the key, and it would null every unmarked field the router puts in the
  same fetch, so its correctness would hang on the router's plan. Under `@requires` a `null` voucher
  means only that the marked field's value is missing. A type marker asks for the `null` entity
  explicitly, and there every non-key field carries the voucher, so nothing hangs on the plan.
* *Under field markers, reading the entity's row on the vouched connection*, the dispatch verifying the
  voucher and handing the vouched key down to the whole entity. The voucher would then grant the row
  and every field read with it, unmarked ones included, whenever the router happened to put them in the
  voucher's fetch; the grant belongs to what the author marked. Where the author marks the row, the type
  marker does exactly this, for every field of the type.
* *Minting a `@splitQuery` application on each guarded field.* Every reader of `@splitQuery` would see it
  unchanged, but it states an authorship nobody wrote, and the routing fact already says what splits the
  field, as `graphitron_field_tenant_fan_out` does for a tenant.
* *Verifying in the batch rather than in the fetcher.* One place for the whole batch, but a
  `BatchSizeLimit` cuts the loads into batches that share one vouched-for set, which would then close
  before every parent was admitted.

## Implementation notes

Where the implementation departs from the plan above, as landed:

* *A field marker sits on a field of the accepting type itself* (Alf, 2026-12-07). Nested markers, a
  marker on a field of a type the entity reaches, are not needed yet and are filed as R1241, so the
  voucher's reach (`graphitron_voucher_reach`, a stepped closure that would have been the eighth of its
  kind) is not built, and with it go `VOUCHER_GUARD_UNREACHED` and `VOUCHER_GUARD_REACHED_TWICE`: a field
  marker on a field of a type with no `@accept` is `VOUCHER_GUARD_WITHOUT_ACCEPT`. The voucher travels
  from the `_entities` slot to a field of the entity only, never through intermediate fetchers. The plan
  above is collapsed to this.
* *No voucher-specific minted relation* (Alf, 2026-12-07). The voucher's `@inaccessible`, `@external` and
  `@requires` carry nothing beyond the application row, so they are two arms of
  `graphitron_directive_application_minted`, derived from `graphitron_voucher_field` and
  `graphitron_voucher_guard` and written by the directive-applications stage, as *Minting* planned
  (`directive-applications` now depends on `vouchers`; `vouchers` no longer depends on `nodes`). The
  `@requires` predicate is spelled again in the argument view's arm.
* *One relation per voucher fact, not one per marker* (Alf, 2026-12-07). With absorbed members gone,
  the issue and accept sides carry the same facts, so `graphitron_ast_voucher_entry` (scope, vouchesFor)
  is the capture supertype of both markers, `graphitron_ast_issue_entry` keeps only `ttl`, one
  `graphitron_ast_vouched_for_entry` holds both markers' parsed `vouchesFor`, and one
  `graphitron_voucher_vouched_for` resolves it. `graphitron_ast_accept_entry`,
  `graphitron_ast_issue_vouched_for_entry`, `graphitron_ast_accept_vouched_for_entry` and
  `graphitron_accept_vouched_for` go. A reader wanting one marker's rows joins the issue subtype, or the
  directive application's name for `accept`.
* *The type marker's dispatch landed with the model.* Retiring the `ACCEPT` minted key and
  `graphitron_accept_key` removes what the voucher key alternative read, so the dispatch's conversion
  (the voucher no longer a key alternative; verification after the alternative is chosen; a missing or
  `null` voucher answering a `null` entity) landed in the model commit to keep trunk green, rather than in
  the type marker's own step.
* *The stored order.* `ConnectionKey`'s vouched-for components follow the first accepting type's
  `vouchesFor` position, and every accepting type's dispatch builds its `VouchedFor` row in that order,
  matched by name, so a second type vouching for the same fields in another order does not swap their
  values (`scenarios/voucher-accept-two-orders`; the architect's finding at step 1). The order is still
  derived by each of its readers as "the first accepting type by name"; storing it once at graph grain
  is filed as R1243. The issuing side signs in `graphitron_voucher_vouched_for.position`; the codec writes
  its sections as name-sorted maps, so the wire format depends on neither.
* *R1119's docs move lands in `federation-keys.adoc` and the voucher how-to.* The security guide,
  `docs/security.adoc` § Vouchers across subgraphs, sits outside the manual and now names
  `@requiresVoucher`, the `null` answers and the cap; the first-client paragraph is a section of
  `federation-keys.adoc`, in this item's form, and points to `voucher-handover.adoc`, which already
  walks both subgraphs.
* *The token's format moves to version 3*, the lookup section gone from the wire as well as from the
  codec's methods, so a version-2 token is refused as `UNKNOWN_VERSION` rather than failing on the
  bytes after its vouched-for section. Keeping an empty section at version 2 would have let an old and
  a new side read each other's vouchers, which only a step-by-step migration needs; the two sides move
  together instead (*Migration*; Alf, 2026-12-07). `Reason.KEY` goes with the section. The steps ship
  as one breaking change on trunk.
* *The issuing fixtures carry the shared key.* The issuing scenarios and the sakila `issuing` schema give
  the issuing type the accepting entity's key, resolvable, since every accepting fixture has a root field
  returning the type (*A side*). The model neither requires nor checks this; composition does.
* *A spec tension left as is.* The type marker's multi-tenant passage describes a voucher beside a
  tenant, but `VOUCHER_ACCEPT_WITH_TENANT_COLUMN` still refuses `@accept` in a build with a
  `<tenantColumn>`, so that path is unreachable until the refusal is lifted. The routing source
  reading the representation's voucher beside `Source.KeyColumn` is not built here, since no valid
  schema could reach it; it is owed with lifting the refusal, filed as R1239.
* *A value admitted after the vouched set closed starts the next set* (Alf, 2026-12-07). Each
  `_entities` fetch is its own request, so the request is all the context there is. Within it, the
  dispatch closes the set it admitted for a type marker before its loads run, and a marked field's
  fetcher admits its parents' vouchers a level later; that admission starts the next set, with its own
  vouched key and connection, rather than being refused as past the cap, so whether a type-guarded and
  a field-guarded entity share one fetch, which is the router's plan, decides nothing. One batch still
  reads on one connection.
* *A marked field reads a table's rows.* `VOUCHER_GUARD_NOT_SPLITTABLE` refuses a field marker on a
  scalar off the entity's row. A field marker on a field a `@service` of its own answers, or on one
  returning a union or an interface, draws `VOUCHER_GUARD_TARGET_UNSUPPORTED` (basis `UNSUPPORTED`): the
  walk emits the voucher step only for a batched table child, and a service's call does not reach the
  voucher yet. The deferral is filed as R1242.
* *The marked field's fetcher is run under its compiled engine, `_entities` stubbed.* Its unit tests
  (`VoucherFieldDispatchTest`) answer `_entities` with a fetcher handing each parent the slot the
  dispatch hands it, the row and the representation's voucher, and let the compiled fetcher run with
  the environment graphql-java builds; a hand-built environment would restate the request context the
  runtime installs. The dispatch's own half runs whole against a refusing source, so the slot's
  content is read through the field rather than inspected.
* *The voucher reaches a marked field only directly under `_entities`.* An occurrence is kept per
  field, not per path, so the store cannot say a marked field is routed when reached through
  `_entities` and not when reached from a root; it routes the field, and the runtime hands the voucher
  down only from an `_entities` slot, so the field reached any other way answers null. The batched
  child's flip to the store carries that check over until occurrences are kept per path, filed as
  R1244.
* *The root-connection refusal retires with its code.* The branch the Tests section expected landed
  on trunk before this step: `VOUCHER_ISSUE_ON_ROOT_TYPE` had gained a root-connection case and the
  sakila `issuing` schema a `Language.filmsPage` connection. The code retires as planned, the
  `RootPaged` and `RootRelayed` refusal cases with it; the connection and its execution tests stay,
  reading each node's film id beside its voucher instead of off a lookup section, and the test that an
  absorbed field is withheld on the connection's nodes goes, nothing being absorbed.
* *The fields a representation carries are the resolvable keys' fields* (found reviewing the type
  marker, 2026-12-07). The transport left out every field of an authored key, so a field only a
  `resolvable: false` key selects, which no representation carries, went without `@requires`, and a
  node's `id`, keyed by the key Graphitron mints beside the author's, took `@requires` though every
  representation by that key carries it. The transport and `VOUCHER_GUARD_ON_KEY_FIELD` now read one
  predicate: a field of a resolvable authored key or of a resolvable minted one. `vouchers` moves after
  `minted-keys` to read the minted key itself rather than restate its rule; nothing in `minted-keys`
  reads a voucher relation. Composition confirms `@requires` on a field only a `resolvable: false` key
  selects (*Composition check*). The predicate is spelled inline in the two minted views and the
  refusal, as `graphitron_entity_key_entry_defect_rule.sql` spells its own; a stored relation at the
  grain "a representation by one of this type's resolvable keys carries this field", written by
  `minted-keys`, would state it once for all four readers. Left inline here, the relation being a
  ruling to propose (architect, pre-handover).

## Retired vocabulary

Directive surface: `@accept(key:)`; absorbed field, absorbing, withholding; the voucher key
`@key(fields: "internalGraphitronVoucher")` on either side; the lookup part, lookup section.

Store: `graphitron_voucher_member` (and its rule, and the member anti-join); `graphitron_accept_key`,
`graphitron_accept_key_rule.sql`; `graphitron_ast_accept_key_entry`; `graphitron_ast_accept_entry.key_fields`;
the `ISSUE` and `ACCEPT` roles of `graphitron_minted_key`; the `ACCEPT` arm of
`graphitron_key_field_binding_rule.sql`, and the `VOUCHER` kind of `graphitron_key_field_binding`
(its `kind` and sole-field CHECKs); `graphitron_voucher_component` and its rule; the member foreign key
of `graphitron_voucher_vouched_for`. The stage name `voucher-members`, if renamed. Retired at implementation: `graphitron_ast_accept_entry`,
`graphitron_ast_issue_vouched_for_entry`, `graphitron_ast_accept_vouched_for_entry`,
`graphitron_accept_vouched_for` and its rule, folded into their supertypes; the voucher's reach and
`graphitron_voucher_minted_application`, never shipped; the codes `VOUCHER_GUARD_UNREACHED` and
`VOUCHER_GUARD_REACHED_TWICE`, never shipped.

Code: `EntityKeyQuery.Alternative.Voucher`, `EntityKeyQuery.KeySource` (`VouchedFor`, `Lookup`),
`keySources`, `RawAccept.decodesOnto`, the `vouchedForField` EXISTS in `EntityKeyQuery`;
`EntityKeys.voucherHasNoSelect` and `SelectMethodBody`'s voucher check; in `HandleMethodBody`, the
voucher-first comparator in `priorityOrder`, `VoucherArm`, `NO_VOUCHERS` and the voucher-arm overload of
`emitAlternativeCascade`; in `emitVoucherArm`, the lookup section, the `cols` filled from it and the
name-order `VouchedFor` construction; the codec's lookup section and `Reason.KEY` in `VoucherRuntime`; the member joins in
`VoucherIssueQuery` and `VoucherBindingQuery`.

Not retired, though round 1's revision listed them: the rest of `emitVoucherArm` (verification, the
coerced values, the `VouchedFor` row now built in shape order, admission), the `PendingLoads` holder,
`loadKeyedPending`, `loadSlotPending` and the pending registration in `fetchEntities`, which the type
marker's entity-guard step keeps, and `rejectVoucher` and `VOUCHER_AUDIT`, which stay in the dispatch
and serve the marked field's producer too. R1208's substance lives in both builders reading one stored
order (*Absorbed R1208*).

Prose: "a voucher is checked while the entity dispatch registers its representations" and "a voucher
is verified before a key alternative is chosen": it is verified after, and only for an entity-guarded
type; "below an accepting type" for the subtree read on the vouched connection, which is now below an
entity-guarded type or below a marked field. Not retired: a vouched key "handed down by `_entities`",
which holds again under a type marker; the prose names the two places that mint one.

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

   > Response: the Dispatch section assumed the voucher travels with the key, which it no longer does.
   > Alf ruled (2026-12-07, in *Rulings*) for the second option and further, and after the round he
   > added a second mode, so the answer has two:
   >
   > * *Field marker.* A marked field reads with the voucher's access and the entity's row does not, so
   >   the marked field is a split whose producer holds the vouched connection. *The entity dispatch*
   >   verifies nothing and carries the voucher onto the slot it answers, and the fields between hand it
   >   down to a marked field on a nested type. *The guarded field's split* says where a `null` is
   >   produced (the marked field's fetcher, for a parent carrying no voucher or a `null` one, the
   >   producer's `when_empty` `NULL`) and which shape triggers it (any representation whose voucher
   >   field is absent or `null`). It holds for either outcome of the ride-along question, since an
   >   unmarked field reads on the caller's own connection in every fetch. A marked field must be
   >   nullable, a new refusal in *Store shape*.
   > * *Type marker.* The author asks for the row itself to need the voucher. The dispatch verifies the
   >   voucher after it has chosen the key alternative, never as one, reads the row on the vouched
   >   connection, and answers a `null` entity for a representation with a `null` voucher or none. Every
   >   field outside the type's keys carries `@requires`, so every fetch that reaches B's `_entities`
   >   for the type carries the voucher, and the ride-along question does not arise here either.
   >
   > *Router proof* drops the ride-along question and says why. *Tests* states the expected results, at
   > the marked field's fetcher and for the dispatch in both modes. *Other solutions we've considered*
   > records the `null` entity and the entity row on the vouched connection as rejected under field
   > markers, and says where the type marker asks for them.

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

   > Response: *Store shape* names the `vouchers` stage (ordinal 9 in `meta_stage`), after
   > `macro-expansion` (2) and `voucher-members` (1) and before `directive-applications` (12), as the
   > writer of the guard and of the reach it needs for markers below the accepting type, and lists their
   > readers, all downstream; the transport is the `@requires` rows `directive-applications` writes from
   > them. A's vouched-for column is not stored: `graphitron_voucher_vouched_for` keeps only the field
   > reference, the emit-side readers resolve the column as `AcceptVouchedForQuery` and `EntityKeyQuery`
   > do, `graphitron_voucher_component` retires, and A's `VOUCHER_VOUCHED_FOR_NOT_A_COLUMN` is raised in
   > `entity-key-alternatives` (48) beside B's, downstream of `occurrence-bindings` (39).
   > `voucher-members` keeps its place: `graphitron_field_minted` unions every `graphitron_voucher_field`
   > row into `graphitron_field`, so the voucher field must exist before macro expansion; it loses only
   > the members.

Non-blocking:

* The A side says A writes its own `@key` "(resolvable or not)". If B has a root field returning `Sak`, a
  guarded field reached from it needs the router to jump to A for the voucher. With A's key
  `resolvable: false`, that jump does not exist and composition will likely refuse the supergraph as
  unsatisfiable. That is worth adding to the router proof and to the how-to, since Graphitron cannot see
  across subgraphs to refuse it.

  > Response: taken. *A side* says A's key must be resolvable where B has a root field returning the
  > type, and *Router proof* checks it; the how-to owes it through *Prose owed*.
* `graphitron_key_field_binding`'s `kind` CHECK keeps `'VOUCHER'` only for the `ACCEPT` arm that retires.
  It could join the retired vocabulary.

  > Response: taken, in *Minting* and *Retired vocabulary*; B's voucher field keeps its `VOUCHER`
  > occurrence binding, a different relation.

### Round 2: Spec → Ready, sign off (session_01WkW2JGrf27ThBhCLpdX5nu, 2026-12-07)

Both round-1 findings are answered, and the two-mode plan answers both gate questions. The goal reads on its
own. The plan extends shapes already in the tree: the split arm of `graphitron_producer_candidate_rule.sql`
on the tenant fan-out's precedent, a `ROUTED` connection part beside `TENANT`, a stepped reach like
`graphitron_type_schema_reach`. Every stage it names reads upstream only.

Non-blocking, for the implementer:

* *Emission* calls `ConnectionKeyHandDown` "the one writer of `localContext`". The generated `handDown`
  in `ConnectionRuntimeClassGenerator` writes it too (`ConnectionKey.forTenant(tenantKey)`), and the
  node and entity dispatchers' per-tenant groups call it. In a multi-tenant build, the field-marker
  dispatch's slot and a tenant fan-out between the entity and a nested marker go through that writer.
  It has to carry the voucher as well, or the voucher is dropped there.

### Round 3: In Review → Done, request rework (session_01WkW2JEnVRq5SzzoGez3iUQ, 2026-12-08)

Reviewed at trunk `da8b656a91`; every implementation commit was covered by a green full build at
`6ff6e034ad`. The model side delivers the contract as the *Implementation notes* amend it: the
retirement sweep is clean outside migration prose, every new refusal is declared with a fragment and a
defect document, the guard has an owner, grain, prune and upstream reads, and composition runs in CI and
fails the build. Both markers behave as specified for a table-bound child, and most behaviours are
pinned by compiled-engine tests. The item goes back to Ready on one correctness fault, gaps in the
evidence, and docs that contradict what shipped.

1. **A guarded interface or union field fails open (question 1).** `graphitron_producer_candidate_rule.sql`
   splits a guarded field only when its target carries `@table`; a union, or an interface with
   table-bound participants, takes the polymorphic SELECT candidate, passes
   `VOUCHER_GUARD_NOT_SPLITTABLE` (`graphitron_fetcher_entry_defect_rule.sql`, which refuses only a field
   with no SELECT or LOOKUP candidate), and `occurrence-routes` routes it `VOUCHED_FOR`. The walk consults
   the route only on the table-bound object arm and the routine chain (`FieldBuilder` `routedByVoucher`;
   `DeliveryFactRelation` under `tableAnchoredChild`), and only `ChildField.BatchedTableField` emits the
   voucher step. The field therefore reads on the caller's own connection (`keyIn` unwraps `Carried`),
   never verifies the voucher, answers data with a `null` voucher and accepts a tampered one. Nothing
   checks that every stored vouched route was emitted, and no fixture has a guarded union or interface.
   *Satisfied by:* either refusing such a marker (NOT_SPLITTABLE and the route on the split arm's
   predicate) or emitting the step for polymorphic producers; a defect or scenario document for each,
   and a check that a stored vouched route with no emitted step fails the build rather than reading open.

   > Response: refused, as a deferral. The guard's split arm in `graphitron_producer_candidate_rule.sql`
   > now asks for a table-bound *object* target, so a single-table interface no longer slips into it,
   > and a guarded field returning a union or an interface draws `VOUCHER_GUARD_POLYMORPHIC_UNSUPPORTED` (since renamed `VOUCHER_GUARD_TARGET_UNSUPPORTED`, which takes a `@service` field too),
   > basis `UNSUPPORTED`, in the fetchers stage; `VOUCHER_GUARD_NOT_SPLITTABLE` keeps the rule it names.
   > `voucher-guard-refusals` holds a union, a multi-table interface and a single-table interface, with
   > `Split.language` as the near miss. The route rule is left keyed on the guard: a refused graph is never
   > classified, so restating the predicate there would add a copy with no reader (architect). Generation
   > now fails if a routed field classifies to any leaf but `ChildField.BatchedTableField`, the one the
   > voucher step is emitted for (`GraphitronSchemaBuilder.requireVouchedRoutesBatched`, pinned by
   > `VouchedRouteInvariantTest`). Reading such a field with the voucher is left to a Backlog item.
2. **Completeness is not evidenced for what lies below a marked field (question 2).** Step 3 hands the
   vouched key down (`ConnectionKeyHandDown.ofVouchedKey`) so producers below read on it; no test at any
   tier has a producer below a marked field (`hendelser { title }`, `entries { line }` are leaves), and the
   spec's "a count below it included" exists only under the type marker. The hand-down also re-asks the
   carrier (`.localContext(OwnedConnections.of(env).closeVouched())`, evaluated at completion) instead of
   handing down the key the batch read on; per-level dispatch keeps it safe today, but the key should be
   captured. *Satisfied by:* a fixture with a child and a count below a marked field, executed, and the
   hand-down taking the batch's key.

   > Response: the routed field's fetcher now takes the vouched-for set its parent's value joined
   > (`OwnedConnections.vouchedSet()`, right after the admission) and hands down that set's key once the
   > load completes, rather than asking the carrier again; the carrier holds a `VouchedSet` handle per set,
   > its key set when the set closes. In `accepting.graphqls`, `RapportLinje` below the marked
   > `VgsRapport.entries` gains a `@splitQuery` child and an `@asConnection` page over the same report's
   > entries, which only the vouched key's owners pass; `VoucherAcceptExecutionTest` reads both with a
   > `totalCount` and finds every row, on the report's default key and the field's one vouched key alone.
3. **A issuing from a root-returned keyed entity is not executed (question 2).** The Tests section lists
   it; `issuing.graphqls` declares `vouchedReports` and no test runs it, no test has A's `_entities`
   answer `internalGraphitronVoucher` (the `@requires` hop itself), and the field-marker accept tests forge
   their vouchers with B's codec. *Satisfied by:* an execution test on A's side for both the root field
   and `_entities`, and at least one accept test using an A-issued token.

   > Response: `VoucherIssueExecutionTest` now runs A's side of the field marker: `vouchedReports`, a
   > root returning the keyed `VgsRapport`, answers each row a voucher vouching for its owner, and A's
   > `_entities`, given a report's key alone, answers that report's voucher, the hop `@requires` asks of
   > the router. `VoucherAcceptExecutionTest` presents vouchers taken from A's `_entities` to B, and the
   > marked entries open for both owners on one vouched key.

4. **The cap's scope is unstated (question 1).** Since the next-set ruling each set has its own cap and
   connection, so K aliased `_entities` fields admit up to K times the cap. `voucher-handover.adoc`
   ("one request admits", "bounds what one request costs") and the generated `VouchedValueLimit` javadoc
   still promise a per-request bound. *Satisfied by:* a ruling on what the cap bounds, and docs and javadoc
   saying it.

   > Response: Alf ruled the cap bounds what one connection key admits (*Rulings on round 3*), which is
   > what shipped. `VouchedValueLimit`'s javadoc, `admitVouched`'s, `withVouchedValueLimit`'s,
   > `voucher-handover.adoc`, `accept.adoc` and `runtime-api.adoc` now say so, and `accept.adoc` no longer
   > says a second `_entities` field shares the first one's connection. `VoucherAcceptExecutionTest`
   > pins it with a cap of one: two aliased `_entities` fields lease one key each, and a type-marked and
   > a field-marked entity in one fetch take a set each, with no error in either.
5. **Author-facing docs contradict what shipped (gate, user-facing-doc check).**
   * `accept.adoc` says a value admitted after the set closed fails as past the cap; it starts the next set.
   * `accept.adoc` says the same field reached outside a vouched subtree runs on the request's own
     connection; a field-marked field reached from a root of B answers `null`, which no manual page says.
   * `directives.graphqls`'s `@accept` description says the voucher field is minted `@inaccessible`; only
     the issuing side's is.
   * `VOUCHER_GUARD_WITHOUT_ACCEPT.adoc`, `VOUCHER_GUARD_BOTH_MODES.adoc` and `VOUCHER_ACCEPT_UNGUARDED.adoc`
     advise marking fields an accepting type reaches; following the first draws the same refusal.
   * `issue.adoc` and `directives.graphqls` require A's key resolvable only where B has a root field; the
     composition finding makes it unconditional, as `voucher-handover.adoc` says.
   * The `@issue` and `@accept` reference examples publish `eierId` outside the key without `@shareable`
     and do not compose together.
   * The migration sections omit `@shareable` on A's newly published vouched-for fields, A's key being
     resolvable, and that a field marker forces a nullable field; token version 3 and the Java API break
     appear only in commit footers.
   * `docs/security.adoc` § Vouchers across subgraphs exists (the note says the manual has no security
     guide) and does not mention `@requiresVoucher`, the `null` answers or `LIMIT`.
   * `ConnectionKeyShape` and the generated `VouchedFor` javadoc still say "in name order".

   > Response: each fixed. `accept.adoc` says a second `_entities` field starts a set of its own, and
   > that a marked field reached from a root of B answers `null`; the `@accept` description mints the
   > voucher field `@external` only; the three fragments keep a marker on the accepting type or its own
   > fields; `issue.adoc` and the `@issue` description ask for a resolvable key unconditionally; both
   > reference examples mark `eierId` `@shareable`; the migration sections in `accept.adoc`, `issue.adoc`
   > and `voucher-handover.adoc` name `@shareable`, the resolvable key, the nullable marked field, the
   > voucher field `@external` only, token version 3 and the `ConnectionKey.vouchedFor()` change;
   > `docs/security.adoc` § Vouchers across subgraphs names `@requiresVoucher`, the `null` answers and
   > the cap; `ConnectionKeyShape` and the generated `VouchedFor` say the first accepting type's
   > `vouchesFor` order.

6. **The gate's own obligations (workflow).**
   * The body is not collapsed to what shipped: the Goal's nested example, the reach, nested split prose
     and nested tests stand, with one blanket note to read them as scoped out.
   * Work left over has no item: nested markers; a marker on a `@service` field; storing the vouched-for
     order once (R1208's substance is half delivered: two readers derive "the first accepting type by
     name" in duplicated SQL, and no test checks `ConnectionKeyShape.read` on `voucher-accept-two-orders`
     agrees with the dispatch); the resolvable-key-field relation; occurrences per path.
   * R1119 still says this item "checks its own with one real-router harness" and still owes the
     composition check and docs move this item delivered; its first-client draft describes the absorbing
     form.
   * R876's node on `graphitron_voucher_reach` assumes it exists; it never shipped. The node "A field of
     an authored key is stated once" still describes the resolvable and minted-`id` misbehaviour as open,
     which this item fixed.

   > Response: the body is collapsed to what shipped. The Goal shows a field marker on a field of the
   > accepting type itself, citing the sakila fixture, and the reach, the nested split prose and the
   > nested tests are gone; the plan's sections state the refusals each stage raises as shipped. The
   > leftover work is filed: nested markers as R1241, the vouched read of a polymorphic or `@service`
   > field as R1242, the vouched-for order stored once as R1243 (with the `ConnectionKeyShape.read`
   > agreement test as its evidence), occurrences per path as R1244. The resolvable-key-field relation
   > needs no item of its own: it is R876's node "A field of an authored key is stated once, and every
   > rule asking reads it". R1119 now says this item delivered the composition check (Rover in CI) and
   > the docs, and its first-client draft describes the shipped form. R876's two nodes are left to the
   > session working on R876, per Alf's ruling below: that session updates the reach node (the reach
   > never shipped) and the key-field node (the resolvable and minted-`id` misbehaviour this item fixed),
   > and it reviews this round.

Non-blocking: a type marker on a type with only key fields mints an unused `@external`
(`EXTERNAL_UNUSED`), and an authored `@requires` on a transported field gets a second one; neither is
refused. The comment in `graphitron_fetcher_entry_defect_rule.sql` saying NOT_SPLITTABLE is raised only
where the vouchers stage refuses nothing else is wrong (the key-field case draws both). The
`@assertEmpty(graphitron_key_field_binding, kind = 'VOUCHER')` claim is vacuous under the new CHECK.

> Response: both refusals are built, per Alf's rulings: `VOUCHER_GUARD_ONLY_KEY_FIELDS` at the type's
> `@requiresVoucher` and `VOUCHER_GUARD_REQUIRES_WRITTEN` at the authored `@requires`, each claimed in
> `voucher-guard-refusals.graphqls`. The `NOT_SPLITTABLE` comment is rewritten to say what the arm
> refuses, and the vacuous claim is removed from `voucher-accept.graphqls`.

**Rulings on round 3 (Alf, 2026-12-08).**

* *The cap bounds what one connection key admits.* Alf first ruled "Taket gjelder per forespørsel", then
  settled what that means once the sets were on the table: "To aliaserte _entities-felt i samme operasjon
  skal bli to forskjellige connectionkey-verdier. De lever side ved side og ser ikke hverandre. Taket
  gjelder hva som slippes inn i en connectionkey." And for a type-marked and a field-marked type in one
  fetch: "Vi splitter og håndterer de forskjellige typene hver for seg." Each vouched-for set closes into
  one `ConnectionKey` and is capped on its own, as shipped. Finding 4 is settled by saying so:
  `admitVouched`, the `VouchedValueLimit` javadoc and `voucher-handover.adoc` state the per-key bound,
  and a test pins two sets in one request each taking the full cap (two aliased `_entities` fields, and
  a type-marked and a field-marked type in one fetch).
* *A field marker graphitron cannot yet read with the voucher is a deferral.* "Enig med arkitekten. Vi
  flytter det." A marked field returning a union or an interface, and one a `@service` answers, draw
  `VOUCHER_GUARD_TARGET_UNSUPPORTED`, basis `UNSUPPORTED`; `VOUCHER_GUARD_NOT_SPLITTABLE` keeps the
  scalar read off the entity's own row.
* *The rework is the implementing agent's.* "Det er skyagenten som gjør rework." Finding 1 goes first,
  since it is on trunk and reads open: a guarded union or interface field is refused or given the
  voucher step before anything else in this round, and lands on its own.
* *R876's nodes are R876's.* "Jeg lar agenten som jobber med R876 oppdatere." The two R876 nodes finding 6
  names, the reach that never shipped and the key field stated once, are updated by the session working on
  R876, which also reviews this item's next round; the handover says so.
* *A type marker with only key fields is refused, with a code of its own.* "Avvis med egen kode." Such a
  marker guards nothing, and the `@external` it would mint is unused.
* *An authored `@requires` on a field that is minted one is refused.* "Avvis forfatter requires på felt som
  allerede får en."

**Follow-up on round 3 (relayed by Alf, 2026-12-08), on the rework before it went back to review.**

1. *Two aliased `_entities` fields with field markers probably share one set.* The marked fields of
   both aliases admit at one level, before any loader runs, so they joined one key with one cap,
   against the ruling of one connection key per alias; no test covered it.

   > Response: a set now belongs to the root field it was admitted under, by its result key
   > (`OwnedConnections.admitVouched`'s lane), so each alias admits into sets of its own whatever the
   > marker. `twoAliasedLookupsOfFieldMarkedEntitiesAreTwoVouchedSets_eachCappedOnItsOwn` pins it at a
   > cap of one.

2. *The cap's wording is stale wherever it is said.* `LIMIT_MESSAGE`, which clients see, said "one
   request", as did `runtime-extension-points.adoc` (twice), `runtime-api.adoc`, the javadoc
   `ConnectionRuntimeClassGenerator` emits and the dispatch's comments on "the operation's vouched-for
   set".

   > Response: each says per set, and so per connection key; the message reads "one connection key
   > reads". `accept.adoc`, `GlobalUnitKind` and `PlanCompileGraph` said it too and are fixed.

3. *The skip-list commit was no refactor.* It adds four `NOT_SPLITTABLE` defects an author sees, two
   with misleading advice (`Stranded`, with no `@accept`, and `Whole`, already marked whole).

   > Response: the commit is typed `feat`. The doubles stay, as `defects-as-facts.adoc` § Ownership
   > accepts, and the advice of `NOT_SPLITTABLE` and `TARGET_UNSUPPORTED` now sends an author to the
   > other refusal first where the marker draws one.

4. *Two fail-closed holes worth closing while the code is open.* The admission and the read of the
   set it joined were two calls, between which the set could change; the loader batch was not split
   per set.

   > Response: `admitVouched` answers the set the value joined, and the dispatch's admission hands it
   > on: the type marker's pending loads each close their own set, and a routed field's fetcher holds
   > it, names its loader for it (`vouchedLoaderName`), and hands down its key. The batch reads on the
   > set its first key's fetcher admitted into (`closeVouchedAdmittedBy`); since the loader is named
   > for the set, every key of a batch joined it.

Small: `fact-model.adoc` named the voucher members, gone with the first form, and now names the
markers, fields and vouched-for fields; *A side* says the key is resolvable unconditionally; the
roadmap commit that also dropped a test claim is typed `test`.
