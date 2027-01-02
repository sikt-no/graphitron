---
id: R1312
title: "A field of a nested type is routed by the tenant of its parent row"
status: Backlog
bucket: feature
theme: runtime-connection
depends-on: []
created: 2027-01-02
last-updated: 2027-01-02
---

# A field of a nested type is routed by the tenant of its parent row

A field declared on a type with no `@table` of its own, nested under a type over a global table, is
routed by the tenant of the row it is read from, where its foreign key lands on the tenant column.
Today such a field is refused at build as `TENANT_FAN_OUT_NESTED_UNSUPPORTED`, and an author must
move the field to a type with its own `@table` or read the rows through an argument naming the
tenant.

## Where it stands

The refusal is a stored defect (Alf, 2026-11-15), raised by
`graphitron_occurrence_route_entry_defect_rule.sql` and pinned by the fact document
`defects/tenant-fan-out-nested`: `FilmEndorsement.about` is a nested `EndorsementAbout`, whose
`film` is read by `endorsed_film`, a key landing on the tenant column `film_id`.

The same field on a type with its own `@table` is loaded: R1228's node "A child routed by a column
on its parent row is loaded" is done (2027-01-02), the store's load taking the parent's row in its
`PARENT_ROW` slot. That node names this shape as not covered, and no node of R1228 owns it. It does
not hold the walk: the refusal is the store's.

## What is missing

The defect's text says it: routing the field by its parent row's tenant needs to know, for each
place the nested type is reached, which row that is, and the store does not state the start of a
nested type's field per occurrence for routing yet.

## For Spec

* Whether the row is stated per occurrence of the nested type, as the absence model states a
  nested occurrence's columns, or the field is refused where the type is reached from two tables.
* Whether a nested type reached under a tenant row and under a global row is one case or two.
* The refusal's fact document becomes a scenario, and `TENANT_FAN_OUT_NESTED_UNSUPPORTED` retires
  or narrows; either is a line in the changelog.
