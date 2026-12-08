---
id: R1241
title: "A field marker on a type the accepting entity reaches"
status: Backlog
bucket: feature
theme: service
depends-on: []
created: 2026-12-08
last-updated: 2026-12-08
---

# A field marker on a type the accepting entity reaches

## Goal

An author can put `@requiresVoucher` on a field of a type the accepting entity reaches through its fields, `Sak.detaljer -> SakDetaljer.hendelser` say, and that field is read with the voucher the entity's representation carried, while the fields between are read under the caller's own access. Today a field marker sits on a field of the accepting type itself, and one on a reached type is refused as `VOUCHER_GUARD_WITHOUT_ACCEPT`. R1207 planned this and scoped it out (Alf, 2026-12-07): it needs the voucher's reach from the accepting type, which R876's node on minting the federation-only applications after the occurrences would let dissolve into the occurrences rather than a stepped closure of its own, `@requires` minted on the entity field it is reached through, and the voucher handed through the intermediate fetchers, the generated tenant `handDown` among them.
