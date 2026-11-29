---
id: R1214
title: "The dev loop's watcher rounds take turns on the session store"
status: Ready
bucket: bug
priority: 1
theme: tooling
depends-on: []
created: 2026-11-29
last-updated: 2026-11-29
---

# The dev loop's watcher rounds take turns on the session store

`graphitron:dev` should run one round at a time over its session store, so a save made while a build writes classes ends in a round that succeeds. Today it can fail on every round until the developer stops saving and building at once.

The session store has one connection, which is one H2 session and so one transaction. The dev loop watches three corpora, the schema, the classpath and the Java sources, and each watcher runs its round on a debounce thread of its own. Nothing made those rounds take turns, and the comment on the store said none holds a transaction, which is false: a capture runs its whole round in one. Seen in FS opptak, two rounds overlapped. The classpath round's class-file sweep deleted the nested jOOQ `$...Path` classes the save's round had just admitted, the delete cascaded to their class rows, and the save's round failed on their read slots (`code_read_slot`, `Personkompetanse$PersonkompetansePath`). Commits and rollbacks also crossed threads. A failed round leaves its stamps empty, so the next round reads everything again and is the longest, and while saves and builds keep overlapping the loop never recovers. A round run alone repairs the store.

The fix: every round, the compile-facts write beside them included, takes one lock before it writes, and the comments on the store and on the debounce executor say what holds. A `DevMojoTest` case holds a classpath round open over a catalog with nested path classes, fires a save's round beside it, and checks that the save's round waits, that neither fails, and that the nested class is held after both.

Landed on Alf's go 2026-11-29 as a critical regression; Spec→Ready review waived, In Review→Done review owed.

## Reviewer findings

In Review → Done review (session_01WkW2JFMjSM4jKNxwpbRGNE), 2026-11-29: rework, question 1.

1. The delivery also moves the MCP server's tools off the writer's connection onto a reader of their own (`GraphitronMcpServer.Handles.reading`, `DevMojo.mcpHandles`, one read transaction per call under `MCP_READ_BUDGET`, out-of-budget now a tool result), evidenced by `ReadingHandlesTest`. That is sound and has the same root cause, but the body does not mention it. State it in the body as part of the fix, with its test, so the contract matches what shipped.
2. The false claim this item corrected on the store survives in `GraphQLRewriteGenerator`'s constructor javadoc ("none of them holds a transaction"). Correct it there to match `DevMojo.storeFor`. Also revisit `StoreReader`'s class javadoc, which still calls MCP-on-the-writer's-connection "safe so far" because the server is turn-based.
3. Add the one-line "shipped at a878c8e9d3" note (plus the follow-up sha).

Question 2 is satisfied: `DevMojoTest.roundsOverTheSessionStoreTakeTurns` fails without the lock and pins the nested-path-class survival the goal names.
