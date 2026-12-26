---
id: R1305
title: "A capture runs no statements for what the schema does not use"
status: Backlog
bucket: architecture
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-26
last-updated: 2026-12-26
---

# A capture runs no statements for what the schema does not use

## Goal

What a capture costs follows what the schema uses. A capture is one reading of a consumer's schema,
catalog and classpath into the fact store. Today it sends the same statements whatever the schema
holds, so a schema of a few types pays for every directive graphitron knows. When this lands, a part
of the capture whose input is absent costs one check instead of its statements, on a first capture
and on a recapture alike, and every build and `graphitron:dev` round gets the difference.

## What is known

Counted on 2026-12-26 from `store_graph_write` (step 12 of R1131 has the table): a cold capture sends
2,543 statements that write, the same at 4 units of `ScaledSchemaFixture` as at 40, and 1,483 of them
are for the 310 of 441 relations that took no row. Those account for 1.1 to 1.4 s of 3.5 to 4.1 s,
measured on a busy machine. That is a ceiling, not a saving: finding out that an input is absent
costs a statement too, and a relation that took no row may still have had old rows to sweep.

A trial of PostgreSQL as the store the same day put the count in another light. A small capture there
sent about 3,700 statements, reads included, and each paid a round trip, which is part of why it ran
two to three times slower than H2. Fewer statements would leave the choice of engine freer; it is not
a reason to change engine.

## Plan, to be specified

1. Take one family whose input is plainly absent, a directive the schema never applies, and skip it
   on one check for the whole family.
2. Price it cold and on a recapture, on an idle machine, before widening it. If one family gives
   nothing measurable, close the item.
3. Widen it to the families the first one shows are worth it.

## What the spec has to settle

- **Deletion.** A stage also sweeps: it removes the rows an earlier reading left. The recapture that
  removes the last use of a directive must still clear them, so the check asks whether the input is
  absent *and* no rows are held.
- **Where the input is stated.** Whether `meta_stage` can say what a stage's input is, so that a gate
  can hold the skip to it, or each family states its own.
- **What counts as absent.** Only an input with no rows. A stage skipped because its input did not
  *change* is R1131's tier 2, parked on what a mark means, and is not this item.
