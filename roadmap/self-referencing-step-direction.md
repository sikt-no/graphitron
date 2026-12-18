---
id: R1280
title: "A written self-referencing step can state its direction"
status: Backlog
bucket: feature
priority: 5
theme: classification-model
depends-on: []
created: 2026-12-18
last-updated: 2026-12-18
---

# A written self-referencing step can state its direction

## Goal

An author can say which way a written step over a foreign key from a table to itself goes, so a list
can reach the rows a key points at even where the list is many because another step fans out: today
`[Category]` along `film`, `film_category`, `category` and `category_parent_category_id_fkey`, meant as
each film's categories' parents, reads their children instead, and nothing in the schema can say
otherwise.

## The problem

A step from a table to itself has no column side to tell its direction by, so the store takes it from
the occurrence's cardinality (`Steps.keyColumns`): a single-valued field goes toward the row the key
points at, a list or connection back to the rows pointing here, and an argument by whether it is a
list. It does so at every self-referencing step of a path, written or inferred, though the manual
states the rule only for an inferred one-hop path (`reference.adoc`, "Inferred on one table"). Two
readings of that are wrong for what the author likely meant:

* a list whose cardinality comes from another step's fan-out, as above, walks to the children;
* a list-argument filter over a parent key walks to the children, its list-ness counting the values
  supplied rather than the rows the path reaches.

`{key:}` has no way to state a direction.

## Questions for Alf and Filip

* May a written self-referencing step that the field's cardinality does not decide stand as it is, and
  what surface states its direction where it does not?

## Notes for the design

* The author's recommendation: no refusal before that surface exists, since a refusal now breaks
  schemas that generate today and leaves the parents of a fanned-out set unwritable
  (`graphitron-principles.adoc`, "Existing schemas keep working").
* Every lift hop joins on the store's column pairs as `graphitron_join_path_step_column` orients them,
  so a stated direction only has to land in that relation; the lift needs no change. The walk does
  once R1245 takes `JoinFragments.emitKeyedJoin` off the key's constant.
* Keep the direction an author states and the one derived from cardinality as separate relations,
  coalesced where read, not one relation with a provenance tag (`development-principles.adoc`, "Decide
  once, at capture").
* `Steps.keyColumns` evaluates its own cardinality predicate where `graphitron_field_many` already
  states the field's at field grain; the two differ on the scalar and enum arm. Reading the one fact
  first makes the rule a page can state the same rule the store applies.
* Found while correcting a lift's join over such a step, which walked to the parent where the store
  states the children (principles-architect consulted, 2026-12-18).
