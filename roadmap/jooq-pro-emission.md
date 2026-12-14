---
id: R1268
title: "The generator emits, builds and tests jOOQ Pro features alongside community"
status: Backlog
bucket: architecture
priority: 3
theme: codegen-correctness
depends-on: []
created: 2026-12-14
last-updated: 2026-12-14
---

# The generator emits, builds and tests jOOQ Pro features alongside community

## Goal

Graphitron emits code that uses jOOQ Pro (the commercial edition) where Pro offers a better answer, and the generator's own build compiles and executes that code, while a consumer on community jOOQ keeps getting code that compiles and runs against the open-source edition. Today the generator compiles and tests only against open-source `org.jooq`, so any emission that needs a Pro-only DSL method cannot be built or tested here, and the generator is held to what community offers. Sikt's subgraphs run on jOOQ Pro, some on Oracle, and every PostgreSQL database they use is version 17 or later; the generator must not be limited by the community edition, but must keep supporting it.

## Context

- **First consumer: bulk writes through `MERGE ... RETURNING`.** A bulk INSERT (and later UPDATE and DELETE) that answers with the rows it wrote needs each returned row tied to its input. `INSERT ... VALUES ... RETURNING` relies on the order the database hands rows back in, which SQL does not promise. On PostgreSQL 17 or later, `MERGE ... USING (VALUES (0, ...), (1, ...)) ... RETURNING` can return a source column, so the input ordinal comes back with each row and the mapping is guaranteed. Open-source jOOQ 3.20.11 and 3.21.10 expose no `.returning()` on any `Merge*` step (jOOQ uses MERGE RETURNING only internally, in `UpdatableRecordImpl` for `record.merge()`); whether Pro exposes it in the DSL is unverified, because Pro sources are not on Maven Central. Oracle supports `RETURNING` on MERGE from 23ai only, as PL/SQL `RETURNING ... INTO`; whether it can return a source column is unverified.
- **Why jOOQ batch is not the answer.** `batchInsert` / `batchStore` (`BatchCRUD`) switch off every returning setting ("We can't return generated keys from batches (yet)", jOOQ #3327, #11509, #14573); `BatchedConnection` refuses result queries; jOOQ's own `DAOImpl.insert(Collection)` falls back to one `record.insert()` per record when it needs rows back. Unchanged in 3.21.10.
- **Groundwork already agreed.** R427 records the build mechanics settled with jOOQ's author: the commercial repository (`https://repo.jooq.org/repo`) may be declared openly with a comment that a license is required; credentials come out of band (a `settings.xml` server reading a system property or environment variable), never committed; the reactor is modularized by licensed usage so everything builds license-free and only the licensed leaf needs credentials. Where the CI secret lives (this repo's CI or Sikt's internal GitLab) is a provisioning decision. The maven plugin already accepts `org.jooq.pro` coordinates (`GenerateMojoTest`, `DependencyVersionDecodeTest`).
- **Local database.** The web sandbox's native PostgreSQL is 16.15; Testcontainers uses `postgres:18`. Execution tests for PostgreSQL 17 features need the sandbox upgraded or gated.

## Open questions

1. How the generator learns the consumer's edition (the resolved `org.jooq` vs `org.jooq.pro` artifact the plugin already decodes, or configuration), and whether the edition is a store fact that emitters read.
2. How Pro-only emission is compiled and executed in this repo: a licensed leaf module per the R427 shape, run where the license secret is provisioned, with community emission still pinned in the license-free modules.
3. Whether a Pro-only emission always has a community fallback (here: `INSERT ... VALUES ... RETURNING` with `DSL.defaultValue` gap cells), and how the two are kept behaviourally equivalent under test.
