---
id: R466
title: "Upgrade jOOQ 3.20.11 -> 3.21.10"
status: Backlog
bucket: tech-debt
priority: 4
theme: classification-model
depends-on: []
created: 2026-07-10
last-updated: 2026-12-26
---

# Upgrade jOOQ 3.20.11 -> 3.21.10

The goal is to build and test Graphitron on the jOOQ 3.21 line, by raising `version.org.jooq` in the root `pom.xml` from 3.20.11 to 3.21.10. Consumers may stay on 3.20: the minimum the generator accepts does not move.

An earlier dry run with 3.21.6 needed no code change. With 3.21.10 two things surface.

- **The dev executor stops writing JSON.** jOOQ 3.21 deprecates `org.jooq.tools.json` for removal, and the generated `GraphitronDevExecutor` used its `JSONValue` to return a query's result as a string. The JSON is only for the MCP `execute` tool, so the executor returns the result map and `graphitron-mcp` writes it, with the mapper the MCP SDK already brings. `DevQueryExecutor` copies the values to JDK ones first, since a custom scalar may leave a consumer's own object in the map and its classloader closes with the call. A compiled executor that still returns a string is refused as stale before a connection is opened.
- **A transaction provider is asked for its properties.** jOOQ 3.21 adds read-only and isolation properties to a transaction. The interface gives them a default, which the proxies in `GraphitronTransactionProviderGeneratorTest` did not pass on; they do now.

Not covered here: the generated `GraphitronTransactionProvider` does not read the properties a transaction asks for, so a read-only or serializable request made through it has no effect.

Switching jOOQ versions leaves stale generated sources under `graphitron-sakila-db/target/generated-sources/jooq/`; run `mvn clean` before rebuilding across the change.

## Retired vocabulary

- `JSONValue`
