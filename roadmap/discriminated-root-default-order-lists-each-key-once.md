---
id: R1258
title: "A discriminated root's default order lists each key once"
status: Backlog
bucket: architecture
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# A discriminated root's default order lists each key once

## Goal

A root over a discriminated table (one base table whose rows several types share, told apart by
a discriminator column) is read in an order that names each of its row key's columns once. Today
the sakila example's `Query.allSubjects`, over `jti_subject` keyed on `(jti_subject_id,
subject_kind)`, is generated ordering by `jti_subject_id, jti_subject_id, subject_kind,
subject_kind`: each participant's key is listed again where the participants share it. The
duplicates sort nothing differently, but they are noise in the generated code and in the SQL a
consumer reads in a log, and they hint that the participants' orders are concatenated where they
should be one order. The fix states the order once, at the root, with a fact document pinning the
keys of a discriminated root's default order.
