---
id: R1244
title: "An occurrence is kept per path, not per field"
status: Backlog
bucket: architecture
theme: model-cleanup
depends-on: []
created: 2026-12-08
last-updated: 2026-12-08
---

# An occurrence is kept per path, not per field

## Goal

A producer's occurrence is kept per path through the schema rather than per field, so two paths reaching one field can differ in what they inherit: under vouchers, a field reached inside a vouched subtree reads on the vouched key while the same field reached from a root reads on the request's own connection, which the per-field occurrence states today only by reading the key handed down at run time. The occurrence-routes rules, `graphitron_occurrence_connection` among them, say "an occurrence being kept per field rather than per path"; this item makes the path the grain where a decision differs by path.
