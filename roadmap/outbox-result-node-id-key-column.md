---
id: R1263
title: "An @outbox argMapping path on $result that ends on a node id may name a key column after it, carrying that column"
status: In Progress
bucket: feature
priority: 3
theme: runtime-connection
depends-on: []
created: 2026-12-13
last-updated: 2026-12-14
---

# An @outbox argMapping path on $result that ends on a node id may name a key column after it, carrying that column

## Goal

An `@outbox` message can carry one key column of a node id it already reads, whether the id comes from an argument or from the field's result. Today the argument form does it (`customer: input.bookingId.customer_id`, `outbox.adoc` § Where a value comes from), but a `$result` path that ends on a node id cannot go on to a key column: it is refused with `ARGMAPPING_SOURCE_MISFIT`. When this lands, the same suffix works there too: a name that is no key column of the node is `ARGMAPPING_KEY_COLUMN_UNRESOLVED`, as on the argument form, and lists follow the rule `$result` already has.

```graphql
type Soknad @node(typeId: "soknad", keyColumns: ["soker_id", "opptak_kode"]) @table(name: "soknad") {
  id: ID! @nodeId
}

type Mutation {
  opprettSoknadISoknadsbehandling(input: OpprettSoknadInput!): OpprettSoknadPayload
    @service(service: {className: "...OpprettSoknadISoknadsbehandlingService"})
    @outbox(event: "SoknadOpprettetISoknadsbehandling",
            argMapping: "objekt: $result.opprettet.soknad.id, paVegneAvSoker: $result.opprettet.soknad.id.soker_id")
}
```

Today (10.0.0-RC66) `paVegneAvSoker: $result.opprettet.soknad.id.soker_id` is refused with `ARGMAPPING_SOURCE_MISFIT` ("a landed $result path that reads no node id, column or value the message can take"). After, the payload's `paVegneAvSoker` holds the `soker_id` (a UUID) read from the key column of the record the service handed back, the same value `input.<soknadId>.soker_id` would decode from the id.

The driver is FS opptak (MR !7617): `paVegneAvSoker` moves out of the session and into message payloads. In `opprettSoknadISoknadsbehandling` the applicant is created inside the call, so only a message written after the service returns can carry it; Alf allowed that as a temporary exception until the field is split (relayed by the R1256 session, 2026-12-13).

## Rulings

* 2026-12-13, Alf: the item is filed at Spec from the R1256 session's request, and the `ERROR` message must be handled too ("Vi må også håndtere det her i on-error-melding").
* 2026-12-13, Alf, after Spec review round 1: "The $error can be moved out." The `$error.<field>` form is its own item, R1264. The `ERROR` message is handled here by stating what it can carry today: a key column off an argument node id, which the argument form already supports, and on `opprettSoknadISoknadsbehandling` nothing (see Resolved).

## Plan

* **Where it applies.** On a `SUCCESS` message, a `$result` path ending on a node id: on an `@mutation` field the written type's node id, on a `@service` field the node id of a record a member returns (`$result.<member>...id`). Not on a begin message, where `$result` is refused already. On an `ERROR` message `$result` stays refused (the write was rolled back); the key column there comes off an argument node id, which works today, or off `$error` once R1264 lands.
* **Lists.** The suffix follows the list rule `$result` already has on each source: on an `@mutation` field with a list result it yields an array, one value per written row, as the bare id does; on a `@service` field a path through a list stays refused (`ARGMAPPING_SOURCE_MISFIT`, "through a list, where a key holds one value"), with or without the suffix. This item opens no list `$result` did not already admit. Consolidating the two into the argument form's rule is R1265.
* **The value.** Read from the record's own key column (no encode and decode round trip). That includes a member whose GraphQL field carries `@splitQuery`, as `soknad: Soknad!` does in the example: the suffix reads the record member the service handed back, never the split query's fetch.
* **The refusals.** A suffix naming no key column of the node is `ARGMAPPING_KEY_COLUMN_UNRESOLVED`, raised where the argument form raises it (`occurrence-bindings/graphitron_entry_defect_key_column_rule.sql`), not a second rule. That rule and `graphitron_argmapping_landing_key_column_rule` filter on neither directive nor sigil, so a `$result` path, which already walks `graphitron_argmapping_step` and lands as a `COLUMN` past a `NODE_ID` element, is resolved and refused by them today. A suffix after anything that is not a node id stays `ARGMAPPING_SOURCE_MISFIT`. The misfit rule (`outbox/graphitron_outbox_entry_defect_pair_rule.sql`) stops refusing a node-id path with a key-column suffix.
* **Store and emission.** The `$result` path reuses the argument form's key-column resolution rather than standing a parallel one. What changes is `graphitron_outbox_key_rule` picking the projection up: today it joins the key-column landing only where `bound_to` has no `$` and the landing only where `trailing_name IS NULL`; both widen to a `$result` path with a trailing key column, and `graphitron_outbox_key`'s `CHECK (key_position IS NULL OR fill = 'ARGUMENT')` relaxes with them. Emission lands in the outbox emitter beside the existing `$result` leaf. Nothing new in the walk.
* **Tests.** Fact documents for the accepted forms and for the refusal; unit-tier tests calling the emitted outbox writer; an execution test with a `@service` handing back a record, and one with an `@mutation` list result yielding an array; a fact document pinning the `@service` list refusal with the suffix.
* **Docs.** `outbox.adoc` § Where a value comes from: the `$result` row gains the key-column suffix.

## As built

* **The key.** A `$result` key naming a key column is `reads = NODE_ID` with `node_type_name`, `column_name` and `key_position` set, the shape the argument form already gives the same authored suffix, so one form has one encoding on both sources. The `CHECK` on `graphitron_outbox_key` admits a `key_position` on a `NODE_ID` key; `COLUMN` keeps meaning a column of the written row.
* **The rule.** `graphitron_outbox_key_rule`'s `@mutation` arm opens its key-column join (`dc`) to `$result.` paths and finds the node id through it when the path does not stop on it; the one-segment guard admits a resolved key column. The `@service` arm joins the same projection (`rk`), finds the record step from the landing (one step before it, the trailing name consuming no step) rather than from `segments - 1`, and compares the steps before it to that step. The primary-key requirement applies only where the id is encoded.
* **Refusals.** The misfit rule skips a `$result` entry whose landing projects a key column that did not resolve, so an unknown name is `ARGMAPPING_KEY_COLUMN_UNRESOLVED` alone. A `@service` path through a list stays a misfit with the suffix.
* **Emission.** `OutboxEmitter.nodeIds` reads the column off the written rows (an array on a list result) and `valueLeaf` off the returned record, both by `keyPosition` from the row's node keys; `OutboxQuery.accessors` stops one step earlier for a key column.
* **Tests.** `scenarios/outbox-result-key-column` (the three accepted forms) and `defects/outbox-result-key-column-refused` (an unknown name, a `@service` list); `OutboxResultKeyColumnEmitterExecutionTest` compiles and calls the `@service` companion; `OutboxExecutionTest` and `ServiceOutboxExecutionTest` carry the `@mutation` single and list and the `@service` record through the sakila example.
* **Rework after the Done round.** The emitter test took whichever method of three parameters reflection listed last, sometimes the JSON helper's synthetic lambda; it now skips synthetic methods (`ad16f4c14d`). A verification build on a tree holding that fix, every module green, ran `graphitron-sakila-example`: `OutboxResultKeyColumnEmitterExecutionTest` 2, `OutboxExecutionTest` 16 and `ServiceOutboxExecutionTest` 10, none failing, the three new cases among them.
* **The `@mutation` arm keeps the primary-key node.** Where a key column is named it still requires the written table's one node keyed by its primary key, as the encoded id does, while the `@service` arm reads the column off the record without it. Nothing needs the `@mutation` case widened yet.
* **Architect, at pickup.** Raised: keep the change to removing gates in the key rule, no second relation (followed); reuse `NODE_ID` plus `key_position` rather than `COLUMN` or a new value (followed); avoid a double defect on an unresolved suffix (followed); no outbox test calls the writer at the unit tier, so name the test (the emitter test above is execution tier, the pattern its siblings use). It also flagged the rule's size as a sign a derivation is skipped upstream; not addressed here.

## Resolved

* **What the `ERROR` message of `opprettSoknadISoknadsbehandling` carries for `paVegneAvSoker`: nothing.** Checked with the R1256 session against FS opptak, 2026-12-13. The field has no `@outbox(on: ERROR)` today; its error union (`OpprettSokerISoknadsbehandlingError`, the `SoknadFeil*` types, `IkkeAutorisertError`, `OpptakUgyldigInput`) carries only `message` and `path`, no node id; and the input names no søker either (an opptak id, a person id or new personalia), while a søker created inside the call is rolled back with it. So !7617 does not depend on the `$error.<field>` form, which moved to R1264.

## Reviewer findings

### Spec → Ready, round 1 (session_01WkW2JGh2pjeDoHm7WBQEhR), 2026-12-13: request revisions, questions 1 and 2

The `$result` half holds on both questions. A `$result` path already walks `graphitron_argmapping_step`, so `graphitron_argmapping_landing_rule` gives it a `COLUMN` landing past a `NODE_ID` element. `graphitron_argmapping_landing_key_column_rule` and `graphitron_entry_defect_key_column_rule` filter on neither directive nor sigil, so they resolve and refuse such a path today. What is missing is the key rule picking the projection up: `dc` is joined only where `bound_to` has no `$`, and `ld` only where `trailing_name IS NULL`. `graphitron_outbox_key`'s `CHECK (key_position IS NULL OR fill = 'ARGUMENT')` relaxes with it. Every file, code and doc section the plan names exists as named.

1. **The `$error` half has no node id to reuse a resolution on (question 1, viability; question 2, fit).** An `$error.<field>` key never reaches the argMapping walk. `graphitron_outbox_key_rule`'s `ERROR` arm resolves it by field name against every member of the errors field, with no step, no landing and no occurrence: its `landing_coordinate` and `node_type_name` are always `NULL`. `OutboxEmitter.errorLeaf` reads it through each error type's fetcher. So the plan's two reuse claims do not hold for `$error`. One is "the `$result` and `$error` paths reuse it [the argument form's key-column resolution]". The other is "`ARGMAPPING_KEY_COLUMN_UNRESOLVED` ... raised where the argument form raises it ... not a second rule". Both run on `graphitron_argmapping_landing` and `graphitron_occurrence_node_id` rows, and an error type's field has neither. The plan also never says what makes an `@error` type's field "a node id". Neither `nodeId.adoc` nor `outbox.adoc` says `@nodeId` applies on an `@error` type. Under a union, every member would also have to agree on the node, since one key column is decoded whichever error it was. To satisfy: say what declares an error field a node id of which node, and how the members must agree. Then say where its key column resolves and where its refusal is raised: error-type fields gain occurrences the landing rules then cover, or there is a named second path, and the plan admits the second rule. Splitting `$error` into its own item is another way to settle this. The Resolved section shows !7617 does not need it, but the ruling asks for it, so that call is the author's and Alf's, not mine.

2. **The list sentence conflicts with the source's own list rule (question 2).** "A list on the way yields an array, one deep per list, as the argument form does" takes the argument form's list behaviour. But `outbox.adoc`'s `$result` row refuses "a path through a list" on a `@service` field. The key rule's service arm and the misfit rule's "through a list, where a key holds one value" enforce that. As written, `$result.items.id.soker_id` would be accepted while `$result.items.id` stays refused. To satisfy: say whether the suffix follows each source's existing list rule (an array on an `@mutation` list result, refused through a list on a `@service`), or whether this item also opens `$result` lists, and if so for the bare id too.

Ready once the plan says how an `$error` field is known to be a node id and where its key column resolves and is refused (or moves `$error` out), and which list rule the suffix follows.

### Spec → Ready, round 2 (session_01WkW2JGh2pjeDoHm7WBQEhR), 2026-12-13: sign off

Both findings are settled in the plan body. `$error` moved to R1264 on Alf's ruling. The suffix now follows `$result`'s existing list rule on each source, and the consolidation is filed as R1265. Non-blocking: the `@mutation` arm of `graphitron_outbox_key_rule` also admits only a one-segment `$result.` path (`POSITION('.' IN SUBSTRING(r.bound_to, 9)) = 0`), so `$result.id.soker_id` needs that guard widened beside the two joins the plan names.

### In Review → Done, round 1 (session_01WkW2JGh2pjeDoHm7WBQEhR), 2026-12-13: request more work, question 4

Question 3 holds on reading. The change is the one the spec approved: `graphitron_outbox_key_rule` opens its key-column projection to `$result.` paths in both arms, including the one-segment guard the Spec round flagged. The `CHECK` on `graphitron_outbox_key` admits `key_position` on a `NODE_ID` key. The misfit rule skips a landing whose key column did not resolve, so an unknown name is `ARGMAPPING_KEY_COLUMN_UNRESOLVED` alone. `OutboxEmitter.nodeIds` and `valueLeaf` read the column instead of encoding the id. `outbox.adoc`'s `$result` row states the new rule and leaks no roadmap markers.

1. **The named evidence does not pass, and the rest of it never ran (question 4).** `OutboxResultKeyColumnEmitterExecutionTest` errors on both cases with `IllegalArgumentException: argument type mismatch` at its `card.invoke(...)`. It fails in CI's `build` job on `42a9bd628` and again in a local scoped build, so it is not a flake, and trunk is red from the feature commit on. The `graphitron` module failing also made CI skip `graphitron-sakila-example`. So the `OutboxExecutionTest` and `ServiceOutboxExecutionTest` cases the As built section names (`@mutation` single and list, `@service` record) have not run on any recorded build. A likely cause, unconfirmed: the test takes as the companion whichever declared method of `Fetchers` has three parameters. `getDeclaredMethods()` also returns synthetic `lambda$…` methods, in unspecified order. `OutboxArgumentEmitterExecutionTest` picks its companions by name. To satisfy: make the test pass, and show a verification build that covers `graphitron-sakila-example` green.

Non-blocking: the `@mutation` arm still requires the written table's one node keyed by its primary key (`nt`) where a key column is named, while the `@service` arm drops that requirement for a key column. Nothing needs the `@mutation` case yet; say so in As built if it stays.
