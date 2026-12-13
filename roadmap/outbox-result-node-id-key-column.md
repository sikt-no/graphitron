---
id: R1263
title: "An @outbox argMapping path on $result or $error that ends on a node id may name a key column after it, carrying that column"
status: Spec
bucket: feature
priority: 3
theme: runtime-connection
depends-on: []
created: 2026-12-13
last-updated: 2026-12-13
---

# An @outbox argMapping path on $result or $error that ends on a node id may name a key column after it, carrying that column

## Goal

An `@outbox` message can carry one key column of a node id it already reads, decoded out of the id, whatever source the id comes from. Today the argument form does it (`customer: input.bookingId.customer_id`, `outbox.adoc` § Where a value comes from), but a path on `$result` or `$error` that ends on a node id cannot go on to a key column: it is refused with `ARGMAPPING_SOURCE_MISFIT`. When this lands, the same suffix works there too, with the argument form's rules: a name that is no key column of the node is `ARGMAPPING_KEY_COLUMN_UNRESOLVED`, and a list yields an array.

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

## Plan

* **Where it applies.** On a `SUCCESS` message: a `$result` path ending on a node id, on an `@mutation` field (the written type's node id) and on a `@service` field (a member's record, read through `$result.<member>...id`). On an `ERROR` message: an `$error.<field>` path ending on a node id. Not on a begin message, where `$result` and `$error` are refused already. A list on the way yields an array, one deep per list, as the argument form does.
* **The value.** Read from the record's own key column where the source is a record (no encode and decode round trip). That includes a member whose GraphQL field carries `@splitQuery`, as `soknad: Soknad!` does in the example: the suffix reads the record member the service handed back, never the split query's fetch. Decoded out of the id where the source is an encoded id (`$error.<field>`), with the argument form's `null` for a value that is not an id of that node.
* **The refusals.** A suffix naming no key column of the node is `ARGMAPPING_KEY_COLUMN_UNRESOLVED`, raised where the argument form raises it (`occurrence-bindings/graphitron_entry_defect_key_column_rule.sql`), not a second rule. A suffix after anything that is not a node id stays `ARGMAPPING_SOURCE_MISFIT`. The misfit rule (`outbox/graphitron_outbox_entry_defect_pair_rule.sql`) stops refusing a node-id path with a key-column suffix.
* **Store and emission.** The argument form's key-column resolution is the precedent; the `$result` and `$error` paths reuse it rather than standing a parallel one. Emission lands in the outbox emitter beside the existing `$result` and `$error` leaves. Nothing new in the walk.
* **Tests.** Fact documents for the accepted forms and for the refusal; unit-tier tests calling the emitted outbox writer; an execution test with a `@service` handing back a record and an `ERROR` message reading an `$error` node id.
* **Docs.** `outbox.adoc` § Where a value comes from: the `$result` and `$error` rows gain the key-column suffix.

## Resolved

* **What the `ERROR` message of `opprettSoknadISoknadsbehandling` carries for `paVegneAvSoker`: nothing.** Checked with the R1256 session against FS opptak, 2026-12-13. The field has no `@outbox(on: ERROR)` today; its error union (`OpprettSokerISoknadsbehandlingError`, the `SoknadFeil*` types, `IkkeAutorisertError`, `OpptakUgyldigInput`) carries only `message` and `path`, no node id; and the input names no søker either (an opptak id, a person id or new personalia), while a søker created inside the call is rolled back with it. So !7617 does not depend on the `$error.<field>` form. It stays in the item because the ruling above asks for the `ERROR` message to be handled, and the suffix should not work on one source and be refused on its sibling.

## Reviewer findings

### Spec → Ready, round 1 (session_01WkW2JGh2pjeDoHm7WBQEhR), 2026-12-13: request revisions, questions 1 and 2

The `$result` half holds on both questions. A `$result` path already walks `graphitron_argmapping_step`, so `graphitron_argmapping_landing_rule` gives it a `COLUMN` landing past a `NODE_ID` element. `graphitron_argmapping_landing_key_column_rule` and `graphitron_entry_defect_key_column_rule` filter on neither directive nor sigil, so they resolve and refuse such a path today. What is missing is the key rule picking the projection up: `dc` is joined only where `bound_to` has no `$`, and `ld` only where `trailing_name IS NULL`. `graphitron_outbox_key`'s `CHECK (key_position IS NULL OR fill = 'ARGUMENT')` relaxes with it. Every file, code and doc section the plan names exists as named.

1. **The `$error` half has no node id to reuse a resolution on (question 1, viability; question 2, fit).** An `$error.<field>` key never reaches the argMapping walk. `graphitron_outbox_key_rule`'s `ERROR` arm resolves it by field name against every member of the errors field, with no step, no landing and no occurrence: its `landing_coordinate` and `node_type_name` are always `NULL`. `OutboxEmitter.errorLeaf` reads it through each error type's fetcher. So the plan's two reuse claims do not hold for `$error`. One is "the `$result` and `$error` paths reuse it [the argument form's key-column resolution]". The other is "`ARGMAPPING_KEY_COLUMN_UNRESOLVED` ... raised where the argument form raises it ... not a second rule". Both run on `graphitron_argmapping_landing` and `graphitron_occurrence_node_id` rows, and an error type's field has neither. The plan also never says what makes an `@error` type's field "a node id". Neither `nodeId.adoc` nor `outbox.adoc` says `@nodeId` applies on an `@error` type. Under a union, every member would also have to agree on the node, since one key column is decoded whichever error it was. To satisfy: say what declares an error field a node id of which node, and how the members must agree. Then say where its key column resolves and where its refusal is raised: error-type fields gain occurrences the landing rules then cover, or there is a named second path, and the plan admits the second rule. Splitting `$error` into its own item is another way to settle this. The Resolved section shows !7617 does not need it, but the ruling asks for it, so that call is the author's and Alf's, not mine.

2. **The list sentence conflicts with the source's own list rule (question 2).** "A list on the way yields an array, one deep per list, as the argument form does" takes the argument form's list behaviour. But `outbox.adoc`'s `$result` row refuses "a path through a list" on a `@service` field. The key rule's service arm and the misfit rule's "through a list, where a key holds one value" enforce that. As written, `$result.items.id.soker_id` would be accepted while `$result.items.id` stays refused. To satisfy: say whether the suffix follows each source's existing list rule (an array on an `@mutation` list result, refused through a list on a `@service`), or whether this item also opens `$result` lists, and if so for the bare id too.

Ready once the plan says how an `$error` field is known to be a node id and where its key column resolves and is refused (or moves `$error` out), and which list rule the suffix follows.
