---
id: R1211
title: "A tenant-routed service refuses a node id its tenant slot cannot decode before it runs, and an error channel that claims the client error gets it typed"
status: In Review
bucket: testing
priority: 2
theme: runtime-connection
depends-on: []
created: 2026-11-26
last-updated: 2026-12-01
---

# A tenant-routed service refuses a node id its tenant slot cannot decode before it runs, and an error channel that claims the client error gets it typed

## Goal

A tenant-routed root `@service` refuses a node id it cannot read its tenant from with the malformed-id client error. That is the error the argument's own decode raises, and it comes before the service runs, before any tenant connection is opened, and before the field's answer to a call naming no tenant. A payload whose error union claims graphitron's client exception receives the refusal as a typed error. A *tenant-routed* field runs on the connection of the tenant its arguments name. Its *tenant slot* is one value that tenant is read from, here one key column of a node id, the opaque encoded `id` a client holds. The strict decode has shipped (`fix(R876)`, 2602e4e), but one execution case pins it. This item pins the rest of the contract end to end, including the shape the sis port hit on 10.0.0-RC58, where the field answered null beside an error its channel did not match.

The claimed shape, as `multitenant.graphqls` will spell it:

```graphql
type RateFilmsClaimedPayload {
    ranOn: String
    films: [Film!]
    errors: [FilmWriteClaimedError]   # FilmWriteDbError | FilmWriteClientError (GENERIC on GraphitronClientException)
}

mutation {
  rateFilmsClaimed(in: [{film: "abc!!"}]) {
    errors { __typename ... on FilmWriteClientError { path message } }
  }
}
```

It answers one `FilmWriteClientError` with path `["rateFilmsClaimed"]` and message `Invalid node id "abc!!" for this argument: not a valid Film id`, with no top-level error and no tenant database opened.

## Where it stands

- `FrameConnections.slotRead` reads a node-id slot as `id -> id instanceof String s ? NodeIdEncoder.decode<Type>OrThrow(s).value<n>() : null`. `decode<Type>OrThrow` is generated per node by `NodeIdEncoderClassGenerator.buildPerTypeDecodeOrThrow` and throws `NodeIdDecodeFailure`'s client error. A value that is no id at all, absent or not a string, still names no tenant.
- `FrameEmitter.root` builds the routed key (`FrameEmitter.routedKey`) inside the frame method's `try`, so the throw reaches `failure`. It does so before the tenant fold's no-tenant arm and before any connection is acquired.
- `NodeIdStrictDecodeTest` pins the generated method's messages: malformed, a key value that is not a value of its column, wrong arity, and an id of another type.
- `TenantDivinedRoutingExecutionTest.service_malformedIdAtItsTenantSlot_isTheDecodeFailure_notATenantNamedByNothing` pins one malformed `FilmActor` id at `rateFilmActors`.
- A `GENERIC` handler on the generated `GraphitronClientException` claiming a routing error is pinned only for a DML payload (`dmlPayload_aGenericHandlerOnTheGeneratedClientException_claimsTheTenantRefusal`, over `retitleFilmsClaimed`). No `@service` field has such a channel.

## Implementation

Shipped at `60d161f`, fixture and tests only. No generator change was needed: every case passed on trunk as it stood.

- `multitenant.graphqls` carries `RateFilmsClaimedPayload` and `Mutation.rateFilmsClaimed`, a `@service` on `FilmRatingService.rateFilmsChecked` with `argMapping: "ratings: in"`. `RateFilmsCheckedPayload` binds to the new payload type, so no service method was added.
- `service_malformedIdAtItsTenantSlot_isTheDecodeFailure_notATenantNamedByNothing` is deleted. `service_undecodableIdAfterAGoodOne_isTheDecodeFailure_beforeAnyConnectionOrAgreement` pins its order and no-tenant-opened assertions, with the exact message and path. `NodeIdStrictDecodeTest` pins the `FilmActor` decode message. The decode throws before `value<n>()` picks a key column, so the composite slot adds nothing on this path.

No user documentation changes. `docs/manual/how-to/tenant-scoping.adoc` already promises that an id whose tenant slot does not decode "on an argument gets the malformed-id client error, since the slot is part of the id". This item pins that promise for a routed service.

## Tests

**Execution tier**, in `TenantDivinedRoutingExecutionTest`. Each case asserts the exact message, the error's path, and that neither tenant database was opened:

- `service_undecodableIdAfterAGoodOne_isTheDecodeFailure_beforeAnyConnectionOrAgreement`: `rateFilms` with tenant 1's `Film` id followed by `"abc!!"` answers the one top-level error `Invalid node id "abc!!" for this argument: not a valid Film id` at `["rateFilms"]`, not `Tenant bindings disagree`, and the field is null.
- `service_undecodableIdOnTheListAnswerArm_isTheError_notTheEmptyAnswerOfNoTenant`: `rateFilmsAsRecords` with `"abc!!"` answers the same error at `["rateFilmsAsRecords"]`, and the data field is null, not `[]`.
- `service_aGenericHandlerOnTheGeneratedClientException_claimsTheUndecodableTenantSlot`: `rateFilmsClaimed` with `"abc!!"` answers one `FilmWriteClientError` with that message and path `["rateFilmsClaimed"]`, no top-level error, and `ranOn` and `films` null. This is the sis shape.
- `service_aGenericHandlerOnTheGeneratedClientException_claimsTheTenantRefusal`: `rateFilmsClaimed` with tenant 2's `Film` id under a request permitted tenant 1 only answers `Tenant '2' is not permitted for this request.` as a `FilmWriteClientError`. The refusal throws at connection acquisition, not at the slot read, so this case pins the second throw site inside the frame's `try` reaching the same channel.

These cases pin the frame's evaluation order through a GraphQL request. A unit-tier case for the emitted frame's routed arms, which `docs/architecture/how-to/testing.adoc` § "Unit tier" asks for, is R1226. `FrameEmitterTest` has no `Connection.Routed` case today, and adding one needs a stub of the owned-connections class, more than this item carries.

## Other solutions we've considered

Reading the slot's node type from the exact node-id row it rests on, rather than `ConnectionQuery.read`'s `min(node_type_name)` by coordinate and key position, is R1223. Only the NODE_ID_KEY slot stores that row today. An AUTHORED slot past a node id (`$tenant: pick.film.film_id`) gets its node type from the same lookup. So a join through the NODE_ID_KEY subtype alone would drop it, and the honest fix is a model change bigger than this item.

Execution cases for an id of another type and for a bad optional `alsoFilm` beside a good `film` are left out. Both run the same `decode<Type>OrThrow` call as the cases above, and `NodeIdStrictDecodeTest` pins their messages. The cases kept pin what a request adds over those messages: evaluation order against the service, the connection and the no-tenant arm, and what the error channel does with the result.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01FY5Uvt5pCZQFcJ3Q19hj7J, 2026-12-01)

**Question 1 fails: the goal is already met on trunk, so the plan describes code that no longer exists.** R876's `fix(R876): a malformed node id at a service's tenant slot is the decode failure, not a call naming no tenant` (2602e4e) landed the same day this item went to Spec, and `refactor(R876)` (3337ded) then moved the read. The tenant slot read is now `FrameConnections.slotRead`, not `ServiceEmission.slotRead`, and it emits `id -> id instanceof String s ? NodeIdEncoder.decode<Type>OrThrow(s).value<n>() : null`. `decode<Type>OrThrow` is a strict per-node method on the generated encoder (`NodeIdEncoderClassGenerator.buildPerTypeDecodeOrThrow`) that throws `NodeIdDecodeFailure`'s client error. `ConnectionQuery.Node` already carries only the type name. `NodeIdStrictDecodeTest` pins the malformed, key-value-not-of-the-column, over-arity and other-type messages, and `TenantDivinedRoutingExecutionTest.service_malformedIdAtItsTenantSlot_isTheDecodeFailure_notATenantNamedByNothing` pins a `rateFilmActors` malformed id answering `not a valid FilmActor id` with no tenant database opened. The `## Cause` and `## Implementation` sections, including the per-field helper and its naming scheme, would have an implementer rebuild what R876 already built in a different shape.

What would satisfy it: decide, as the author, what this item still owns. One option is Discarded as delivered by R876. The other is a re-scope to the residue, restated against `FrameConnections.slotRead` and `decode<Type>OrThrow`. The residue I found on trunk:
- `ConnectionQuery.read` still finds the slot's node type with `min(n.NODE_TYPE_NAME)` by coordinate and position, not from the slot's exact row. That is the "stops relying on a routed slot never being polymorphic" point in the current Implementation.
- These execution-tier cases from `## Tests` are not pinned: an id of another type at a service's slot; a good id followed by a bad one, with the service not running; the `EMPTY` arm (`rateFilmsAsRecords`) answering the error rather than an empty list; and the sis shape, a service whose payload error union claims `GraphitronClientException` through a `GENERIC` handler. Today only the DML payload has the `GENERIC` case (`dmlPayload_aGenericHandlerOnTheGeneratedClientException_claimsTheTenantRefusal`).

If you re-scope, the goal paragraph has to change too. A consumer on trunk no longer sees the `NullPointerException`, so the consumer-visible change shrinks to "the sis shape is pinned", plus a store read that no longer leans on an invariant.

> **Author response (session_01FY5Uvt5pCZQFcJ3Q19hj7J, 2026-12-01):** Re-scoped to the residue on the user's direction; this session is now the plan's author, so the next `Spec → Ready` pass needs a different session. The goal now states the contract left to pin, and the Cause and per-field helper sections are gone; `## Where it stands` records what R876 shipped. Of the two residues: the execution cases stay, trimmed to the four that test evaluation order and the error channel, with `rateFilmsClaimed` reusing `rateFilmsChecked`'s method. The `ConnectionQuery` exact-row read moved to R1223: an AUTHORED slot past a node id also takes its node type from the `min()` lookup and names no node-id row, so the join this finding suggested would have silently broken that arm.

**Question 2** I did not judge separately. Against the tree the plan has nothing left to fit, and a re-scoped plan gets a fresh look.
