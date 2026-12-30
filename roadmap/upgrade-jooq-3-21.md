---
id: R466
title: "Upgrade jOOQ 3.20.11 -> 3.21.10"
status: In Review
bucket: tech-debt
priority: 4
theme: classification-model
depends-on: []
created: 2026-07-10
last-updated: 2026-12-30
---

# Upgrade jOOQ 3.20.11 -> 3.21.10

## Goal

Graphitron builds and tests on jOOQ 3.21.10, and a consumer who raises their own jOOQ to 3.21 gets generated code that compiles without a deprecation warning from the upgrade, also under `-Werror`. A consumer may stay on 3.20: the oldest jOOQ the generator accepts does not change. The MCP `execute` tool, which runs a GraphQL query against the generated resolvers during development, keeps answering with the same data.

Two things a consumer notices without raising their own jOOQ:

- A build on jOOQ 3.20 starts getting the `jooq-version-lag` warning, since it is then a minor line behind Graphitron. That is the warning's purpose (`docs/dependencies.adoc`, "Staying current"), and it can be silenced by rule id.
- A pom that pins `org.jooq:jooq` 3.20.11 among the Graphitron plugin's own dependencies is refused, because the plugin runs only on the jOOQ it was compiled against. The refusal (`PluginRealm.refusal`) names the pin and the remedy. The changelog entry says so.

## What 3.21 changes for us

- `org.jooq.tools.json` is deprecated for removal, with no replacement in jOOQ. The generated `GraphitronDevExecutor`, the class the `execute` tool runs a query through, calls its `JSONValue` to return the result as a JSON string. Our build fails on the warning, as would a consumer's with `-Werror`. Suppressing a deprecation for removal is not a solution (Alf, 2026-12-26).
- A transaction can carry read-only and isolation properties, and jOOQ asks the transaction provider for its own through `TransactionProvider.properties()`. The interface has a default. The proxies in `GraphitronTransactionProviderGeneratorTest` answer `null` instead, and two tests fail.

An earlier dry run with 3.21.6 found neither.

## Implementation

Shipped at `88063dc431`.

**The version.** `version.org.jooq` in the root `pom.xml`, and the version named in `CLAUDE.md`.

**JSON is written where it is needed.** Only the MCP answer needs JSON, and that is not jOOQ's business. So:

- `GraphitronDevExecutorGenerator`: the generated `execute` returns `ExecutionResult.toSpecification()` as it is, a `Map<String, Object>`. Its signature stays JDK types only.
- `DevQueryExecutor` in `graphitron-mcp` copies the map to plain JDK values before the call returns. A custom scalar may leave an object of the consumer's own class in the result, and the classloader that class came from closes with the call. Maps, lists and arrays are copied through; strings, booleans and the JDK's numbers are kept; another number becomes a `BigDecimal` of its `toString()`, or that text where it is not a number; anything else becomes its `toString()`. NaN and the infinities become `null`, as `JSONValue` wrote them. A map's keys become strings, and order and null values are kept.
- `DevQueryExecutor` looks the method up by its return type too. A compiled executor from before the upgrade returns a string, and gets the existing "likely stale" refusal before a connection is opened.
- `ExecuteTool` uses the map as the structured answer and writes the text with `McpJsonDefaults.getMapper()`, the mapper the MCP SDK already brings. No dependency is added, and the parse of its own text back into a map goes away. Should the mapper fail, the tool answers with an error result naming the cause.

The text may differ in spelling and not in data: `JSONValue` escaped `/` and the mapper does not.

**The test proxies** pass a default method on with `InvocationHandler.invokeDefault`, before the foreign provider's proxy records the call, so its list of events stays `begin`, body, `commit`.

**Prose that says JSON string:** the javadoc `GraphitronDevExecutorGenerator` emits on the class and on `execute`, and the javadoc of `DevQueryExecutor`, `ExecuteTool` and `DevExecuteExecutionTest`.

Changing jOOQ version leaves stale generated sources under `graphitron-sakila-db/target/generated-sources/jooq/`, so run `mvn clean` first.

## Tests

- `DevQueryExecutorTest`: values of a class only the executor's classloader knows, a number of such a class, a date, NaN and null come back plain; an executor returning a string is refused as stale with no connection opened.
- `ExecuteToolTest`: the text and the structured answer carry the same result. The case for unparseable text goes, since nothing is parsed.
- `DevExecuteExecutionTest`: the executor's map equals what the application's own engine answers, and the class's assertions on the JSON text move to the map.
- `GraphitronDevExecutorGeneratorTest` and its pipeline sibling: the return type.
- The generated sources compiled in `graphitron` with `-Werror` hold the deprecation half of the goal.
- That a consumer may stay on 3.20 has no standing test: after the upgrade nothing in the build compiles against it. The full build was run once from clean on 3.20.11, on 2026-12-30, and every module's tests passed. The version has to be set in the root `pom.xml` for this: with `-Dversion.org.jooq=3.20.11` the plugin's integration projects still read 3.21.10 from the installed poms, and the plugin rightly refuses the mix. A standing check would double the generated code's compilation, and is not proposed.

A trial of this plan on 2026-12-26, on trunk at `b081707`, passed the full build with every module's tests.

## Not in this item

- The generated `GraphitronTransactionProvider` ignores the new transaction properties: R1302.
- `NodeIdEncoder` still suppresses a deprecation for removal, `DataType.convert(Object)`: R267, which also lists the other places.

## Other solutions we've considered

- **jOOQ's own conversion of a `Map` to its `JSON` type**, through `ConverterProvider`. It is public, not deprecated, and wrote the same text for a sample on 3.20.11 and 3.21.10. It would still have generated code borrow jOOQ for something that has nothing to do with a database.
- **A small JSON writer in the generated class**, or a JSON library from the consumer's classpath. The first puts a serializer in every consumer's sources, the second adds a dependency, both for a development tool.

## Retired vocabulary

- `JSONValue`
