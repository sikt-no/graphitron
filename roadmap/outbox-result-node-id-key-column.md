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
