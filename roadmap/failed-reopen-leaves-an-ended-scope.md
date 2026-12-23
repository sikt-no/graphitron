---
id: R1297
title: "When the read transaction after an early commit cannot open, later mutation fields keep their connections"
status: Backlog
bucket: bug
priority: 6
theme: runtime-connection
depends-on: []
created: 2026-12-23
last-updated: 2026-12-23
---

# When the read transaction after an early commit cannot open, later mutation fields keep their connections

## Goal

When a mutation field's write has committed and the transaction its reads were to run in cannot be opened, the field fails with its write standing, and the mutation fields after it in the same request still run on their connections. Today they are refused: "Key '...' was left with an open transaction by an earlier mutation field in this operation; its connection is never reused", which is not what happened. In a field that wrote on several tenants' connections, the ones whose transaction was never tried are refused with the one that failed.

Read from the code on 2026-12-23 while R1167 was reworked, not reproduced. It takes a driver or a connection that fails between the commit and the next `setAutoCommit(false)`, so it is unlikely to be met often.

## What happens

`OwnedConnections.commitWrite` (`MutationFieldScopeEmitter.commitWrite`) ends every scope the field holds and then, where the write committed, opens a fresh one on each connection through the provider's `open()`. The rolled-back branch of the same method sets each ended scope to `null`, so settle has nothing left to end on it; the committed branch only overwrites it once the new one is open. If `open()` throws, that opening and every one after it still hold the scope the commit ended. `endField` then ends them again at settle, the provider's `requireInnermost` refuses with an `IllegalStateException`, and the key joins `brokenKeys`, which `entryFor` refuses for the rest of the operation.

The field's own answer is right already: it is marked committed before the first `open()`, so `ErrorRouter.claim` declines the failure and it is redacted at the field's path.

## Plan sketch

Set every ended scope to `null` before opening the first new one, as the rolled-back branch does. The case belongs in `OutboxFailureSettleTest`, whose recording connections can refuse a commit by label and would need to refuse an open the same way.
