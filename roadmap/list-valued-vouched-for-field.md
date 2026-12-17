---
id: R1277
title: "A vouched-for field may carry a list, one row per element"
status: Backlog
bucket: feature
theme: service
depends-on: [vouched-for-shape-per-accepting-type]
created: 2026-12-17
last-updated: 2026-12-17
---

# A vouched-for field may carry a list, one row per element

## Goal

A vouched-for field may carry a list of values, so one voucher can vouch for an entity together with several values it has many of: an applicant with the organisations allowed to see it. The issuing subgraph signs the list in the voucher; the accepting subgraph flattens it into one vouched-for row per element, the other fields repeated on each, so `(sokerId 5, organisasjoner [A, B])` admits the rows `(5, A)` and `(5, B)`, exactly what two single-value vouchers would have admitted. The connection source and the row-level security (RLS) policies see nothing new: a set of scalar rows, tested by membership, `(soker_id, organisasjonskode) IN set`. Today such a field is refused on both markers (`VOUCHER_VOUCHED_FOR_NOT_A_COLUMN`). Origin: [issue 602](https://github.com/sikt-no/graphitron/issues/602), the applicant voucher R1275 alone leaves refused.

## Before taking this up

Confirm the need on the issue first. A voucher is issued only when the issuing subgraph has decided the caller may see the entity, so `sokerId` alone already carries that grant; the list matters only where the accepting side must also narrow rows by organisation (staff seeing only their own organisation's sessions). If the reporter's case is the first kind, this item is not needed for it.

## Why it comes after R1275

R1275 (one vouched set per accepting type) does not need lists, and this item does not strictly need R1275: under today's single shape a list could flatten into the one `VouchedFor` row type. The reporter's case needs both, since the applicant's shape differs from the case's. Both rewrite the same admission site, the per-type `admit<Type>Voucher` the dispatch emits, which builds the row from a verified voucher; built first, this item's flattening would be reworked by R1275's per-type rows. So it depends on R1275 for sequencing, and builds on its `Vouched<Type>.Row`.

## What has to change

Each is a rule as the code stands, not a principle; each is work.

* *The token.* A voucher section's value is tagged string, boolean, integer or float (`VoucherRuntime`, `readSection`); a list needs a tag of its own, with its own bound on length beside `MAX_TOKEN` and `MAX_NUMBER_TEXT`. A new tag is a new token version, so the issuing and accepting subgraphs deploy together, a voucher living its `ttl` being the window a split deploy fails in. Today's decoder refuses an unknown tag before reading any value, which keeps a forged token's cost bounded; the list tag must keep that.
* *The issuing side.* `@issue` reads each vouched-for value off its own row as one column. A list field is read some other way: a `@reference` to a table with a row per element, or an array column. Which forms are allowed is the Spec's to decide.
* *The accepting side.* Today a vouched-for field reads a column of the accepting type's own table, which types its value for coercion and lets it filter where it is a key field. A list field on an applicant has no column on `soker`; its elements need a type from elsewhere, such as the column at the end of a reference. A list field is never a key field.
* *Flattening.* One row per element, the scalar fields repeated. At most one list field per voucher, refused otherwise, since two would multiply into a cross product. An empty list admits no row; whether the voucher then counts as missing or as an empty grant is the Spec's to say.
* *The cap.* `VouchedValueLimit` counts distinct rows, so an applicant with fifty organisations takes fifty of the thousand. The docs say so, since a page of applicants can reach the cap far sooner than a page of results.

## Docs

`docs/manual/reference/directives/issue.adoc` and `accept.adoc` (the `vouchesFor` rows and the `VOUCHER_VOUCHED_FOR_NOT_A_COLUMN` rule), and `docs/manual/how-to/voucher-handover.adoc`, which gains an example whose policy tests a pair.
