---
id: R1282
title: "The voucher dispatch test reads its audit appender without the appender lock"
status: Backlog
bucket: architecture
priority: 4
theme: testing
depends-on: []
created: 2026-12-18
last-updated: 2026-12-18
---

# The voucher dispatch test reads its audit appender without the appender lock

## Goal

`VoucherFieldDispatchTest` passes reliably under the parallel test run. Today `auditLines()` (`graphitron/src/test/java/no/sikt/graphitron/rewrite/generated/VoucherFieldDispatchTest.java`) streams logback's `ListAppender.list`, a plain `ArrayList`, while tests running beside it log to the same `no.sikt.graphitron.voucher.audit` logger; logback appends under the appender's own lock, so the unlocked read throws `ConcurrentModificationException` now and then (seen 2026-12-18 in `aParentWithAValidVoucherLoadsTheMarkedFieldOnTheVouchedKey` during a full reactor build, gone on a resumed run). Copying the list under `synchronized (audit)` before filtering is the likely fix; whether the audit lines of neighbouring tests can also leak into this one's assertions (they filter on `scope`, which may or may not be unique) is to be checked.
