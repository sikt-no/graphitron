---
id: R467
title: "Upgrade graphql-java to 26.2 and publish a graphitron-bom carrying the versions graphitron is built against"
status: In Progress
bucket: tech-debt
priority: 2
theme: classification-model
depends-on: []
created: 2026-07-10
last-updated: 2026-12-16
---

# Upgrade graphql-java to 26.2 and publish a graphitron-bom carrying the versions graphitron is built against

## Goal

Graphitron is built and tested against the newest graphql-java line its consumers run, and a consumer gets those versions from graphitron itself instead of pinning them by hand. Today graphitron builds against graphql-java 25.0 and federation-graphql-java-support 6.2.0 while FS pins 25.1 and 6.2.1 over it in fs-plattform-parent, and the pins have drifted (RC60 in one place, RC63 in another, RC66 overridden in three subgraphs). When this lands, graphitron builds against graphql-java 26.2, federation-graphql-java-support 7.1.1 and graphql-java-extended-scalars 24.1, and every release, RCs included, publishes `no.sikt:graphitron-bom` with the graphitron artifacts and those three versions. A consumer imports `no.sikt:graphitron-bom:${graphitron.version}` and drops its own graphql pins; upgrading graphitron then upgrades graphql-java with it.

The one behaviour a consumer sees change: a number with more than 100 digits in a request (a document literal or a JSON variable) is refused, where the bound was a thousand. graphql-java added a 100-character limit after 26.0 on numeric literals in its parser, and graphitron's own request bound follows it so both paths agree.

## In Progress plan edit, 2026-12-16 (settles Round 1's notes)

The implementer settles the reviewer's notes before the numeric-bound commit. None changes the design.

- **Finding 2, scope of the 100: (a), transport only.** `RequestNumbers.MAX_DIGITS` moves to 100. The generated bounds (`BoundedCoercing`, `ColumnValues`) stay at a thousand, and so do their pages (`scalarType.adoc`, `custom-scalars.adoc`, `federation.adoc`, tenant scoping). They bound text and coerced values that reach a scalar or a column by any route, variables included where no parser stands in front, and are independent of the transport, as `RequestNumbers`' javadoc already says; tying them to the parser's limit would turn a parser artifact into a generator change. The principles-architect consult leaned the same way and advised against a shared constant across the release-17 runtime and the emitted code. The Goal's bound is read as a bound on numbers written *as numbers* in the request; `http-endpoint.adoc` says so. `ScalarNumberBoundExecutionTest.aLiteralPastTheBoundIsRefusedPromptly` replaces its 1001-digit literal arm with `1e1000`, six characters and a thousand and one digits, so `BoundedCoercing`'s literal arm stays pinned on the engine-direct path where the parser now stands first.
- **Finding 1, characters vs digits: a separate per-token bound.** `RequestNumbers.MAX_TOKEN_CHARACTERS = 100`, checked on each integer and float token's length beside the running total and before the digit rule, with its own message (`A number in the GraphQL document is written with more than 100 characters.`). The digit rule stays shared with the JSON side (`1e100` is five characters and 101 digits). A token within 100 characters has no run longer than that, so the run loop in `literalWithinBounds` is deleted; `withLongRunsCut` cuts at the token bound instead. `OperationGuardTest.tokenIsBoundedByCharactersAndByDigits` pins both of the reviewer's examples, their one-shorter neighbours, and `1e100`.
- **Finding 3:** noted; the parser limit arrived in 26.1.
- **Finding 4:** section 6's "No test expectations change" and "External blocker"'s extended-scalars 24.0 are superseded by the revision; the tests that change are the bound tests named above plus `DocumentNumberBoundsTest` and `RequestNumberBoundsTest`'s thousand-digit cases.
- **The `-Werror` ratchet: moot.** `mvn clean install -Plocal-db` on 26.2 emits no `[classfile]` warning in any module, so remedy A is not applied and the root pom's ratchet comment ("No category is excluded") stands as written.
- **Finding 5, the BOM mechanism and its test.** flatten-maven-plugin with `dependencyManagement` handled as `extended_interpolate` (the module's own entries, interpolated with the effective properties; `interpolate` leaves `${...}` unresolved and `resolve` brings the parent's 265 entries), parent, properties, build and profiles removed, written to `target/.flattened-pom.xml`. `BomContentTest` lives in `graphitron-maven-plugin`, which takes a test-scoped `type=pom` edge on `graphitron-bom` for reactor order and reads the flattened pom through a surefire property. It compares the graphql entries with the jars its own tests run on, and the graphitron entries with the root pom's modules less those that set `maven.deploy.skip`, and asserts nothing else is managed. Not roadmap-tool, whose scoped roadmap-only build must read nothing another module builds.

## Revision, 2026-12-16

Reopened from Ready to Spec. The body below was drafted and dry-run against 26.0 and 7.0.0 in August. This revision moves the target to the newest releases, adds the numeric-literal bound and absorbs the BOM, and records a second dry run plus a consumer trial. Sections 1, 2, 3 and 5 still hold with the new versions; section 4 is in question (see "The `-Werror` ratchet" below).

### Versions

`graphql-java` 26.2, `federation-graphql-java-support` 7.1.1 (it declares `graphql-java` 26.0 at compile scope, and 7.x requires the 26 line), `graphql-java-extended-scalars` 24.1 (a release after the 24.0 the August body calls newest). Checked against Maven Central metadata on 2026-12-16.

### Dry run on 26.2 / 7.1.1 / 24.1

On trunk as of 2026-12-16 with the three bumps and the two source fixes of sections 2 and 3 (nothing else), `mvn install` compiles every module, emitted sources at release 17 included, and every module's tests pass except four in `graphitron-sakila-example`, all from the numeric-literal limit below: `OperationGuardTest.documentAtTheBoundsResolves` (`ParseCancelledTooManyNumericLiteralCharacters`), `ScalarNumberBoundExecutionTest.aLiteralPastTheBoundIsRefusedPromptly`, and `RequestNumberBoundsTest.documentBoundIsAThousandDigits` and `numericTextInADocumentLiteralMatchesNothing`. `Directives.isBuiltInDirective` was re-checked against 25.0's `DirectiveInfo.GRAPHQL_SPECIFICATION_DIRECTIVES`: the same seven directives.

### Consumer trial

A snapshot of that tree (`10-gql26-SNAPSHOT`, local only) was built into every G10 subgraph in FS with fs-plattform-parent's pins raised to 26.2 / 7.1.1 / 24.1, generation, compilation and tests included: hendelseslogg, kompetanse, kreg and opptak green, integration tests included; tilgangsstyring and utdanningsregisteret fail identically on RC66, so on graphitron changes since RC60 and not on this upgrade. No FS module uses graphql-java through Quarkus (opptak uses only the SmallRye GraphQL client, which does not pull graphql-java in), and no FS test sends a literal past 100 digits.

### The numeric-literal bound

graphql-java releases after 26.0 (26.2 confirmed; the August dry run on 26.0 saw no such failure) cancel parsing on a numeric literal of more than 100 characters (`ParserOptions.maxNumericLiteralCharacters`, default 100). `graphitron-jakarta-rest` bounds numbers itself, before the engine runs, at a thousand digits (`RequestNumbers.MAX_DIGITS`), for document tokens and JSON numbers in `variables` and `extensions` alike. With the parser's limit lower, a 500-digit literal now passes graphitron's check and fails in the parser with a different error, while the same number as a variable is still accepted.

Decision (Alf, 2026-12-16: no reason to support numbers past 100 digits for student administration): graphitron's bound becomes 100 digits, `MAX_DIGITS = 100`, so graphitron's own check answers first, with its own `422`, on both paths, and no request reaches the parser's limit. Setting the parser option to a thousand instead was rejected: it would keep the old bound only by making `graphitron-jakarta-rest` call an option graphql-java 25 does not have. What follows: `GraphqlHttpHandler`'s class javadoc and its refusal message, `RequestNumbers`' javadoc, the four tests above (they assert the thousand-digit bound and move to 100), and the user manual's statement of the bound (`docs/manual/reference/http-endpoint.adoc`, and wherever else the thousand is stated). `graphitron-jakarta-rest` stays at release 17 and needs no 26-only API.

### The `-Werror` ratchet

Section 4's nine `[classfile]` warnings did not appear in the 26.2 dry run: `graphitron` compiled clean under the untouched `-Xlint:all -Werror`. That run was not `clean`, so before adopting remedy A the implementer confirms on a `mvn clean install`. If the warnings are gone, section 4 is moot and the root pom's ratchet comment stays as it is ("No category is excluded"); if they return, remedy A applies as written.

### graphitron-bom

A new reactor module, `graphitron-bom`, packaging `pom`, deployed with every release by the same `gitlab` and `release` profiles as the rest, and RCs included. Its `dependencyManagement` lists, at `${project.version}`, the graphitron artifacts a consumer declares (`graphitron-jakarta-rest`, `graphitron-maven-plugin`) and the rest of the published reactor a consumer may meet on a classpath (`graphitron`, `graphitron-model`, `graphitron-store-functions`, `graphitron-lsp`, `graphitron-mcp`); and `graphql-java`, `federation-graphql-java-support` and `graphql-java-extended-scalars` at the versions the root pom builds against. Those versions are read from root-pom properties, not repeated, so the BOM cannot drift from what the reactor tests: the root pom's three literal versions become properties that both its own `dependencyManagement` and the BOM read. Importing the BOM must pull in only these entries. A pom that inherits the root parent publishes the parent's whole `dependencyManagement` with it (JUnit, Jackson, Jetty, MCP), so the published BOM carries only its own entries with the properties resolved, for example through flatten-maven-plugin's `bom` mode; the implementer picks the mechanism, and the BOM test below pins the outcome.

Documented in the user manual beside the dependency guidance (`docs/dependencies.adoc`): import the BOM in the consumer's parent; a consumer on Quarkus imports it before `quarkus-bom`, since the first import of a managed artifact wins and `quarkus-bom` pins graphql-java 25.0. The `graphql-java-version-lag` nudge keeps working as documented: a consumer on the BOM is never behind it.

The new module is named in the module list in `CLAUDE.md` and in `docs/architecture/reference/modules.adoc` (`check-module-enumeration` fails the build otherwise). FS's request is the driver: fs-plattform-parent 1.2.2 (!7712) imports the BOM on `graphitron.version` and removes its two pins once it is published (Alf, 2026-12-16: "la oss i tillegg absorbere bom-item inn i dette slik at det blir lettere å oppgradere").

### Tests for the BOM

A test that reads the BOM as published and asserts three things: its graphql entries equal the versions the reactor resolved, so a later bump cannot leave the BOM behind; every graphitron artifact it lists is one the reactor deploys; and it manages nothing else.

## The August plan (still the base; versions per the revision above)

Bump `graphql-java` from 25.0 to 26.0 in the root `pom.xml` dependency-management block, together
with the federation release that unblocks it.

## External blocker: cleared

`federation-graphql-java-support` 7.0.0 is on Maven Central (published 2026-08-03) and declares
`com.graphql-java:graphql-java:26.0` as a `compile` dependency, which is the release
apollographql/federation-jvm#454 was tracking. Nothing external is outstanding; this item is
implementable.

`graphql-java-extended-scalars` stays at 24.0. 24.0 is still the newest release (the `<latest>`
marker in its Maven metadata points at a stale dated snapshot, not a newer release), and it resolves
and behaves correctly against graphql-java 26.

## Scope, as verified by a full dry run

The whole change was exercised end to end on a throwaway working tree: the two version bumps plus
the fixes below produce a green `mvn install -Plocal-db` across all 13 modules, tests, docs render
and the javadoc reference gate included. The findings below are measured, not predicted.

### 1. Two version bumps (root `pom.xml` dependency-management)

`graphql-java` 25.0 -> 26.0 and `federation-graphql-java-support` 6.2.0 -> 7.0.0. These must move
together; either alone is incoherent.

### 2. `DirectiveInfo` is gone; `Directives` replaces it

`graphql.schema.idl.DirectiveInfo` no longer exists in 26.0 (the class file is absent from the jar,
and no relocated equivalent carries `isGraphqlSpecifiedDirective`). Its role moved onto
`graphql.Directives`, which now publishes `BUILT_IN_DIRECTIVES`, `BUILT_IN_DIRECTIVES_MAP` and
`isBuiltInDirective(...)` in both the name and `GraphQLDirective` overloads. The membership set is
identical to 25.0's `GRAPHQL_SPECIFICATION_DIRECTIVE_MAP` (`@include`, `@skip`, `@deprecated`,
`@specifiedBy`, `@oneOf`, `@defer`, `@experimental_disableErrorPropagation`), so this is a rename,
not a behaviour change. graphql-java's own `SchemaPrinter` already routes its
`ExcludeGraphQLSpecifiedDirectivesPredicate` through `Directives.isBuiltInDirective`, which
confirms the intended replacement.

One call site, in `SchemaSdlEmitter.includeSchemaElement`: swap the
`graphql.schema.idl.DirectiveInfo` import for `graphql.Directives` and the call for
`Directives.isBuiltInDirective(directive)`.

`OneOfDirectiveSdl`'s class javadoc also names
`{@code graphql.schema.idl.DirectiveInfo.isGraphqlSpecifiedDirective}` in prose when explaining why
the federation printer strips the `@oneOf` definition. That is a `{@code}` reference, so no gate
catches it, but it goes stale with this bump and should be repointed to
`Directives.isBuiltInDirective` in the same commit.

### 3. `additionalType` narrowed to `GraphQLNamedType`

`GraphQLSchema.Builder.additionalType` narrowed its parameter from `GraphQLType` to
`GraphQLNamedType`, and `additionalTypes` correspondingly to `Set<? extends GraphQLNamedType>`;
`GraphQLSchema.getAdditionalTypes()` now returns `Set<GraphQLNamedType>`.

One call site, in `ConnectionPromoter`'s post-walk rebuild. The fix is a strict simplification
rather than a workaround: the local `pinned` map is declared `LinkedHashMap<String, GraphQLType>`
but every value is already downcast to `GraphQLNamedType` to read its name, so declaring the map
`LinkedHashMap<String, GraphQLNamedType>` and hoisting that existing cast to the `putIfAbsent` makes
the narrower static type carry what the code already assumed.

26.0 also adds a `FastBuilder` path and documents that `getAdditionalTypes()` under it returns *all*
non-root types rather than only explicitly-added ones. The draft left confirming graphitron's
exposure to the reviewer; settled at the gate: `getAdditionalTypes()` has zero call sites in the
reactor, main and test alike, so nothing depends on either meaning and the semantic split stays
latent. Graphitron does not use `FastBuilder` either. Nothing to do here.

### 4. New: the `-Werror` warning ratchet trips, and the fix is a policy call

Not predicted at filing time, and the only part of this item that is a genuine decision rather than
a mechanical edit. With graphql-java 26.0 on the classpath, compiling the `graphitron` module emits
nine `[classfile]` warnings and `-Werror` turns them into a build failure:

```
graphql-java-26.0.jar(/graphql/com/google/common/collect/ImmutableList.class): warning: [classfile]
  Cannot find annotation method 'serializable()' in type 'GwtCompatible':
  class file for com.google.common.annotations.GwtCompatible not found
```

The warnings originate entirely inside graphql-java's own jar, in its relocated
`graphql.com.google.common.collect.ImmutableList`, whose retained annotations still reference the
unrelocated `com.google.common.annotations` and `com.google.errorprone.annotations` packages that
the shaded jar does not bundle. This is not graphitron code and cannot be fixed in graphitron code.
It is also not a regression in graphql-java's shading: 25.0's relocated `ImmutableList` carries
byte-identical dangling annotation references. What changed is that some resolution path in the
`graphitron` module now reaches that class file where under 25.0 it did not, so javac reads its
annotations and reports what it cannot resolve. Only `graphitron` is affected; every other module
compiles clean.

Two remedies, both verified to produce a fully green reactor:

**A. Exclude the `classfile` lint category** (`-Xlint:all,-classfile` in the root pom's
`compilerArgs`, with the reason recorded in the comment block that already sits there for exactly
this purpose). This is the escape hatch the ratchet documents. The argument for it is that
`classfile` is structurally incapable of serving the ratchet's stated goal: it fires only when javac
reads a *dependency's* class files, never on Java that graphitron emits, so excluding it does not
weaken the cross-module backstop that a generator change emitting warning-producing code fails the
build. The cost is losing a genuine signal about malformed dependency jars tree-wide.

The comment block is not append-only here. It currently asserts "No category is excluded: the full
`mvn install -Plocal-db` build is clean across all of them", which remedy A makes false. Rewrite
that sentence to name `classfile` as the one exclusion and why, rather than adding a reason
underneath a claim that now contradicts it.

**B. Put the annotation artifacts on the compile classpath** (`com.google.guava:guava` and
`com.google.errorprone:error_prone_annotations`, `provided` scope, on `graphitron` only). Verified:
this clears all nine warnings and `graphitron` main compiles clean under the untouched
`-Xlint:all -Werror`. It preserves the `classfile` category. The cost is dragging a multi-megabyte
library onto a module's compile classpath purely so javac can resolve annotation methods it will
then discard, plus the standing risk that Guava becomes casually reachable in `graphitron` source.

**Decision: A**, recommended by the draft and ratified at the Spec gate, on the reasoning that the
excluded category cannot detect the class of defect the ratchet exists to catch, and that a recorded
one-line exclusion is a smaller standing liability than a dependency added as a shim for another
project's shading artifact. Implement A; B needs no further consideration.

A third shape was weighed at the gate and rejected: scoping the exclusion to the `graphitron` module
rather than the root pom, which `graphitron/pom.xml` could carry since it already declares a
maven-compiler-plugin `<configuration>` block. That would erase A's only stated cost, since the spec
establishes that no other module is affected. It was rejected because Maven replaces a child
`<compilerArgs>` list rather than merging it, so the module would have to restate `-Xlint` and
`-Werror` in a second place, and the ratchet's arguments would then drift apart silently the next
time the root block changes. One source of truth for the ratchet is worth more than the narrower
blast radius of an exclusion that, by the argument above, gives up no signal the ratchet can act on.

### 5. Emitted-code surface (surface A): clean, no generator change

This was the filing's open question, and it resolves in graphitron's favour. Once the generator
compiles, the full pipeline (generate -> `release 17` compile of emitted sources -> execute) passes:
`graphitron-sakila-example` runs 704 tests across 90 classes with zero failures against a live
database.

None of the three emitted APIs the coupling map flagged as highest-risk needed any change: the
`graphql.execution.instrumentation.*` Instrumentation SPI that
`GraphitronConnectionInstrumentationGenerator` emits against, `DataFetchingEnvironmentImpl`, and
`ValuesResolver.valueToLiteral` in `AppliedDirectiveEmitter` all still resolve as emitted.

The `additionalType` narrowing also needs no generator change, which is worth stating explicitly
because it is the non-obvious outcome: the generator emits `additionalType(XType.type())` and
`additionalType(graphql.Scalars.GraphQLString)`, and every such argument is already a
`GraphQLNamedType`, so the emitted call sites bind the narrowed overload as written. Confirmed at
the bytecode level: emitted classes compile to
`additionalType:(Lgraphql/schema/GraphQLNamedType;)`. No `GraphitronSchemaClassGeneratorTest`
expectation changes, since they assert the emitted argument text, which is unchanged.

One narrow consumer exposure the dry run could not reach, recorded at the gate as a known
consequence rather than as work for this item. The `@scalarType(scalar: "FQN.FIELD")` path emits the
consumer's constant by reference, and `ScalarTypeResolver` gates it on the reflected *value* being a
`GraphQLScalarType`, never on the field's *declared* type. A consumer whose constant is declared
`public static final GraphQLType MONEY = ...` therefore passes codegen and emits
`additionalType(ScalarConstants.MONEY)`, which compiled under 25.0 and does not under 26.0. Every
graphitron fixture declares the constant as `GraphQLScalarType`, which is why nothing in the reactor
sees it. The declaration is unusual and the break is graphql-java's own, so it does not change this
item's scope; tightening the gate to the declared type, so the invariant has an enforcer at the
parse boundary instead of in a consumer's javac, belongs in a separate Backlog item.

### 6. Not affected

JDK floor is unchanged: 25.0 and 26.0 both publish class-file major version 55, so neither the
runtime floor nor the generator's Java 25 build moves, and generated output stays Java 17. No test
expectations change anywhere in the reactor. The `graphql-java` version the consumer-lag nudge
reports is resolved off graphitron's own plugin realm rather than hardcoded, so the `25.0` strings in
`DependencyVersionWarningsTest` and `DependencyVersionDecodeTest` are fixture inputs and stay as
they are; consumers still on 25.0 start seeing `graphql-java-version-lag` after this ships, which is
the mechanism working as documented in `docs/dependencies.adoc`.

## Implementation note

A `NoSuchMethodError` cascade on `additionalType(GraphQLType)` across the execution tier is the
signature of stale bytecode, not a real break: a non-`clean` build after the version bump leaves
`graphitron-sakila-example` class files compiled against 25.0, because regeneration alone does not
force recompilation. Use `mvn clean install -Plocal-db` when verifying this item; a warm incremental
build will produce dozens of misleading failures.

## Review record

One Spec-review pass, by a session independent of the drafting one. No blocking defect; the item
goes to Ready.

Every external claim was re-verified against the published artifacts rather than taken on report:
`graphql.schema.idl.DirectiveInfo` is absent from the 26.0 jar; `graphql.Directives` publishes
`BUILT_IN_DIRECTIVES`, `BUILT_IN_DIRECTIVES_MAP` and both `isBuiltInDirective` overloads, and its
membership printed from a live 26.0 classpath is exactly the seven names the body lists, identical to
25.0's `GRAPHQL_SPECIFICATION_DIRECTIVE_MAP` printed the same way; `additionalType`,
`additionalTypes` and `getAdditionalTypes` carry the narrowed signatures; the relocated
`ImmutableList` is byte-identical between the two jars and its retained annotations do dangle on
`GwtCompatible` and the errorprone package, neither of which the jar bundles; federation 7.0.0
declares `graphql-java:26.0` at `compile` and still ships every one of the eight federation classes
graphitron references, `ServiceSDLPrinter.generateServiceSDLV2` included; and 24.0 is the newest
semantic release of `graphql-java-extended-scalars`, as is 26.0 of `graphql-java`. In the tree, the
`DirectiveInfo` import and call in `SchemaSdlEmitter.includeSchemaElement`, the `{@code}` mention in
`OneOfDirectiveSdl`'s javadoc, the `pinned` map and its existing downcast in `ConnectionPromoter`,
the ratchet comment block, and the emitted-surface symbols in
`GraphitronConnectionInstrumentationGenerator` and `AppliedDirectiveEmitter` all exist as named.

The gate closed the item's one open decision in favour of remedy A and recorded the rejected
module-scoped variant alongside it, settled the `getAdditionalTypes()` question the draft left open,
and added the `@scalarType` consumer exposure and the comment-block rewrite requirement. The
federation bump is a major version and the body reasons about graphql-java only; that rests on the
green dry run rather than on prose, and the guards that make it safe are already in place:
`SchemaSdlEmitterTest` asserts byte-identity against `ServiceSDLPrinter.generateServiceSDLV2` and
`FederationBuildSmokeTest` pins the runtime surface at the execution tier.

## Reviewer findings

### Round 1 (2026-12-16), on the 2026-12-16 revision

Signed off for Ready. Both gate questions hold: the goal is clear and reachable, and the plan extends shapes already in the tree. The findings below are notes for the author to settle as an In Progress plan edit before the numeric-bound commit; none of them changes the design. Checked and holding: graphql-java 26.2, federation-graphql-java-support 7.1.1 (declares `graphql-java` 26.0 at `compile`) and graphql-java-extended-scalars 24.1 are the newest releases on Maven Central; the root pom pins 25.0 / 6.2.0 / 24.0 at the lines the plan edits; `RequestNumbers.MAX_DIGITS = 1000` and the four named tests exist where named; the `release` and `gitlab` profiles exist; the modules the BOM lists are the reactor modules that do not set `maven.deploy.skip`. The goal reads well, and folding the BOM in serves it: the consumer outcome is stated on its own terms and can be reached.

**1. Note: graphitron's bound counts digits, the parser counts characters, so 100 digits does not keep requests away from the parser's limit.** The revision's stated invariant is that graphitron's check answers first on both paths and "no request reaches the parser's limit". `SafeTokenSource.callbackIfNumericLiteralTooLong` in 26.2 counts `getStopIndex() - getStartIndex() + 1`, every character of an `IntValue`/`FloatValue` token, sign, point and exponent included. `RequestNumbers.documentRefusal` bounds the token's *plain decimal digit count* (`literalWithinBounds` -> `withinBounds(BigDecimal)`), plus a run-of-digits check. With `MAX_DIGITS = 100`, a token of 100 digits or fewer written in more than 100 characters still passes graphitron and is then cancelled by the parser with a different error. Nothing unsafe gets through, because the parser refuses it; what breaks is only the plan's claim, and the client sees the parser's error instead of graphitron's `422` text. Two examples: `-` + 98 digits + `.5` (101 characters, 99 digits), and `1e` + 99 zeros + `1` (102 characters, value 10). The opposite direction is harmless (`1e100` is 5 characters and 101 digits, so graphitron refuses something the parser would accept). The plan needs a document-side rule that is at least as tight as the parser's: for example, a per-token character bound of 100 in `documentRefusal` beside the digit bound, with its own message, a test that pins a token past it, and the Goal and the `http-endpoint.adoc` table stating the document-side bound in the terms the check uses. The JSON side is not affected, because variables never reach the parser. Whether the rule is a character bound, or a digit bound that also counts sign, point and exponent, is the author's call.

**2. Note, settle before implementing the bound: the scope of the 100 is ambiguous across the three thousand-digit bounds in the tree, and one of the four named tests belongs to a bound the plan does not move.** There are three `MAX_DIGITS = 1000`: `RequestNumbers` (transport), the generated `BoundedCoercing` (`BoundedCoercingGenerator`, around `scalarType` coercion), and the generated `ColumnValues` (`ColumnValuesClassGenerator`, around ID/node-id/cursor text). The plan moves only the first. But "wherever else the thousand is stated" sweeps in `docs/manual/reference/directives/scalarType.adoc` and `docs/manual/how-to/custom-scalars.adoc`, which state the `BoundedCoercing` thousand. Those pages would become false unless that generator moves too. Also, `ScalarNumberBoundExecutionTest.aLiteralPastTheBoundIsRefusedPromptly` is an engine-direct test of `BoundedCoercing` ("with no HTTP handler in front"), not of the transport. It fails on 26.2 because its 1001-digit literal now meets the parser before coercion runs, and on that path no transport check stands in front at any `MAX_DIGITS`. "Move it to 100" is not a fix it can take. The author decides one of two and states it in the plan before the bound is implemented, so the implementer is not left to choose:

- (a) the 100 is transport-only: the two generated bounds and their docs stay at a thousand, and the plan says how `aLiteralPastTheBoundIsRefusedPromptly` is restated (for example, its literal arm asserts the parser's refusal, or the arm is reshaped so `BoundedCoercing`'s bound is reached inside the parser's 100 characters, such as `1e1001`);
- (b) "no numbers past 100 digits" holds everywhere: both generators move too. That is a generator change, which contradicts section 5's "no generator change". The emitted-text tests that pin `1000` and `anOrdinaryValueStillFilters_inEverySpelling`'s `"7".repeat(1_000)` variable then change, and the Goal's sentence becomes true for text that is a number as well.

The Goal's "a number with more than 100 digits in a request ... is refused" reads as (b) to a consumer, so if (a) is chosen, the Goal should say the bound is on numbers *as numbers* in the request.

**3. Non-blocking: correction of fact.** The parser limit arrived in 26.1, not "after 26.0, 26.2 confirmed": the 26.0 jar has no `ParseCancelledTooManyNumericLiteralCharactersException`, and 26.1's `ParserOptions` has `MAX_NUMERIC_LITERAL_CHARACTERS = 100`. This changes nothing in the plan.

**4. Non-blocking: the base body contradicts the revision in two places that an implementer reads as instructions.** Section 6 says "No test expectations change anywhere in the reactor", which the revision falsifies (four tests named, and `DocumentNumberBoundsTest`'s thousand-worded display names and `1_001` cases besides). "External blocker: cleared" says extended-scalars "stays at 24.0". The header "versions per the revision above" covers versions but not section 6. A one-line pointer at each place would keep the August text from being read as current.

**5. Non-blocking: the BOM's example mechanism probably does not produce the stated outcome.** flatten-maven-plugin's `bom` mode flattens the *effective* pom, which includes the parent's inherited `dependencyManagement`. That is the JUnit/Jackson/Jetty leak the revision rules out. Per-element `interpolate` on `dependencyManagement` (which reads the original pom, not the effective one) is the shape that keeps only the BOM's own entries with properties resolved. The plan already lets the implementer pick and has the test pin the outcome, so this is advice. The test does need a home, though: `graphitron-bom` is `pom` packaging with no test sources. The plan should name the module or build step that reads the published BOM, so that the Done gate's "which test demonstrates it" has an answer at Spec time.
