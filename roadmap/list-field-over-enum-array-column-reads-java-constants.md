---
id: R1292
title: "A list field over a database enum array column answers the values the database stores"
status: Backlog
bucket: bug
depends-on: []
created: 2026-12-22
last-updated: 2026-12-22
---

# A list field over a database enum array column answers the values the database stores

## Goal

A list field of `String` or `ID` over a column holding an array of a database enum type, `[String]`
over `mpaa_rating[]`, answers each element as the value the database stores (`NC-17`), the way a
single `String` or `ID` field over a database enum column does. Today it answers the names of the
Java constants jOOQ generated for the type (`NC_17`): a wrong answer on a valid schema.

The single-valued case is decided by the store's `graphitron_scalar_enum_literal`, which pairs a text
scalar with the enum class a column's jOOQ type names. An array column's binding is the array class,
and the store holds no element class for it, so the fix starts in the catalog's capture: state an
array column's element class, then let the same pairing reach it and pass each element through
`ColumnValues.literal`.
