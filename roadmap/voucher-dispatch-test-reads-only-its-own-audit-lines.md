---
id: R1291
title: "VoucherDispatchTest reads only its own lines from the shared voucher audit logger"
status: Backlog
bucket: bug
priority: 1
theme: testing
depends-on: []
created: 2026-12-22
last-updated: 2026-12-22
---

# VoucherDispatchTest reads only its own lines from the shared voucher audit logger

## Goal

Trunk CI stops failing on commits that did not cause it: `VoucherDispatchTest` judges only the audit lines its own scenario logged, so it passes whatever other test classes log to the voucher audit logger at the same moment.

## What fails

The voucher audit logger, `no.sikt.graphitron.voucher.audit`, is where generated code records each redeemed or rejected voucher (a signed permission one subgraph hands another). It is one logger per JVM, and `graphitron`'s test classes run four at a time in one JVM.

Of the 92 trunk pushes whose CI run finished between 2026-12-17 09:00 UTC and 2026-12-22, ten failed, and nine of those were this class, roadmap-only commits among them. The runs read in full all show the same thing, an audit line from a scope the test never uses:

```
[the voucher was never read]
Expecting empty but was: ["Voucher redeemed: vouch id ..., scope enrolments"]
```

Three methods take turns failing, the three that assert on the whole log:

* `aVoucherIsReadOnlyAfterItsKeyMatched_aRepresentationWhoseKeyNoColumnTakesAnswersNull`
* `aRepresentationWithNoVoucherOrANullOneAnswersANullEntity_andAsksForNothing`
* `everyRedemptionAndRejectionIsAuditedAtInfoByVouchIdScopeAndOutcome_neverTheTokenOrItsValues`

## Cause

The foreign scopes, `enrolments` and `case-events`, are the ones `VoucherKeyFieldExecutionTest` signs its vouchers for. It redeems real vouchers, so it logs, and it does not take the `@ResourceLock` that `VoucherDispatchTest` and `VoucherFieldDispatchTest` share. `VoucherFieldDispatchTest` is unaffected because its `auditLines()` keeps only lines naming its own scope; `VoucherDispatchTest` reads every line.

R1282 made both classes read the appender under its lock, which stopped a `ConcurrentModificationException`. It did not change which lines are read.

## Plan

`docs/architecture/how-to/testing.adoc`, "State the JVM shares", already has the rule: a test reading a shared logger keeps only the records it can name, and needs no lock for it.

1. `VoucherDispatchTest` filters the events it reads to those naming its own scope, `vgs-resultater`, which no other class in the module's JVM redeems for. The filter belongs in `events()`, since the audit test asserts on events as well as on lines.
2. With both classes filtering, the `@ResourceLock` on the two guards nothing. Remove it, or say why it stays.

Adding the lock to `VoucherKeyFieldExecutionTest` instead would also stop today's failure, but the next class that redeems a voucher would bring it back.

## Tests

The race is made deterministic rather than waited for: a line naming another scope is logged to the audit logger while the test's appender is attached, and the three methods above still pass. Without the filter that same line fails them.
