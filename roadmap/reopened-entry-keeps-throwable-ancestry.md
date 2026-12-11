---
id: R1260
title: "A held entry reopened beside a new one keeps throwable ancestry a single reading does not write"
status: Backlog
bucket: bug
theme: model-cleanup
depends-on: []
created: 2026-12-11
last-updated: 2026-12-11
---

# A held entry reopened beside a new one keeps throwable ancestry a single reading does not write

## Goal

A classpath entry's `code_throwable_supertype` rows are a function of the entry and the classpath it
was read on, whatever the store read before: a capture that reopens a held entry beside one the store
has never read writes the same ancestry rows as one reading of every entry, and a row the reading no
longer states is swept.

## Found

During R1255's `FirstReadingInsertTest` work. A store new to the test corpus captures
`scenarios/connection-producers` as one graph over every `ClasspathCorpus` entry but the scalar
one, then has the service entry's `store_source` stamp nulled (as a capture stopped before vouching
leaves it), then captures a second graph over every entry. The store then holds
`code_throwable_supertype` rows for eleven of the service corpus's exceptions with
`supertype_name = java.lang.Object` (`FilmLookupCheckedException`, `VerdictRefusedException` and
the rest) that a store reading every entry once does not hold. The staged path (`RuleText.ALWAYS_STAGE`)
leaves the same rows, so the cause is not the first-write insert.

What this item owes is why `ClassAncestry.ancestorsOf` answers differently by reading history (the
headers it resolves, or the platform entry's census, differing between the two readings is the
first suspect), and which answer is right: the relation's comment says `java.lang.Object` is a row
on every throwable, so the single reading may be the one missing rows.

Nothing changes a verdict today: the relation's only reader, `graphitron_outcome_entry_defect_rule.sql`,
compares supertypes with `RuntimeException`, `Error`, `IOException`, `InterruptedException`,
`SQLException` and a handler class, never `java.lang.Object`.
