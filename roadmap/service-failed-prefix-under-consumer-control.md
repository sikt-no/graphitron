---
id: R1247
title: "The prefix on an unclaimed failure of a transactionControl: SERVICE field is under the consumer's control"
status: Backlog
bucket: feature
priority: 4
theme: error-channel
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# The prefix on an unclaimed failure of a transactionControl: SERVICE field is under the consumer's control

## Goal

A consumer decides what a client reads when a `transactionControl: SERVICE` mutation fails with an exception no `@error` channel claims: the fixed English sentence `ErrorRouter.redact` prepends today, after `FetcherErrorResponse.unmatchedMessage` has answered, can be turned off or replaced, so a consumer's configured message reaches the client as written. Origin: [issue 596](https://github.com/sikt-no/graphitron/issues/596).
