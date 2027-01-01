---
id: R1308
title: "A session asks who writes and reads a relation or a column of the fact store, instead of grepping for its name"
status: In Review
bucket: dx
priority: 6
theme: tooling
depends-on: []
created: 2026-12-29
last-updated: 2027-01-01
---

# A session asks who writes and reads a relation or a column of the fact store, instead of grepping for its name

## Goal

An agent or a contributor about to change a relation of the *fact store*, or one column of it, asks one command and gets who writes it and who reads it, in under ten seconds. The fact store is the H2 database graphitron reads its schema, catalog and classes into; most of its relations are derived by *rules*, SQL files each run by a *stage*, a step in Java.

Today the answer comes from searching for the name. The column `kind` of `graphitron_occurrence_binding` matches 552 files, where 10 rules and 14 Java classes are the answer.

What is derived further on is found by asking again about the relation a reading rule writes. The command does not follow the chain itself; see "Other solutions we've considered".

## Decided

Alf, 2026-12-31, yes to both questions this plan put:

- One step at a time is enough. If following the chain by hand turns out to be the slow part, a rule stating what it writes is an item of its own, and starts with the passage on private rules in `fact-model.adoc`.
- The paragraph "A claim that nothing reads a relation" in `docs/architecture/explanation/fact-model.adoc` names the command. Its new last sentence: "`RelationLookup` answers for all of them at once, and says what it cannot see."

## User documentation (first-client check)

The skill `.claude/skills/relation-lookup/SKILL.md`, in full apart from its front-matter:

> Ask before you change a relation or a column of the fact store, or claim that nothing reads it:
>
> ```bash
> mvn -q -pl :graphitron-model resources:resources exec:java -Dexec.args='graphitron_occurrence_binding.kind'
> ```
>
> Leave out `.kind` to ask about the whole relation. The answer names the owner, the stages that write it, the rules and views that read it, the relations that reference it, and the Java classes that name it.
>
> - *Rules, views and references* are read from the files as they stand.
> - *Rules listed as possible* spell the column without saying whose it is. Open them.
> - *Java classes* are read as last compiled. A module that is not compiled, or older than its sources, is named. A name inside a string is missed, and so are tests.
>
> The command needs graphitron-model's test classes, which `-Pquick` leaves out: `mvn install -Plocal-db -DskipTests` compiles them.
>
> To see what follows from a rule, open it and its stage's class, and ask about the relation it writes. To see what follows from a view, ask about the view's own column.

Its description tells an agent to use it before changing a relation, a column or a rule file, and instead of grepping for the name. The skill `adding-a-relation` gains one line pointing to it.

## Shipped

Shipped at `24997cffa`.

- **The goal.** The skill's command answers for `graphitron_occurrence_binding.kind` in 6 to 9 s, Maven's start included: 10 rules, 14 Java classes, and 18 keys and checks. The full test reactor was green before a last rebase; the incoming R876 change touches rule files and the argument resolver, and graphitron-model's gates, guards and this item's tests were run again on the rebased tree.
- **One departure from the signed-off plan.** The plan renamed the asked column in the store, and dropped and created views again to do the same for theirs. Instead a view of the relation's name, without the column, stands in a schema the session looks in first. Over all 3,342 columns of tables that a rule reads, 18,971 readings, the two name the same rules for every column. It alters no relation, treats views as tables, and ends one wrong answer the plan accepted: a rule that reads the column only through a view was to be listed as possible, and is now not listed. The sections Implementation and Tests describe what was built.
- **The answer says what it cannot see,** in its last lines: names held in strings, test sources, a column read only as part of `*`, and what reads it through another view. `fact-model.adoc` promises this, and the plan had it in the skill alone.

The architect was consulted before review, found the departure sound, and raised the missing last lines, the question to ask next of a view, and plan prose that described the rename. All taken.

## What was tried

Two spikes. The first, `spike/rule-graph-lookup` (`41e016a24`, not for trunk), read the SQL and the Java as text with a reader of its own. It answered the question, guessed what rules write, and was a second statement of what a reference is. The second, 2026-12-31, uses what the tree has, and is what this plan rests on.

- **`ViewReferences` answers for a relation.** Over all 544 rule files, made into views by `StageRuleFiles.withViews`, it names the relations H2 itself resolves, in every rule.
- **The database answers for a column.** Rename the column in a throwaway store and prepare the rules that read the relation: those that no longer prepare read the column. No SQL is parsed by us. Asked for all 3,285 columns of relations some rule reads, this found 18,082 of the 18,111 readings H2 resolves, and named none that was not one.
- **The 29 it missed are all of one kind.** A subquery spells the column bare and, once it is renamed, the name resolves to a table outside the subquery, so the rule still prepares: `c.classpath_id = (SELECT classpath_id FROM code_graph_classpath ...)`. In each the column stands in the rule's text without a qualifier, so they can be listed as possible.
- **Compiled classes name the Java readers.** The constant pool holds every use of a generated table, column or record accessor. It takes 0.3 s over all modules with the JDK's own `java.lang.classfile`, which `ClassfileCensus` uses.
- **The whole answer takes 7 to 9 s,** Maven's start included, for a column 10 rules read and for a relation 243 read. Running the command as a test takes over a minute, since it generates the store's jOOQ classes first; the goals named directly do not.

## Implementation

**`RelationLookup`, in `graphitron-model`'s test sources,** beside `ViewCensusReport`, with a `main`. It opens an in-memory store with `FactStores.inMemory()` and answers for a relation or a `relation.column`:

- *Owner and writers:* `meta_relation`'s owner and grain, and the stages `meta_stage_write` names, each with its class from `meta_stage`. The store does not state what a gatherer's capture writes beside its stages, so the answer always gives the owner and says its capture may write the relation too. A view is said to be a view, and a `meta_` relation to be filled by the DDL.
- *Rules and views reading it:* `ViewReferences.relationsReadBy` over the schema's views and over the rule files whose text holds the name, as views. For a column, their text is then prepared, as the file or the schema holds it, on a session that finds the relation without the column, and one that still prepares and spells the column bare is listed as possible. Each rule is given by its path. A rule that does not prepare as it stands is named as broken and not as a reader.
- *What references it:* foreign keys from `INFORMATION_SCHEMA`, and for a column also the keys, checks and generated columns that use it, since none of them is a query that could fail.
- *Java classes,* by module, from every module's `target/classes`: those using the table's constant, or the column's field or record accessor. The generated classes are left out. A module without compiled classes, or with a source newer than all of them, is named beside the answer.

The relation without the column is a view of the same name in a schema of its own, which the session looks in first. The store's own relations are not altered, a view's column is asked about exactly as a table's is, and a view between still reads the real relation, so a rule that reads the column only through it is not mistaken for a reader. The plan first renamed the column, and dropped and created views again to do the same for theirs; this replaced that during implementation, see "Shipped".

A name the store does not hold is refused, with the relations or columns whose names contain it.

**The command.** `graphitron-model/pom.xml` configures `exec-maven-plugin`'s `default-cli` as `roadmap-tool/pom.xml` does, with this class and the test classpath. `resources:resources` copies the DDL and the rule files as they stand, so a changed rule or relation needs no compile, and only the Java part of the answer is as old as the last one.

**The page.** `fact-model.adoc` gains the sentence under Decided in the same change as the class it names.

No production code, rule file or relation changes, and no dependency is added.

## Tests

`RelationLookupTest`, on the store's own schema. It asserts that known readers are present, never a full list, which every new rule would break:

- A column's reading rule is found; a rule reading the relation and not the column is not.
- `code_graph_classpath.classpath_id` lists `graphitron_session_handle_rule` as possible.
- A view, a foreign key and a generated column that use the asked name are each found.
- A column of a view answers with the rule and the view that read it, on views made for the case.
- A rule reading a table and a view upon it, and the asked column only through the view, is not listed.
- A Java class in this module is found for a relation and for a column.
- A relation that a capture writes and no stage does names its owner as the writer.
- An unknown relation and an unknown column are refused, with names that resemble them.
- The schema is the same after an answer as before it, so one store serves every case.

The goal is shown by the command in the skill answering for `graphitron_occurrence_binding.kind` with the rules and classes above, and the time it took, recorded in the handover.

## Other solutions we've considered

- **Follow the chain and answer what is derived in the end.** Which relation a rule writes is only in its stage's Java: half of the rules are named for it, and the rest would have to state it. That would still leave gaps, since some rules are read into Java and some relations are derived there from a stage's temporary table. The answer would look exact and miss links. It would also have rule files declare something, where `docs/architecture/explanation/fact-model.adoc` says stage rules are private to their gatherer and are not declared.
- **Store the readings as rows,** to be asked through R776's `store.query`. Every consumer's store would carry them, and they declare the same private rules.
- **A tool on the MCP server.** Consumers would be shipped a tool for graphitron's own developers.
- **An SQL parser.** jOOQ's refused a quarter of the rules when asked for columns, and any other is a new dependency. The database already knows.
- **Leave the Java classes out,** since `javac` names them after the change. They cost 0.3 s and say so before it, which is when the size of a change is judged.

## Architect consult

Consulted 2026-12-31 at the design fork and on the draft. It recommended leaving out what follows further on, and raised that a rename misses bare columns, foreign keys and columns of views, that a broken view between makes a false reader, that `ViewReferences` must stay the one statement of what reads a relation, and that a capture can write beside a stage. All taken; the bare columns were then measured over the whole store.

## Reviewer findings

Round 1, Spec → Ready review (session_01WkW2JErmufMqqybPxtLDkm), 2026-12-31: sign off.

One command says who writes and reads a relation or a column before it is changed. It is test-side tooling over what the tree has, `ViewReferences`, `StageRuleFiles` and the `meta_` roster, and adds no second reading of SQL. Tried again on today's schema: `graphitron_occurrence_binding.kind` is read by ten rules, in under three seconds in the JVM, and the schema is the same after the rename is undone.
