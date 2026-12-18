---
id: R1245
title: "A self-referencing foreign key joins in the direction the path walks it"
status: Backlog
bucket: bug
theme: codegen-correctness
depends-on: []
created: 2026-12-08
last-updated: 2026-12-18
---

# A self-referencing foreign key joins in the direction the path walks it

## Goal

A hop over a self-referencing foreign key, such as `category.parent_category_id` back to
`category`, joins in the direction the path walks it: from child to parent for a field that follows
the key, and from parent to children for one that follows it in reverse. Today a catalog foreign key's
join is rendered as `.onKey(Keys.<CONSTANT>)` (`render/JoinFragments.emitKeyedJoin`), and between two aliases of one table jOOQ resolves that constant in the
key's forward direction whichever way the hop goes, so a reverse hop reads the parent where it
should read the children, silently.

Seen while making handed paths lift on the record's primary key: a handed `children` sent through the
parent's own join came back empty, which the classifier now avoids by keying such a path off the
record's primary key (`FieldBuilder.leavesByPrimaryKey`). The same rendering is still reached by a
selected parent whose first hop is a self-referencing key walked in reverse with a condition on it,
and by any join fragment that renders a reverse self-referencing hop through the key's constant.

The lift's half has landed: every hop `emit/LiftEmitter.hopJoin` emits joins on the store's column
pairs, naming the alias it leaves from, pinned by
`LiftReachExecutionTest.aStepFromATableToItselfWalksTheWayTheStoreOrientsIt`. The walk's renderer is
what remains.

## Plan

A reverse hop over a self-referencing key renders explicit column equalities, departure's referenced
columns against arrival's referencing columns, as the name-matched arm already does, or names the
direction to jOOQ; which one is decided when the item is taken up. An execution test follows
`Category.children` and `Category.parent` through each renderer that can meet the hop, selected and
handed, with and without a condition, and fails on today's rendering first.
