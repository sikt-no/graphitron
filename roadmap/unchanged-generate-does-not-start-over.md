---
id: R1309
title: "Running generate again with nothing changed does not start over"
status: In Review
bucket: architecture
priority: 6
theme: model-cleanup
depends-on: []
created: 2026-12-30
last-updated: 2026-12-31
---

# Running generate again with nothing changed does not start over

## Goal

A consumer who builds again without having changed anything `graphitron:generate` reads gets the same generated code without waiting for it to be worked out again: about as long as Maven itself takes to start, where today it is as long as the first time. The warnings of the last run are shown again, and generated files somebody edited, deleted or added are put right as today. A first build, a clean build and a build after an edit cost less than a second more.

One build is slower to settle than the word "again" suggests. The module's own compiled classes are among what `generate` reads, and Maven compiles them after `generate` has run. So the build after a clean one, and the build after one that changed the module's own Java code, still generate; the next one does not. A module that holds only the schema is under the same rule, its generated classes being compiled there.

## What was measured, 2026-12-30

A prototype in the Maven goal, on the branch `spike/generate-skips-an-unchanged-run` (`2e56132f7f`, not for trunk), stamped what the run reads and hashed what it wrote, in a file under `target/`, and stopped before opening anything where both were as last time. Whole Maven runs, on a 4-core sandbox:

| | without | first run | nothing changed |
|---|---|---|---|
| a consumer with a schema of 9 lines, `mvn compile` | 10.1 to 11.0 s | 11.0 s | 1.6 to 1.7 s |
| sakila's `rewrite-generate`, 8,190 lines, the goal alone | 27.5 to 27.7 s | 28.5 s | 3.2 to 3.6 s |

Stamping took 0.2 s for the small one and 0.4 to 0.6 s for sakila, whose classpath has 164 entries. Sakila's generated files were byte for byte the same. An edited generated file led to a full run. The rule about the module's own classes was seen in both forms: the second build after a clean one generated and the third did not, and an edited method body cost one full run, in the build after the edit.

The prototype also met a fault worth designing against. It wrote `DependencyVersions` into the stamp by its `toString`, whose map order differs between JVMs, so an unchanged run read as changed about half the time. The configuration stamp in `StoreEntries` had the same fault with the schema file extensions, corrected on 2026-12-27.

An earlier prototype kept the *fact store*, the database graphitron reads its input into and generates from, on disk between runs. It took sakila from 28 to 15 s and made the first build 3 to 6 s slower. It is on the branch `spike/generate-keeps-its-store` and is not what this plan builds.

Measured again on 2026-12-31 with what was built, on the same kind of sandbox but jOOQ 3.21.10 and a machine that was slower that day: the small consumer took 14.3 s first, 12.4 s in the second build, which met its own classes, and 2.1 to 2.2 s from the third on. Sakila's goal took 34.2 to 35.9 s in full and 3.3 to 3.6 s with nothing changed, with the same generated files and the same 1,358 warnings.

## Implementation

Shipped at `fe4b82e53b`, as planned, with these additions, met while building it or raised by `principles-architect` before the handover:

- **The order the schema files were last written in is an input.** Where several files extend one type, the oldest file's members come first (`SchemaLoader.oldestFirst`), so two files that change places generate different code with no byte changed. The order is stamped, not the times, so a file written again in the same place changes nothing.
- **The default locale is an input.** A few places lower-case a name or coerce a literal by it.
- **Graphitron's own jars that nobody could name read as changed.** Outside Maven's class realm there are none, and then no run is up to date.
- **A classpath entry that is not there is stamped as absent,** not as unknown. `target/classes` after a clean is one, and the goal run alone twice should skip.
- **What `JooqCatalog` warns of is logged and recorded, and is not among the findings `dev` stores.** The store has a defect of its own for a bound table whose node metadata cannot be read, and the editor would show both.

**One definition of what a run reads.** `RunInputs`, new in `graphitron-model`, holds the stamps of a run's inputs, each under a name:

- every schema file, by name and content, with the tag and note it is configured with
- the rest of `RunContext`, which is the configuration
- every compile classpath entry, the `TRANSITIVE` ones too, since the codegen class loader can load from them
- the jars graphitron itself runs from, which the plugin adds from its class realm, so a new graphitron always generates
- the JDK, by `EntryStamp.ofPlatform()`, moved there from the capture, which reads it too

It is built from existing rules rather than beside them. A classpath entry is stamped by the rule `ClasspathSourceCapture.stampOf` holds, moved to where both can call it, with the one difference given below. A value is written by one encoder that walks records component by component, keeps a list's order, sorts a set and a map, and throws on a type it does not know. `StoreEntries.stampOf` goes over to that encoder and drops its list of parts.

One list has an order nobody chose: `SchemaRecipe.extensions`, which the plugin copies out of a set. The order stops mattering at the type: `SchemaRecipe` sorts its extensions as it is made, so every caller, the encoder included, meets one order. They are a filter, and nothing reads their order.

An input that cannot be stamped reads as changed.

**The goal decides.** `GenerateMojo` runs its existing refusals (`checkDependencyFloor`, `checkPluginRealm`) and builds the context, then compares the inputs with the record of the last run before a store is opened. The record is a file at `target/graphitron-generate/<outputPackage>`, so each execution of the goal has its own and `mvn clean` removes them. It holds the inputs' stamps as they were taken before the run, so a file edited while `generate` ran reads as changed next time, each file the run left (`GenerationResult.emitted`) with a content hash, and the run's warnings.

The run is skipped where every input is the same, every file is there with its hash, and the packages graphitron owns hold no other Java file. Which packages those are comes from the orphan sweep in `GraphQLRewriteGenerator`, made callable, not from a second list. A skip shows the warnings, says that the generated code is up to date, and registers the source and resource directories with Maven as a full run does.

Otherwise the goal deletes the record, runs as today, and writes the record last. A run that fails, or is killed, leaves none. The goal says in one line which input or file led to a full run where there was a record.

**Warnings are kept as source, line, column and message**, and rendered when shown, since the path shown is relative to where Maven was started. `logWarnings` and `logStoredWarnings` become one method over that row. Four warnings go straight to the log today, three in `JooqCatalog` and one in `ServiceCatalog`, and would be lost on a skip; they join the run's warnings. `ServiceCatalog` is the generator's own and adds to its list. `JooqCatalog` keeps what it warns of, and the capture hands that on in `CapturedSchema`, which already carries the tag findings from the capture to the generator's warnings; a message met by more than one catalog of a run is shown once. The one about a schema pattern that matches nothing comes from building the context, which a skip also does.

**A switch.** `-Dgraphitron.generate.force=true` always generates.

## How a missed input is kept from being silent

Skipping goes wrong if the run reads something `RunInputs` does not hold. Three things stand against that:

- `RunInputs` takes `RunContext` apart with a full record pattern. A new component does not compile until somebody has stamped it or named it as left out. Left out today are `codegenLoader`, which is the classpath again, `storeDirectory`, which `generate` never sets, and `compileSourceRoots`, which only `dev` reads.
- The encoder takes in new components of the configuration records by itself, and throws on an unknown type.
- A test over the main sources of `graphitron` and `graphitron-model` holds the list of places that read system properties or the environment, and fails on a new one.

One gap stays, and the manual says it: generating loads the consumer's jOOQ classes and scalar constants, and their static initializers can read anything. Such a consumer uses the switch.

The store's stamping rule would leave another. It knows what the build itself wrote by length and modification time, so a class rewritten at the same length within the same millisecond, or by something that puts the old time back, reads as unchanged. In the store that is a stale fact; here it would be stale code, so `RunInputs` reads the bytes of what the build wrote. The rule takes that as a choice its caller makes, and the store keeps its cheaper one, which a `dev` round relies on. The prototype read the bytes, and its times above include that.

## User documentation

`docs/manual/reference/mojo-configuration.adoc`, a new section under "Goals":

> **When `generate` does nothing.** `generate` remembers what it read and wrote, in `target/graphitron-generate/`. Where your schema files, the configuration, the classpath, the JDK and Graphitron are as they were, and the generated files are as it left them, it shows the last run's warnings again and stops. Your module's own classes are part of the classpath and are compiled after `generate`, so the first build after a clean one, or after a change to the module's Java code, generates once more. `mvn clean` forgets it all. If your jOOQ classes or scalars read something else while they load, such as a file or an environment variable, Graphitron cannot see it change: run with `-Dgraphitron.generate.force=true`.

These sentences stop being true and change in the same commit: "Every goal reads a fact store" in the same page's "Where the fact store lives"; "On every run" in the idempotency section of `pipeline-overview.adoc`; and what `defects-as-facts.adoc` says of `generate` reading the verdict first, which a skip does not need to do, an accepted run being the only kind that leaves a record.

## Tests

- `RunInputs`: changing each component moves the stamp, and one built from sets and maps filled in another order, or from the schema file extensions in another order, does not; `StoreEntriesTest.theOrderOfTheExtensionsIsNoChange` stays as it is. A class file rewritten with other bytes at the same length and time moves it.
- The goal, in the plugin's tests: nothing changed skips; an edited, deleted or added generated file, a changed schema file, classpath entry or parameter each lead to a full run and name themselves; a failed run leaves no record; a skip shows the same warnings, those four included, and registers the directories; both refusals come before a skip; the switch generates.
- An integration project under `graphitron-maven-plugin/src/it` built three times: the second generates, the third does not, and it compiles from what is there.
- The measurement above, repeated once and recorded there.

## Not in this item

- `validate`, which writes nothing to check against, and `dev`, which stays running.
- A cheaper reading of the classpath, 6.3 of 18 s when a small schema's `generate` was taken apart on 2026-12-27. It is what would help clean builds and CI.

## Other solutions we've considered

- **Keeping the store**, as above: slower first builds, more than half of the time still spent, and it needs R1303 and R1203 first. This plan needs neither.
- **Maven's build cache extension.** A consumer can use it today. It works on whole modules, and each consumer has to say what `generate` reads, where nobody notices a missing input.
- **One rule for what the build wrote,** by length and time as in the store: about as fast, and a miss would be stale code.
- **Leaving the module's own classes out,** to skip already in the second build. A schema can name them, as services for instance, so they are read for a reason.

## For Alf and Filip

- **On from the start, or asked for?** The plan has it on. A switch nobody knows of helps nobody, and the safeguards above are built for it.
- **Should the store say all of what `JooqCatalog` warns of?** `principles-architect` would have the defects speak for the tables a schema binds, the `sql_` relations for the others, and a jOOQ package with no catalog be a defect in the configuration, so that nothing is logged beside them. It is an item of its own: the store leaves out why the metadata cannot be used, which the message says.
- **A goal that succeeds without opening a store** is new, and no page rules on it. The three pages named above would say so.

`principles-architect` was consulted and preferred this to keeping the store. The full record pattern, the shared stamping rule, the warnings as rows and the four that bypass the list, the guard over system properties, and leaving `validate` out come from it.

## Reviewer findings

### Round 1: Spec → Ready, revisions requested (session_01WkW2JEZqRj9FUcokgxUXox, 2026-12-30)

Question 1 passes: a consumer who builds again with nothing changed waits about as long as Maven takes to start, once the module's own classes have settled. Question 2 fails on one point; the rest of the design fits, reusing the stamps, the orphan sweep and the goal's existing seams.

1. **The encoder brings back the fault the plan sets out to avoid (question 2).** It "keeps a list's order", and `SchemaRecipe.extensions` is a list whose order is not anybody's. For a consumer who configures no `<schemaFileExtensions>`, `AbstractRewriteMojo.buildSchemaRecipe` fills it with `List.copyOf` of `RunContext.DEFAULT_SCHEMA_FILE_EXTENSIONS`, a `Set.of` of two, whose order differs between JVMs; a configured list passes through `Set.copyOf` and has the same fault. So with the default configuration an unchanged build would at times read as changed and generate again. Moving `StoreEntries.stampOf` to the same encoder and dropping its parts also drops the `TreeSet` that corrected this there, and `StoreEntriesTest.theOrderOfTheExtensionsIsNoChange` would fail.

   What would satisfy: the plan says where that order stops mattering, at the type, where the list is built, or in the encoder, so that both callers get it; and the `RunInputs` test covers the extensions in another order. The planned test builds from sets and maps only, so it would pass with the fault in place.

Not blocking:

- The plan does not say that the inputs written to the record are the stamps taken before the run. Stamped again after it, a file edited while `generate` ran would be recorded as read, and the next build would skip over the edit.
- The manual is to name one gap. The stamping rule reused for workspace output leaves a second: a class rewritten at the same length and modification time reads as unchanged. In the store that costs a stale fact; here it is stale generated code.
- `JooqCatalog` is also built during the capture (`JooqFactCapture`), before the generator exists, so its three warnings need a way from there to the goal. The plan says they join the run's warnings, not how.

Answered 2026-12-30, all four in the plan: `SchemaRecipe` sorts its extensions as it is made, and the `RunInputs` test has them in another order; the record holds the stamps taken before the run; `RunInputs` reads the bytes of what the build wrote, which closes the second gap rather than naming it; and `JooqCatalog`'s warnings travel in `CapturedSchema`, as the tag findings do.
