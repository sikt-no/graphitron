---
id: R1225
title: "An @accept whose vouchers decode onto a node id key is refused in the store"
status: Backlog
bucket: bug
priority: 3
theme: diagnostics
depends-on: []
created: 2026-12-01
last-updated: 2026-12-01
---

# An @accept whose vouchers decode onto a node id key is refused in the store

## Goal

An `@accept` whose vouchers decode onto a key over the node's own `id` is reported as a defect at the `@accept`, rather than reaching generate and stopping at an `IllegalStateException` from `EntityKeyQuery.keySources` ("accepts vouchers decoding onto key #n, whose field 'id' reads no column"). The case is an `@accept` that leaves `key:` out on a `@node` type whose one authored resolvable key is `@key(fields: "id")`, with the `id` carrying no `@field`: that key binds `NODE_ID`, so it binds in full, but it has no column for a voucher's lookup section to fill. `graphitron_accept_key_rule` pairs the `@accept` with that key, and none of the `VOUCHER_ACCEPT_*` arms of `graphitron_entity_key_accept_entry_defect_rule` looks at how the key binds. `VOUCHER_ACCEPT_KEY_UNKNOWN` covers only a `key:` the author wrote, so this needs a code of its own. The ruling in `docs/architecture/explanation/defects-as-facts.adoc` places it in the store either way: what the generator cannot emit is a stored defect, never a throw at generate time.

The question for Alf and Filip that decides the code's shape: may a voucher decode onto a node id key at all? If not, the defect is a refusal. If it may but the generator cannot emit it yet, it is an `UNSUPPORTED` deferral, and the item that teaches the voucher to decode a node id lifts it.
