---
id: R1219
title: "A captured column's SQL type does not depend on which class initialized the catalog first"
status: Backlog
bucket: bug
theme: classification-model
depends-on: []
created: 2026-11-30
last-updated: 2026-11-30
---

# A captured column's SQL type does not depend on which class initialized the catalog first

## Goal

The SQL type a capture (the step that reads a consumer's jOOQ catalog and SDL into the fact store) records for a column, `sql_column.sql_type`, is a function of the catalog alone, whichever of the catalog's generated classes the JVM happened to initialize first. Today `JooqCatalog.columnFactsOf` reads it from `DataType.getTypeName()`. For a column typed as an array of a generated enum or UDT, jOOQ computes that name once, in `ArrayDataType`'s constructor. In a catalog whose classes form an initialization cycle, that constructor runs mid-initialization: entered through `DefaultCatalog`, the schema is still null and the name is `"mpaa_rating" array`; entered through `Tables`, it is `"public"."mpaa_rating" array`.

## Why it matters

The test population (the fact stores test JVMs share across many fact documents) keeps `sql_` rows per source across graphs, so the row would be whatever the first class to touch the catalog produced. `docs/architecture/explanation/fact-model.adoc`'s shared-source ruling (2026-11-12) holds that what the store holds for a source is a function of that source alone. In tests the value is deterministic today only because two mechanisms agree on the order: the generator's `JooqCatalog`, which enters through `DefaultCatalog`, and `FixtureCatalogFirst` in `graphitron-sakila-db`'s test-jar, which exists to stop the same cycle deadlocking two test classes.

Not urgent: nothing joins on `sql_type` (the language server's hover and the tool server's catalog display it), and no fixture column has the shape. It should land before a fixture gains such a column, though, because the first claim on that column would pin whichever spelling the initialization order produced.

## Plan sketch

Read the name in a form computed after initialization. `ArrayDataType` already recomputes it lazily in `getTypeName(Configuration)`, so reading through a configuration, or composing it from the element type, gives the qualified name in either order. Pin it with a column of that shape captured after each entry order, each in a class loader of its own, as `FixtureCatalogFirstTest` reads the catalogs.

Found while fixing the CI stall that R1131's step 29 records.
