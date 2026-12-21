---
id: R1290
title: "Faults in the outbox block are reported at the configuration under both begin-field settings"
status: Backlog
bucket: feature
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-21
last-updated: 2026-12-21
---

# Faults in the outbox block are reported at the configuration under both begin-field settings

## Goal

A fault in the build's `<outbox>` block (no target, a target that does not resolve, a refused payload entry, a common payload without the execution keys) is reported once, at the configuration element it is in, whatever `<begin><fields>` says. Today, under `WITH_OUTBOX`, these faults are reported at every `@outbox` they affect; under `EVERY_MUTATION` they are reported at the configuration element and also at every `@outbox`, so one mistake draws a finding per field, and the execution-key test and the payload-entry test are each spelled in two rules. When this lands, the `@outbox` arms for faults of the block are deleted, the configuration arms run under both values, and an author fixes a block fault where it is written. It also dissolves four of the six places that compare the stored `<fields>` value to `'EVERY_MUTATION'` today, each restating that `NULL` or any other value means `WITH_OUTBOX`: the four arms of `outbox/graphitron_outbox_configuration_defect_rule.sql`. The two left are the decision itself, in `graphitron_outbox_context_rule.sql`, and the generator-fault guard in `Outboxes`. This changes the documented rule that these defects are "reported at every `@outbox`" (`mojo-configuration.adoc` § Transactional outbox and the `OUTBOX_NO_TARGET`, `OUTBOX_TARGET_INVALID` and `OUTBOX_PAYLOAD_INVALID` guidance), so it is Alf's and Filip's to decide. Raised by `principles-architect` at R1129's handover (its follow-up 5).
