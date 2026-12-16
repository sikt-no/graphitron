---
id: R1275
title: "Accepting types in one graph may vouch for differently shaped values"
status: Backlog
bucket: feature
theme: service
depends-on: []
created: 2026-12-16
last-updated: 2026-12-16
---

# Accepting types in one graph may vouch for differently shaped values

## Goal

Two `@accept` fields in one accepting subgraph may vouch for differently shaped values: a different set of vouched-for field names, or the same names over different column types. Today every `@accept` in a graph must vouch for one shape (`VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS`), because the generated `ConnectionKey` (the record the consumer's `ConnectionSource` is asked to lease a connection for) has one `VouchedFor` component set, and the vouched set it carries is type-blind. When this lands, each shape gets its own vouched set, so an accepting type's RLS policies see only the values vouched for that type, under names it chose; two accepting types with different shapes build side by side; and a request presenting vouchers of both shapes is read under one set per shape, each capped on its own, as two aliased `_entities` fields already are. Origin: [issue 602](https://github.com/sikt-no/graphitron/issues/602).

## Motivating case

The issue's event-log subgraph accepts a voucher on a case (`Sak`) vouching for `sokerId opptakKode organisasjonskode opptakEier`, and its policies decide access from those four values. It now wants data that belongs to the applicant rather than to one case (the applicant's activity sessions, later the applicant's own event log), on a field of the applicant type vouched by the subgraph that owns applicants. An applicant has no single admission, organisation or admission owner, so its voucher would vouch for `sokerId` plus the organisations allowed to see the applicant. That second `@accept` is refused today. The workaround exposes the applicant's data on every case (`Sak.sokersesjoner`), repeating the same answer on each of the applicant's cases.

## Questions for Spec

* What the key is keyed by: one `ConnectionKey` component per distinct shape, or per accepting type. Per shape keeps today's sharing of values across types that agree on names ("`eierId` names one owner on every accepting type"); per type makes the set carry the type that admitted it, which the manual's "The set is type-blind" paragraph says it does not.
* What the consumer's `ConnectionSource.acquire` sees: a key with several optional vouched sets, or a sealed key per shape. Either way the change is to the connection contract R1119 settled (`ConnectionKey`, its factories and compact constructor), so the Spec names that contract's passages it amends.
* How it relates to R1243, which stores the vouched-for order once at graph grain: with more than one shape that grain becomes the shape, so the two items should be sequenced or one should absorb the other.
* Where the cap applies: per shape per `_entities` field, as the issue asks, and what `withVouchedValueLimit` is asked with.
* Reference and manual pages that change: `docs/manual/reference/directives/accept.adoc` (the refusal goes or narrows) and `docs/manual/how-to/voucher-handover.adoc` ("The set is type-blind").

## Other solutions we've considered

From the issue:

* Reuse the case shape for the applicant with only `sokerId` filled: not possible, since each vouched-for field must read a column of the accepting type's own table.
* Carry the applicant id in the token instead of a voucher: covers the applicant's own access but not staff access, which must follow the owning subgraph's decision.
