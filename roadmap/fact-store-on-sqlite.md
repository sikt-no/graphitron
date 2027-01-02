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

The first step below asked whether the gain holds on today's trunk, for a `generate` and for the tests, whose stores hold many schemas at once. It does, one figure still owed: a whole `graphitron:dev` round.

## Why

Several builds and sessions at once are how we work, and they compete for four to eight cores and for memory. H2 is written in Java: planning and running a statement leaves garbage on the heap. On trunk, a capture of a schema of 40 units leaves about 2,300 MB, of which 37% is H2 planning statements and 35% is H2 running them, while the store it builds is under 90 MB of live heap.

## What was measured on today's trunk, 2027-01-02

The spike, which runs the store on SQLite through a layer that translates our SQL as it is read, was moved to trunk at `492eda3df`: `spike/sqlite-fact-store` (`8cb5cdec1`, and `192b66dff` with the mended `UPPER` below; not for trunk). H2 is 2.6.260 on the same code. Four cores, 16 GB.

*Two runs at once,* each its own checkout, the time until both are done and the memory the two took from the machine:

| | H2 | SQLite |
|---|---|---|
| `graphitron-model`'s tests | both killed after 3:17, out of memory at 12.7 GB | 8:43, 8.6 GB |
| `graphitron`'s tests | 10:08, 8.2 GB | 4:50, 4.7 GB |

*One run,* the time, the processor time and the test process at its largest:

| | H2 | SQLite |
|---|---|---|
| `graphitron-model`'s tests | 10:41 and 11:37, 39 min, 7.0 GB | 5:39 and 6:11, 16 min, 4.2 and 5.2 GB |
| `graphitron`'s tests | 5:34 and 5:43, 17 min, 4.2 and 4.5 GB | 2:28 and 2:52, 8 min, 2.7 and 2.9 GB |
| `sakila-example`'s thirteen generations, as Maven runs them | 4:54 and 4:23, 431 and 371 s | 1:59 and 1:58, 187 and 186 s |
| First capture of 40 units in a process | 13.3 and 14.0 s, 34 s | 8.5 and 8.6 s, 21 s |
| The same again, warm | 4.0 to 5.0 s, 7 to 11 s | 1.9 to 2.3 s, 3 to 5 s |
| Garbage of a warm capture | 2,350 MB | 313 MB |

The heap is what the poms allow, 6 GB and 4 GB, except SQLite two at once, which had 1 GB and 2 GB. H2's `graphitron-model` run does not fit in 3 GB.

**The facts are the same.** Every claim of the fact documents holds, 990 tests, and `sakila-example`'s 2,415 generated files are byte for byte those of the H2 build. `graphitron`'s 3,358 tests pass but one, a list of system properties read, which the spike adds to. An outbox test failed once of four runs, when two runs shared one PostgreSQL database; it was not looked into. Of `graphitron-model`'s 1,798, 135 fail, listed below. The tests of the other modules were not run again.

**Row by row,** every table of the store read out of both engines after the same captures: 400 of the fact documents, 1,503,926 rows in 549 tables, and a schema of 40 units captured three times, 57,000 rows. Timings, the store's stamp, dates, and the paths of the two checkouts are left out. Three rows differed, and it was a fault no test found: SQLite's own `UPPER` and `LOWER` fold ASCII alone, so `SPRÅK` came out `SPRåK`. The DDL folds on 33 lines and the rules in 35 files. With functions of ours in their place no row differs, and a round takes no longer. The dates left out hid the fault in `JavaSourceFactsTest` below.

**The 135 tests that fail,** by cause:

| Tests | Cause |
|---|---|
| 93 | Ask H2 itself: `store.query` in H2's SQL (`StoreQueryReaderTest`, 50), the console (18), `RelationLookupTest` (11), settings, statistics, cached statements and system tables (14) |
| 10 | Assert H2's wording, `MERGE` where the spike says `UPDATE` (R1304) |
| 8 | Read plans, `CaptureGraphReadsTest`'s known finding among them |
| 5 | Gates that read a rule as a view (R1314) |
| **14** | **The store's lifetime:** `PersistentStoreTest` 7, `StoreReaperTest` 3, `GraphitronModelStoreTest` 3, `FactGraphsTest` 1. The spike has neither the lock of question 2 nor a reaper that knows its files |
| **2** | **`JavaSourceFactsTest`: unchanged files are hashed again.** The driver reads a timestamp back to the millisecond, H2 to the microsecond, so a file read just after the session began counts as read before it |
| **3** | `WarmStartRefreshTest`: what a warm capture analyses and writes. Not looked into |

The last three rows are behaviour and not wording; each is to hold after the switch.

**It does not slow as the store fills.** 480 documents in one store, one thread: each 120 took 54 to 55 s after the first. `RulePlanGateTest`'s question, whether a capture's statement reads another graph's rows, was carried over (`CaptureGraphReadsTest` on the branch). It reads the searches off `EXPLAIN QUERY PLAN` and the whole reads off `EXPLAIN`'s program, the plan naming a table by its alias alone. It finds about twenty tables read whole where H2's plans do not, each likely mended by naming the graph by parameter; together all that grows cost 1.6 s over those 120 documents, so they are left.

**jOOQ's parser serves.** `ViewReferences` and `ViewComplexityTest` parse with jOOQ and not with H2, and it reads all 20 views and 566 rules in SQLite's spelling. What depended on H2 was `ViewReferences` knowing a relation by the schema H2 writes before it. Looking the name up among the store's relations instead gives the same relations for all 586 (R1314).

## What was measured before

A spike in December 2026 ran the store on SQLite: `b2e8d302e`, from trunk at `e2f46828d`. The figures are both on that code, on four cores, unless said.

*One schema in a store,* as `generate` and `dev` have it. 40 units, captured four times in one JVM, 3 GB heap unless said. These are the first try's; the trimming left time and garbage as they were and brought the process to 477 MB:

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

| | Heap allowed | Process at its largest | Time |
|---|---|---|---|
| H2 | 5 GB | 5.4 GB | 7:49 |
| H2 | 1.5 GB | 2.1 GB | 11:32 |
| SQLite, first try | 5 GB | 2.7 GB | 12:10 |
| SQLite, trimmed 2027-01-02 | 3 GB | not kept | 4:46 |

The 4:46 was taken before the second of the two statements below was mended and with the larger page cache.

*`graphitron-model`'s test suite,* four threads:

| | Stores per catalog | Heap allowed | Process at its largest | Time |
|---|---|---|---|---|
| H2, trunk at `36e6aa2f3`, 1,796 tests | 3 | 6 GB | 7.3 GB | 11:00 |
| H2, the same | 1 | 3 GB | out of heap after 457 tests | |
| H2, the spike's base, 1,493 tests, December | 3 | 6 GB | not kept | 6:38 |
| SQLite, 1,493 tests | 3 | 1 GB | 3.6 GB | 5:23 and 5:28 |
| SQLite, 1,493 tests | 1 | 1 GB | 3.1 GB | 6:28 |

The SQLite runs have 94 failing tests, some of which may stop early; the 805 facts all hold in each.

**What the trimming was.** The first try slowed as the store filled: the last third of the documents took 1.8 times as long as the first. Every part now takes 33 to 36 s. Three things were wrong, all ours:

- **The planner's statistics described a store of one graph.** All 683 indexes led by the graph's name said that one graph holds every row, so SQLite read whole tables. The statistics are now scaled to a store of a hundred graphs. A store of one is no slower for it.
- **Two statements built a result for every graph,** a view or a joined subquery on the right of a `LEFT JOIN`, matched to the graph through another table. H2 carries the graph's name into it and SQLite does not. Each now names its graph by parameter, which changes no answer.
- **64 MB of page cache and 256 MB of mapped file per connection** gained nothing. They are gone.

**What is left.** The memory outside the heap is mostly statements kept prepared: 28 KB each, in up to 122 connections to 50 stores, and about 2 MB for each connection besides. How many to keep is ours to choose: 500 instead of 5,000 took twice the time. Of a capture's time 44% is now SQLite's and about 40% jOOQ's Java, 8.5% of the whole being `DefaultExecuteContext.type` reading each statement's text to tell its kind.

## What the spike showed beyond that

- **The facts are the same.** All 805 fact documents held, `graphitron`'s and `sakila-example`'s tests passed, and no generated file differed.
- **It needs planner statistics, and the right ones.** Without them one defect rule took 310 s on `sakila-example`. With statistics shipped as a resource it took 0.1 s. `ANALYZE` after each capture cost more than it gave, since it makes SQLite prepare every statement again.
- **94 of `graphitron-model`'s 1,493 tests failed,** 5 in `graphitron-lsp`, 4 in the plugin and a few in `graphitron-mcp`. Those read were about H2's wording, plans, system tables or console, or about what the spike left out. None was a wrong fact. R1304 is about the first kind. After the trimming only `graphitron-model`'s tests were run again, the same 94 failing, and `sakila-example` was generated and compiled, its 2,303 files as many as before but not compared.
- **The driver is native code.** `sqlite-jdbc` is 12.4 MB against H2's 2.7, with libraries for Linux (musl too), macOS, Windows and FreeBSD, unpacked to a temporary directory when loaded. SQLite translated to pure Java was 15 to 25 times slower in a small test.
- **jOOQ has traps on SQLite.** `listAgg`'s separator is rendered as a second sort key, without an error, in 3.20.11 and 3.21.10. A column with no declared type is typed by its first row, and text below a null there was read as null. Microseconds are stored and read back as milliseconds.

PostgreSQL was tried the same way and was slower: 9.6 s against 3.5 to 3.9 for the same capture, and 3:20 against 1:46 for `sakila-example` (`227b58687`).

## What is tied to H2 today

- **The SQL:** a DDL of 574 tables and 20 views, and 566 rule files, in H2's dialect. What differs in the queries is small and mechanical: `FETCH FIRST`, bracketed arms of a union, column lists on a derived table, `POSITION`, `SUBSTRING ... FROM`, `DATEDIFF`, case in `LIKE`, `TRUNCATE`, and generated columns in a primary key.
- **How a stage writes:** `MERGE`, stage tables that are local, temporary and without persistence, `TRUNCATE`, and a Java function bound by `CREATE ALIAS` (`GRAPHITRON_LEVENSHTEIN`). The spike translated or replaced each; none was judged as what we would write.
- **Reading while a capture writes.** `ReadSession` reads in one snapshot, H2's `SNAPSHOT` isolation, beside the capture's commits. SQLite has this for a file in its write-ahead mode; for a store in memory the spike used a temporary file instead.
- **Upkeep:** the statistics `GraphPartition` sets, and `SHUTDOWN COMPACT` on close.
- **The catalog.** SQLite has no comments, users, grants or `INFORMATION_SCHEMA`. The DDL has about 4,600 comments, which become the javadoc of the generated jOOQ classes and the published schema reference, and gates hold them to `meta_relation`. jOOQ's classes are generated through H2, in the spike too.
- **One process per store file.** H2's file lock is what says that another process holds a store, and what the reaper of old stores asks. SQLite lets several processes in, and answers the same question another way (below).
- **What reads H2 itself:** the store console, the reader's own user and its statement timeout, `store.query`, `ViewReferences` over H2's stored view text and what is built on it (`StageRuleFiles.withViews`, `RelationLookup`), and the plan gates, which read H2's `EXPLAIN`.
- **The architecture's own rules.** `docs/architecture/explanation/fact-model.adoc` rests some rules on H2's planner: at most six tables in a join block, and partly those on views, `WITH` and unions. Others stand without it: grain, keys, ownership, anchoring into a table.

## The plan

**1. Find out whether the gain holds on today's trunk, on the spike's branch.** Done but for two things: a `graphitron:dev` round measured whole rather than as its capture, and how many prepared statements a connection keeps, which is still 5,000. Nothing here goes to trunk.

*The change goes on* if, with the same facts out and against H2 as R1131 has then left it:

- two runs at once of the tests that pass on both engines take at least a quarter less memory together, and no more time;
- a `generate`, and a `graphitron:dev` round on a schema of 40 units, take at least a quarter less processor time.

The first is met: 43% less memory and half the time for `graphitron`, and for `graphitron-model` H2 does not finish. So is the second for a `generate`, with 50 to 57% less processor time; a round's capture takes about half. R1131 is still at work, so what H2 costs is measured again when it is done.

**2. Settle the questions.** Done on 2027-01-02, with the rules measured again; what is proposed for each rule is still to be signed off. Steps 3 to 5 are the outline to be filled in, and the plan is then reviewed again.

**3. Make trunk ready while it still runs H2:** the tests of R1304, the console, cache, statistics and plan tests it leaves alone because H2 is their subject, and every place above that asks H2 a question only H2 can answer, behind one that the store answers. Each is a change worth having if the switch is called off.

**What the switch must settle,** found by a review of the spike on 2027-01-02:

- **Statistics.** The planner needs them, one rule taking 310 s without, and the spike ships them as a file of 1,231 lines. A line for an index that is gone is skipped in silence, and an index with no line goes unnoticed. The switch brings the command that writes the file anew, and a test that fails when the file and the schema's indexes disagree.
- **Types.** SQLite takes any value in any column unless the table is `STRICT`, and a `STRICT` table knows neither `VARCHAR` nor `BOOLEAN`. Recommended: `STRICT` throughout, and a check that a boolean is 0 or 1. Its cost is not measured.
- **Time.** Timestamps read back whole, by reading the text and not through the driver's conversion.
- **Letters.** `UPPER` and `LOWER` of our own on every connection, and a test with a letter outside ASCII. A tool that opens the file without them folds ASCII alone.
- **A machine that stops.** The spike sets `synchronous=OFF`, which can leave a damaged file after a power cut, though not after a killed process. `NORMAL` cost nothing that could be measured, 766 to 825 ms a round against 771 to 842. Recommended: `NORMAL`, and `PRAGMA quick_check` when a kept store is opened, 70 ms at 40 units, a store that fails it made anew.
- **Waiting.** `busy_timeout` is 1 ms in the spike. What it should be follows from whether a second process is let in.
- **Memory outside the heap.** `-Xmx` does not bound it: a test fork of three stores took 3.9 GB with a heap of 1 GB. Kept statements are some of it and worth their place: over 160 documents 5,000, 1,000 and 300 of them took 822, 653 and 584 MB, and 76, 159 and 157 s. Nothing bounds it yet; `PRAGMA hard_heap_limit` is there to be tried. What holds the rest is not known.

**4. Switch** the DDL, the rules, the connections, code generation and the gates in one change, with H2 gone from the build. No translator and no second engine is kept: two dialects would mean testing every rule twice.

**5. Say so to consumers:** the native library and where it is unpacked, and the store directory's new files.

## The three questions, answered

**1. A native library is acceptable in the Maven plugin** (Alf, 2027-01-02), once the port in pure Java was tried. It was, and it does not serve. `sqlite4j` 3.54.1.1 is SQLite compiled to WebAssembly and on to Java bytecode, with the same JDBC driver around it; the spike ran on it with its package names changed. Captures of 5 units in one JVM:

| | H2 | sqlite-jdbc | sqlite4j |
|---|---|---|---|
| First | 32.9 s | 9.3 s | 58.2 s |
| Third | 7.1 s | 1.2 s | 9.2 s |
| Process at its largest | 571 MB | 452 MB | 753 MB |

It has no write-ahead mode, and it does not write to the file: the database lives in memory inside Java, and reaches the disk only when copied there by `backup to`. Two processes each see their own. So a store kept from one `graphitron:dev` to the next would be a copy we made ourselves. The driver is the same code, so changing to it later is a change of package names, should it grow faster.

**2. SQLite says itself that a process holds a store** (Alf asked, 2027-01-02), so no lock file of ours is needed. In the write-ahead mode every open connection holds a lock the operating system gives back when the process dies, and leaving that mode needs the store alone: `PRAGMA journal_mode=DELETE` answers `SQLITE_BUSY` while anybody has it open. Tried with two processes: an idle holder is seen, a finished and a killed one are not, and asking takes about 3 ms. Our own connections count as holders, which is what the reaper wants.

It follows that a second session need not fall back to a store in memory, as it must on H2: it read and wrote the held store in the trial. Recommended: keep one process a store in the switch, by asking this at the open, and take sharing as an item of its own, since two captures at once sweep the same rows. Not tried: two processes that open at the same instant.

**3. Any of the store's rules may change, on measurement** (Alf, 2027-01-02). What follows is each rule of `fact-model.adoc` that gives H2 as a reason, measured on both engines on 2027-01-02: made-up tables of 20,000 rows and ten graphs, medians. Times are H2's, then SQLite's.

| Rule | H2 | SQLite | Proposed |
|---|---|---|---|
| At most six tables in a join | prepare 0.46 ms at six, 3.3 at seven | 0.06 at six, 0.09 at seven, 0.37 at twelve; no step | The reason goes. Keep a bound only if wide rules are harder to read |
| A union at most one deep, little nesting | 163 KB kept for 32 arms; 265 KB at eight levels | 28 KB; 3 KB | The reason goes |
| No view reads a view | 0.1 ms to prepare six layers, which may leave work for the run | 93 ms at six layers, refused at seven: at most 64 tables in a join | **Stands, more strongly** |
| No common table expression | costs as a view named as often, 60 ms | the same by default, 13 ms; 9 ms with `MATERIALIZED` | Stands on its own ground, a shared set being a fact to store |
| A filtering table goes into `EXISTS` | 26 ms, the join 15 | 3.2 ms, the join 3.1 | Goes as a rule of cost; either form |
| A recursion needs a guard | `UNION` stopped on a cycle in 2.6.260 | stopped | Goes where `UNION` is used. The page is out of date for H2 too |
| A window or aggregate view is not read per row | 3,240 ms for 200 rows, 43 joined | 31 ms, 4 joined | Stands, as advice |
| An anti-join against a costly view needs it stored | 591 ms | 1 ms | The reason goes |
| No join on an expression | no difference here: 549 and 568 ms | 2.4 and 2.3 ms | The reason goes; the page's case was not rebuilt |
| A recursive step names no view | 22 ms | 7 ms | Stands, as advice |
| Repeat timings only with reuse turned off | needed | SQLite keeps no results | Goes |
| `EXPLAIN` without running misleads | so the page says | the plan is fixed when prepared | Goes |
| Store an index for every join | 3,908 ms without a key | 1.9 ms, SQLite builds one for the query | Stands, no longer a cliff |
| Name an equality to every table it holds for | 614 ms named once | 2.0 ms | The reason goes |
| `ANALYZE` commits, so it cannot run in a capture | so it did | rolls back with the rest | Goes. Statistics still matter: see the first try |
| Stage and merge, never mark every row | marking writes 33 MB more file for 100,000 unchanged rows | no faster on real captures, and three to thirteen times as much written (below) | **Stands** |
| `LOCAL` on a temporary table | rows shared otherwise | always the connection's own | Goes |
| No materialized views | broken in H2 | SQLite has none | Stands |
| A cascade wins over `SET NULL` on one row | yes | yes | Stands |

**Mark and sweep was tried on the real captures** (Alf asked, 2027-01-02), since staging came of H2 writing marks badly. In a throwaway copy of `RuleText`, its one-relation case, 266 of the 951 fills of a round, wrote each rule straight into its relation with a mark and swept what lacked it. An unchanged schema, read again:

| | Staged, as today | Those 266 marked |
|---|---|---|
| 40 units, all statements | 535 ms | 553 ms |
| 40 units, bytes written | 0.5 MB | 1.4 to 2.6 MB |
| 400 units, all statements | 4.0 s | 4.2 s |
| 400 units, a round | 4.9 to 5.4 s | 5.2 to 5.6 s |
| 400 units, bytes written | 1.3 MB | 17 MB |

Staging is not where the time is. At 40 units, emptying, pruning, comparing and merging are 23% of it, and running the rules, with what they fill, 68%. A mark replaces a temporary row by a stored one, rewritten each round. The rows left are the same either way, 57,000 compared one by one. The mark is written on every row, unchanged or not, since that is what a sweep needs. It would also say that every relation changed, where `WriteTimes.takeChanged` now tells which did, and R857 needs that to skip rules whose inputs stood still, which is where the 68% can go. And two rows of one key from a rule fail in a stage table, where an upsert keeps the last in silence. A first capture, a `generate`'s, inserts most rules directly and is not touched by either.

Two things SQLite does allow here: a deferred foreign key, so a supertype need not be written before its subtypes, which H2 refuses; and one sweep that is slow for a reason of its own, `graphitron_fetcher`'s, 0.5 s of the 4.0 at 400 units, its `EXISTS` naming no graph and so finding no key.

An unchanged round still writes about 0.5 MB, and none of it is facts: the log holds pages of `store_graph_write_stage`, `store_graph_write`, `store_graph_capture_position` and `store_graph_progress`, the store's own timings and progress.

**The store's file,** in MB, one schema captured again and again in one open store:

| | H2, 40 units | SQLite | H2, 120 units | SQLite |
|---|---|---|---|---|
| Empty | 2.6 | 12.4 | 2.6 | 12.4 |
| After one capture | 39 | 22 and a log of 6 | 110 | 42 and a log of 16 |
| After twelve | 113 | 23 and 6 | 355 | 42 and 16 |
| Closed | 4.8, compacted | 23 | 11, compacted | 42 |

SQLite's file stands still while in use, where H2's grows with every round, and is four to five times H2's once closed. It is that large empty because each of 585 tables and 1,248 indexes takes a page of 4 KB at least. `VACUUM` and smaller pages gain next to nothing. Compressed it is about a seventh.

On the store's own rules: preparing all 566 once takes 1,181 ms on H2 and 290 ms on SQLite, the slowest 63 ms and 13 ms. The 71 rules joining seven tables or more take 12 ms each on H2 and 1.7 on SQLite.

What does not rest on the engine is untouched: grain, keys, ownership, anchoring into a table, a shared fact stored by its owner. The pages change with the switch and not before, since H2 is what runs until then; each change is Alf's and Filip's to sign off.

Where the comments live is already ruled (Alf, 2026-12-02): they move into the model's own relations, and a jOOQ generator of ours renders them. That is an open node of R876, and the switch waits for it.

## Tests

- *Step 1* is measured as above and recorded here, with the branch's commit.
- *The facts are the same:* every fact document's claims hold unchanged, and `sakila-example`'s generated sources are byte for byte those of the H2 build.
- *The store's lifetime:* `PersistentStoreTest`, `StoreReaperTest` and the two-process cases pass with their assertions as they are.
- *The gain is kept:* the capture of 40 units and two test runs at once are measured again on the finished change.

## Other solutions we've considered

- **Tighten H2 first.** R1131 works on it, and step 1 compares with it. Two findings there bear on this item: `graphitron-model`'s test fork fills its heap with statements H2 keeps parsed, so settings that hand memory back do nothing for it, and letting go of them means reaching into H2's private state or a fix in H2.
- **Keep the SQL in H2's dialect and translate it when read,** as the spike did. It costs a dialect layer for good, and the SQL in a rule file is then not what runs.
- **H2 for the tests and SQLite for `generate`,** each where it is best. Two engines to keep agreeing, and tests that do not run what ships.
- **Wait for H2.** 2.6.260 (December 2026) makes as much garbage as 2.5.250: 2,340 to 2,360 MB a capture on trunk, both of them.
