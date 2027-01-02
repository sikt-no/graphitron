---
id: R1313
title: "The fact store runs on SQLite instead of H2, so a capture makes a seventh of the garbage"
status: Spec
bucket: architecture
priority: 6
theme: model-cleanup
depends-on: []
created: 2027-01-02
last-updated: 2027-01-02
---

# The fact store runs on SQLite instead of H2, so a capture makes a seventh of the garbage

## Goal

`graphitron:generate`, `graphitron:dev` and the tests read and write the *fact store*, the embedded database that holds what graphitron knows of a schema, its catalog and its classes, in less processor time and with a seventh of the garbage a capture makes today, so that several builds on one machine do not starve each other. The store runs on SQLite instead of H2, its content and every generated file the same.

The change is taken only if the first step below shows it keeps that gain where the store holds many schemas at once, as the tests' stores do. If it does not, the item is discarded and its measurements stay in the changelog entry.

## Why

Several builds and sessions at once are how we work, and they compete for four to eight cores and for memory. H2 is written in Java: planning and running a statement leaves garbage on the heap. On trunk, a capture of a schema of 40 units leaves about 2,300 MB, of which 37% is H2 planning statements and 35% is H2 running them, while the store it builds is under 90 MB of live heap.

## What was measured

A spike in December 2026 ran the store on SQLite, through a layer that translates our SQL as it is read: `spike/sqlite-fact-store` (`d56d71895`, not for trunk), from trunk at `e2f46828d`. The figures are both on that code, on four cores.

*One schema in a store,* as `generate` and `dev` have it. 40 units, captured four times in one JVM, 3 GB heap unless said:

| | H2 | SQLite |
|---|---|---|
| Garbage per capture, warm | 2,050 MB | 310 MB |
| Time per capture, warm | 3.6 s | 1.6 s |
| Processor time per capture, warm | 6.0 to 7.9 s | 3.1 to 4.2 s |
| Process at its largest | 1,000 MB | 518 MB |
| Four such processes at once, 1 GB heap each, in all | 68 s | 40 s |
| Opening a store in memory | 215 ms, 205 MB of garbage | 18 ms, next to none |
| Heap an open, empty store holds | 14 MB | next to none |
| One small capture, warm store | 372 ms | 357 to 371 ms |
| `sakila-example`'s generation | 1:42 | 1:34 |

*Every fact document in one store,* as the tests have it, though they keep three. One thread, 804 documents:

| | Heap allowed | Process at its largest | Time | Pauses for garbage |
|---|---|---|---|---|
| H2 | 5 GB | 5.4 GB | 7:49 | 12 s |
| H2 | 2 GB | 2.6 GB | 9:31 | 31 s |
| H2 | 1.5 GB | 2.1 GB | 11:32 | 113 s |
| SQLite | 5 GB | 2.7 GB | 12:10 | 3 s |
| SQLite | 512 MB | 2.1 GB | not kept | not kept |

Runs shared the machine two or three at a time, so the times are rough; the memory is not.

`graphitron-model`'s own test suite, run once each in December with four threads and its usual stores, took 6:38 on H2 and 4:04 on SQLite, but 94 tests failed there and may have stopped early. The one-thread run above is the other way round. Nobody has explained the difference; fewer graphs in each store is the first guess.

So the gain is real for one schema, and for the tests it is unproven:

- **SQLite slows as the store fills.** The last third of the documents took 1.8 times as long as the first, where H2's took less, and the whole took as much processor time as H2's. The spike found one cause and did not look for more: a view over every graph is computed whole where H2 narrows it to the one asked for.
- **SQLite's memory is outside the heap.** With 512 MB of heap the process still held 2.1 GB. `-Xmx` does not bound it. The spike allowed each connection 5,000 prepared statements, a 64 MB page cache and 256 MB of mapped file, and measured none of the three apart.

## What the spike showed beyond that

- **The facts are the same.** All 805 fact documents held, `graphitron`'s and `sakila-example`'s tests passed, and no generated file differed.
- **It needs planner statistics, and only the right ones.** Without them one defect rule took 310 s on `sakila-example`. With statistics shipped as a resource it took 0.1 s. `ANALYZE` after each capture cost more than it gave, since it makes SQLite prepare every statement again.
- **94 of `graphitron-model`'s 1,493 tests failed,** 5 in `graphitron-lsp`, 4 in the plugin and a few in `graphitron-mcp`. Those read were about H2's wording, plans, system tables or console, or about what the spike left out. None was a wrong fact. R1304 is about the first kind.
- **The driver is native code.** `sqlite-jdbc` is 12.4 MB against H2's 2.7, with libraries for Linux (musl too), macOS, Windows and FreeBSD, unpacked to a temporary directory when loaded. SQLite translated to pure Java was 15 to 25 times slower in a small test.
- **jOOQ has traps on SQLite.** `listAgg`'s separator is rendered as a second sort key, without an error, in 3.20.11 and 3.21.10. A column with no declared type is typed by its first row, and text below a null there was read as null. Microseconds are stored and read back as milliseconds.

PostgreSQL was tried the same way and was slower: 9.6 s against 3.5 to 3.9 for the same capture, and 3:20 against 1:46 for `sakila-example` (`227b58687`).

## What is tied to H2 today

- **The SQL:** a DDL of 574 tables and 20 views, and 566 rule files, in H2's dialect. What differs in the queries is small and mechanical: `FETCH FIRST`, bracketed arms of a union, column lists on a derived table, `POSITION`, `SUBSTRING ... FROM`, `DATEDIFF`, case in `LIKE`, `TRUNCATE`, and generated columns in a primary key.
- **How a stage writes:** `MERGE`, stage tables that are local, temporary and without persistence, `TRUNCATE`, and a Java function bound by `CREATE ALIAS` (`GRAPHITRON_LEVENSHTEIN`). The spike translated or replaced each; none was judged as what we would write.
- **Reading while a capture writes.** `ReadSession` reads in one snapshot, H2's `SNAPSHOT` isolation, beside the capture's commits. SQLite has this for a file in its write-ahead mode; for a store in memory the spike used a temporary file instead.
- **Upkeep:** the statistics `GraphPartition` sets, and `SHUTDOWN COMPACT` on close.
- **The catalog.** SQLite has no comments, users, grants or `INFORMATION_SCHEMA`. The DDL has about 4,600 comments, which become the javadoc of the generated jOOQ classes and the published schema reference, and gates hold them to `meta_relation`. jOOQ's classes are generated through H2, in the spike too.
- **One process per store file.** H2's file lock is what says that another process holds a store, and what the reaper of old stores asks. SQLite lets several processes in.
- **What reads H2 itself:** the store console, the reader's own user and its statement timeout, `store.query`, `ViewReferences` over H2's stored view text and what is built on it (`StageRuleFiles.withViews`, `RelationLookup`), and the plan gates, which read H2's `EXPLAIN`.
- **The architecture's own rules.** `docs/architecture/explanation/fact-model.adoc` rests some rules on H2's planner: at most six tables in a join block, and partly those on views, `WITH` and unions. Others stand without it: grain, keys, ownership, anchoring into a table.

## The plan

**1. Find out whether the gain holds for a full store, on the spike's branch.** Nothing here goes to trunk. First bring the branch to today's trunk, then:

- Find what makes a capture slower as the store fills, by timing each rule in a store of 100 and of 800 graphs, and fix it in the rule or the statistics.
- Measure the memory outside the heap with the three limits set apart, and choose them.
- Measure `graphitron-model`'s and `graphitron`'s whole test suites, alone and two at a time, on both engines, and H2 as tightened by R1131.

*The change goes on* if, with the same facts out and against H2 as R1131 has then left it:

- two runs at once of the tests that pass on both engines take at least a quarter less memory together, and no more time;
- a `generate`, and a `graphitron:dev` round on a schema of 40 units, take at least a quarter less processor time.

Otherwise it stops here.

**2. Settle the questions below,** and put the answers into this plan, which is then reviewed again. The rules resting on H2 are measured again on SQLite first, so that question 3 is put with figures. Steps 3 to 5 are the outline it will fill in.

**3. Make trunk ready while it still runs H2:** the tests of R1304, the console, cache, statistics and plan tests it leaves alone because H2 is their subject, and every place above that asks H2 a question only H2 can answer, behind one that the store answers. Each is a change worth having if the switch is called off.

**4. Switch** the DDL, the rules, the connections, code generation and the gates in one change, with H2 gone from the build. No translator and no second engine is kept: two dialects would mean testing every rule twice.

**5. Say so to consumers:** the native library and where it is unpacked, and the store directory's new files.

## To be decided by Alf and Filip

1. **Is a native library acceptable in the Maven plugin and the language server?** The root pom gives "Pure JVM, no native libraries" as a reason for H2. `graphitron-lsp` already ships tree-sitter natives. Recommended: yes, if step 1 shows the gain.
2. **How does a process say it holds a store?** Recommended: a lock file of our own beside the store, so that what the reaper and a second session ask keeps its answer.
3. **Which of the store's rules stand, change or go?** Step 2 brings a list of every rule in `fact-model.adoc` and `modeling-discipline.adoc` that gives H2 as its reason, each measured again. Recommended: no rule changes before that list.

Where the comments live is already ruled (Alf, 2026-12-02): they move into the model's own relations, and a jOOQ generator of ours renders them. That is an open node of R876, and the switch waits for it.

## Tests

- *Step 1* is measured as above and recorded here, with the branch's commit.
- *The facts are the same:* every fact document's claims hold unchanged, and `sakila-example`'s generated sources are byte for byte those of the H2 build.
- *The store's lifetime:* `PersistentStoreTest`, `StoreReaperTest` and the two-process cases pass with their assertions as they are.
- *The gain is kept:* the capture of 40 units and the two builds at once are measured again on the finished change.

## Other solutions we've considered

- **Tighten H2 first.** R1131 works on it, and step 1 compares with it. Two findings there bear on this item: `graphitron-model`'s test fork fills its heap with statements H2 keeps parsed, so settings that hand memory back do nothing for it, and letting go of them means reaching into H2's private state or a fix in H2.
- **Keep the SQL in H2's dialect and translate it when read,** as the spike did. It costs a dialect layer for good, and the SQL in a rule file is then not what runs.
- **H2 for the tests and SQLite for `generate`,** each where it is best. Two engines to keep agreeing, and tests that do not run what ships.
- **Wait for H2.** 2.6.260 (December 2026) makes as much garbage as 2.5.250: 2,340 to 2,360 MB a capture on trunk, both of them.
