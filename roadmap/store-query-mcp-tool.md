---
id: R776
title: "An agent cannot run SQL against the fact store, only the queries we anticipated"
status: In Progress
bucket: dx
priority: 2
theme: tooling
depends-on: []
created: 2026-08-21
last-updated: 2026-12-31
---

# An agent cannot run SQL against the fact store, only the queries we anticipated

## Goal

An agent can ask the *fact store* any question in SQL and get rows back in the tool's own answer. The fact store is the H2 database a `graphitron:dev` session captures the schema, the jOOQ catalog and the Java classes into, and the session's MCP server answers from it through a fixed set of tools, each a query somebody wrote in advance. An agent debugging a generator verdict has a question none of them asked, while 584 tables and views hold the answer.

Today the way to those is `store.console`: an agent gets the coordinates of a PostgreSQL-protocol port and must have `psql` and a shell to use it, and the port is off unless the developer started the session with it on. When this item lands the agent calls `store.query` with a statement, with nothing to install, enable or connect to. The console stays, for people and for results too large for a tool's answer.

R1310 "An agent can capture any Maven project's graph and ask about it, from any directory" rests on this: SQL is how its server is asked about several graphs at once.

## Decided

Alf, 2026-12-31, asked whether `store.query` may read a graph whose capture has not finished, if the answer names that graph: "I agree with allowing queries against a graph while it's being captured." The question put to him covered a capture under way and one that failed.

## What the tree already has

- Every reader the store mints is already limited. `GraphitronModelStore.reader(ReadBudget)` connects as `GRAPHITRON_READER`, a user the store's DDL creates with `SELECT` on the schema and nothing else.
- `StoreReader` gives one snapshot transaction per answer, on a connection of its own, and aborts a statement that overruns its `ReadBudget` (`StoreAnswer.OutOfBudget`).
- `StoreReader.readStoreWide` reads across graphs and does not ask whether a graph's capture has finished; `read(graphName, ...)` does, and answers `StoreAnswer.Unfinished`.
- `store.console` and its section in `docs/manual/how-to/mcp-agent-context.adoc`.
- No door takes SQL as text; every read today is a jOOQ query in this codebase.

## What was measured

2026-12-30, through today's `StoreReader` on a store built from today's DDL.

Refused by the grant: `INSERT`, `UPDATE`, `DELETE`, `DROP TABLE`, `CREATE TABLE`, `CREATE LINKED TABLE`, `CREATE USER`, `SCRIPT`, `FILE_READ`, `CSVREAD`, `CSVWRITE`, `LINK_SCHEMA`, `CANCEL_SESSION` and `SHUTDOWN`. Readable: every relation, `information_schema`, and `EXPLAIN`.

**The grant is not enough once the SQL comes from outside.** It limits what a statement does to the schema, not to the session or the user. Four things got through:

- `SET PASSWORD 'x'` changes the readers' shared user, and no reader can connect to that store again.
- `SET QUERY_TIMEOUT 0` removes the reader's budget for every later statement; a query that should have been aborted after two seconds then ran until its process was killed.
- `SELECT 1; SET QUERY_TIMEOUT 0` does the same. H2 runs every statement of the text and answers with the first one's rows.
- `SELECT ... FOR UPDATE`, also inside a subquery or a `WITH`, takes locks, and a capture writing the same relation meanwhile fails on its lock timeout.

Three checks before running close them:

- H2's `org.h2.util.ScriptReader` counts the statements in a text, reading quotes, `$$` and comments correctly; `h2` is already a compile dependency of `graphitron-model`.
- A prepared statement's `getMetaData()` is null for everything that returns no rows, `SET`, `COMMIT`, `CREATE LOCAL TEMPORARY TABLE` and `EXECUTE IMMEDIATE` among them, and is known before anything runs.
- `FOR UPDATE` returns rows, so neither of those sees it. It is the only locking clause this H2 has: `FOR SHARE`, `FOR KEY SHARE`, `FOR NO KEY UPDATE` and `WITH RS` do not parse. The two words side by side, outside quotes and comments, occur in no other statement that returns rows.

## Implementation

**`StoreQueryReader`, in `graphitron-model`,** minted by `GraphitronModelStore.queryReader(ReadBudget)` and holding one method, `query(String sql, int maxRows)`. It connects as the user every reader has and runs in the same snapshot transaction, which it shares with `StoreReader` rather than restating. A type of its own, so that no holder of a `StoreReader`, the language server's among them, is handed a way to run SQL from outside, and `StoreReader` keeps its claim that its two doors are all it has. Before running it refuses, each with its reason: a text that is not exactly one statement; a statement that returns no rows; and `FOR UPDATE`. The grant still refuses the rest. The first and third are filters on the text, kept by hand in `ReaderSql`, because nothing H2 offers answers them; it steps over quotes and comments first, and a text whose quotes or comments do not close is refused. The answer is a sealed type of its own, carried as the value of `StoreAnswer.Answered`, so `StoreAnswer` gains no arm:

- *Rows:* the column names and types, the rows as lists in column order (two columns may share a name), whether more rows were left, and the graphs whose capture is unfinished or failed, read in the same snapshot.
- *Refused:* one of the three checks, or the database's own message for SQL it will not run. A mistake in the agent's SQL is an answer to the agent and not a defect here, which is where it differs from `StoreReader`, whose failures propagate.

It fetches one row more than asked for to know whether any were left. `OutOfBudget` stays as it is.

The unfinished graphs are named rather than refused. The database cannot tell a question about one graph from one about the store, and with ten graphs in a store a single failed capture would otherwise close the tool for all of them.

`docs/architecture/explanation/fact-model.adoc`, in the paragraph "No reader assumes deletion is deferred", has a graph's read refused while its capture is unfinished. It gains the exception in the same change, after the sentence on the door that reads the store whole:

> SQL that comes from outside is answered even where a graph's capture is unfinished, since the store cannot tell which graphs it is about; the answer names every such graph beside its rows.

`StoreWideReadCensusTest` scans for this door too, and lists `StoreQueryTool` as its one caller with the reason.

`StoreReader`'s javadoc says a commit is safe because its user holds `SELECT` and nothing else. That holds for queries written here and not for SQL from outside, and is reworded to say which.

**`StoreQueryTool` in `graphitron-mcp`,** beside `ExecuteTool`, always registered; without a store it refuses as the other store-backed tools do. It takes `sql` and an optional `limit`, and answers `{status, columns, rows, rowCount, truncated, unfinishedGraphs}`. The first line of the text says how many rows there are and whether more were left. A refusal is `status: invalid` with the reason; an overrun answers as the other tools' do. `limit` defaults to 100 and is capped at 1000. An answer also stops at 100,000 characters, since a few rows of the store's longer texts can outweigh many of its keys, and says it was truncated.

`DevMojo` mints its reader beside `mcpStore` and `mcpHandles`, so a slow query holds up no other tool.

**Teaching it.** The tool's description says that `information_schema.tables` and `information_schema.columns` carry each relation's meaning in `remarks`, that identifiers there are upper-case, that rows of every graph are visible so a question about one filters on `graph_name`, and that relations change between graphitron versions. In `instructions.txt` the line "Anything these cannot ask, in SQL: `store.console`" names `store.query` instead, and the console for results too large for an answer.

**Where this departs from the plan as approved.** `ScriptReader` was to count the statements. It does not know the backquoted names H2's own parser accepts, so a lone `'` inside one hides what follows: it counts ``select 1 as `'`; set query_timeout 7; -- '`` as one statement, which H2 runs as two. And a JDBC escape, `FOR {fn UPDATE}`, locks rows without the two words standing side by side. `ReaderSql` therefore does the counting too, in the one scan that finds `FOR UPDATE`, and refuses backquotes, braces and `$$` outside quotes and comments, none of which a query over the store needs.

## User documentation (first-client check)

The section `store-console` of `docs/manual/how-to/mcp-agent-context.adoc` opens with this, and the tool table gains its row:

> **Ask the fact store a question nobody anticipated.** `store.query` takes one SQL statement that reads, and answers with `columns` and `rows`, from the same facts every other tool uses. There is nothing to turn on. It cannot change the store: a statement that writes, changes the session or locks rows is refused with the reason.
>
> To find a relation, ask the store: `SELECT table_name, remarks FROM information_schema.tables WHERE remarks LIKE '%@service%'`.
>
> An answer holds 100 rows unless you pass `limit`, and 1000 at most. Check `truncated` before concluding that something is not there, and `unfinishedGraphs` before trusting rows of a graph that is being captured. For a larger result, use the console.

## Tests

`graphitron-model`, `StoreQueryReaderTest`:

- A `SELECT`, a `WITH`, a `VALUES`, an `EXPLAIN` and a query over `information_schema` answer with rows; two columns of one name both survive.
- Each statement listed as refused under "What was measured" is refused, and the store is unchanged.
- Each of the four that got through is refused without running, the second statement of a pair and a nested `FOR UPDATE` included. Afterwards a new reader connects, the budget still aborts a runaway query, and a write by the store's owner succeeds. A `;` and the words `for update` inside a string, a quoted name and a comment are not refused, and an unclosed quote is.
- One row more than `maxRows` is reported as more left, and exactly `maxRows` is not.
- A graph with an unfinished capture and one with a failed capture are both named, beside rows (in `StoreReaderTest`, which has such graphs).

`graphitron-mcp`:

- `GraphitronMcpServerTest`: rows, a refusal, wrong SQL, the default and capped `limit`, and an answer cut at the character limit, on structured content.
- `StoreOutOfBudgetTest`: an overrun fails the call.
- `ServerInstructionsTest` covers the new tool in the instructions and the manual's table as it stands, its size ceiling included.

## Out of scope

- Writing, in any form. An agent that wants other facts changes the schema and has it captured.
- Paging and cursors. An agent narrows its query or uses the console.
- The console.

## Other solutions we've considered

- **`store.console` alone.** It needs `psql`, a shell and a session started with it, and R1310's server offers no console.
- **Wrapping the text in `SELECT * FROM (...)`,** which refuses a second statement without counting. It loses the order of the rows, refuses columns that share a name, and lets a nested `FOR UPDATE` through.
- **Refusing while any graph is unfinished,** as `read(graphName, ...)` does for its one graph; see Decided.

## Architect consult

Consulted 2026-12-30 on this revision. It found that naming unfinished graphs departs from the page above (since ruled on, under Decided), that a third door on `StoreReader` would hand SQL from outside to every holder (now a type of its own), that the census test would not see the door, and that the text check on `FOR UPDATE` is a hand-kept filter and must say so: all taken. It asked for more statements to be measured; they are in the lists above.

Consulted 2026-12-31 on the implementation, before handover: the plan had to say that the statement count is a hand-kept filter too, and the manual which characters are refused; both taken. It found the reader's own type, its shared transaction and the fact-model exception as planned.

## Reviewer findings

Round 1, Spec → Ready review (session_01WkW2JErmufMqqybPxtLDkm), 2026-12-31: sign off.

An agent gets rows for any SQL it can write, in the tool's own answer, with nothing to enable. The plan extends the readers the store mints and closes, before running, what the grant lets through; statements beyond the plan's lists, tried on today's store, found no further way past the grant, the three checks and the budget.

Non-blocking: `ScriptReader` counts `SELECT 1; -- done` as two statements unless told to skip remarks (`setSkipRemarks(true)`), so a trailing comment belongs among the cases that are not refused.
