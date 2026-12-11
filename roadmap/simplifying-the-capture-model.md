---
id: R1259
title: "Simplifying the capture model: graphitron reads graphql anchors, not graphql entries"
status: Spec
bucket: architecture
priority: 2
theme: model-cleanup
depends-on: []
created: 2026-12-11
last-updated: 2026-12-11
---

# Simplifying the capture model: graphitron reads graphql anchors, not graphql entries

## Goal

The drivers are simplification and performance. The graphitron gatherer stops reading the graphql gatherer's entries and reads only its anchors, so each gatherer's entries are its own internal detail and a change to how graphql transcribes a document no longer reaches into graphitron. Today 44 graphitron tables hold a foreign key into a `graphql_ast_*_entry` relation, 72 of graphitron's 417 rule files read one, and six Java classes outside the graphql package do; when this item lands all three counts are zero, graphitron's rows are keyed by coordinate (the names an anchor is keyed by) rather than by written position, and the position-to-element joins those keys forced on graphitron's rules are gone, so its rules join fewer tables and the store holds fewer relations to prepare statements against: a capture of sis prepares fewer statements and finishes faster than it does today, measured per slice. A longer goal, outside this item's first stages, is that graphitron reads no parsed document at all and derives its facts from graphql's anchors; the stages here are chosen so that nothing they build is removed by that later step.

## Where this came from

An exploration on 2026-12-11, between Alf and session C with the principles-architect, starting from a small question: how a path element finds the condition written inside it. Both rows were entries, linked by position through `graphql_ast_entry`, and no anchored path element exists. Alf: "I believe I made a mistake in the model when I allowed the graphitron gatherer access to the graphql entries." Later: "I'm convinced we should detach graphitron from reading the ast, but that's a longer term goal. Detaching graphitron from graphql_ast seems like a step in the right direction though?" The rule below is a candidate, held here until Alf and Filip sign it off.

## How it works today

`ModelCapture` runs the gatherers in order, not in lockstep: graphql captures every document and anchors, then federation, then graphitron captures the opened documents and anchors. The coupling is in how graphitron captures. `GraphitronAstEntries.write` walks graphql-java's parse again through `GraphQLAstEntries.locatedOn*`, and keys every row by the written position graphql's entry holds, with a cascading foreign key into it: 26 into `graphql_ast_directive_application_entry`, 12 into `graphql_ast_value_entry`, 6 into `graphql_ast_entry`, one each into the element and field-definition entries. Graphql's anchors key elements by coordinate (`graphql_element` and its per-kind relations) and applications by (coordinate, directive, ordinal) with the position as a locator; an argument's value is anchored only as `value_sdl` text, applications on a directive definition's arguments have no anchor, and a losing declaration (the oldest file wins) has none either.

## Candidate rule

A gatherer's entries are its internal API. Another gatherer's anchoring reads its anchors, never its entries, and holds no foreign key into them. `fact-model.adoc` says the opposite in two places that this item would change once signed off: an anchor phase "reads its own gatherer's rows and those of every gatherer upstream of it", and the foreign keys from graphitron into graphql's entries are "correct and permanent".

## Plan

Change the key first, then the producer. Re-keying graphitron's rows by its own positions and giving it its own position supertype would build a family whose only fate is to dissolve; keying them at graphql's anchor grain instead survives the later producer swap unchanged. Each slice writes the new relation under its end-state name (`graphitron_<x>`) and deletes the `graphitron_ast_*_entry` it replaces in the same slice, rather than re-keying it.

* *S0, a gate.* Count graphitron-owned relations with a foreign key into a graphql entry and graphitron rule files and gatherer-side Java reading one, with a ceiling that only falls. Editor and MCP readers of entries stay outside it: the editor answers on what the author wrote.
* *S1, a pilot: path elements with their conditions.* Graphql anchors argument values at the application key plus a value path (argument name and list indices), keeping `value_sdl` as the literal; the path element is anchored by (application, argument, index) and the field path by field coordinate; the code reference written in an element reaches it by key. This takes most of the `value_entry` foreign keys and the field-definition one, and answers the question the exploration started from.
* *S2, the 26 application foreign keys*, mechanical once S1 has set the pattern.
* *S3, the remaining value and element foreign keys.*
* *S4, the 6 `graphql_ast_entry` keys*, mostly where an entry defect is placed; waits on question (d).
* *S5 onward, the producer swap*, family by family: the decode reads graphql's anchors instead of the parse, and `GraphitronAstEntries`' walk goes. This is the longer goal, and its own decision.

The 112 reads of `graphql_ast_element_entry` are mostly position-to-element hops; they are not sliced on their own but fall as S1 to S3 give graphitron's rows their coordinates, and the gate shows it.

## Open questions

These are for Alf and Filip.

1. *Losing declarations.* Keyed by coordinate, graphitron decodes nothing in a losing document and raises no defect there. Accept that, with graphql reporting the duplicate itself, or anchor what losers wrote? Decided before S1.
1. *Directive-definition arguments.* Does graphitron decode anything there? If it does, graphql anchors those applications first.
1. *The decode reading settled anchors.* With the key at anchor grain the decode must find the anchor, either by reading graphql's settled anchors or by spelling the coordinate from the parse and letting the foreign key refuse what has no anchor. The architect reads the first as anchor-phase work, which graphitron already runs after; that renames graphitron's first stage rather than defending a capture that reads anchors.
1. *Where an entry defect is placed.* Today at `graphql_ast_entry`; either kept as a named exception, or a defect subtype placed at an anchored application or element, its position read from the anchor's locator.
1. *Written order across directives* at one coordinate (`@routine` then `@reference`). Only the producer swap needs it anchored; until then the parse holds it.

## Build time

Statement preparing is most of what a capture costs, so each slice is priced on a sis capture: distinct statements prepared per gatherer and cold prepare time on a fresh store; rule blocks joining seven tables or more, which the re-key should lower; warm recapture of one edited document, the editor's case; and statement-cache heap. S0 is free; S1 to S3 should be net cheaper as the position joins go, less the value anchor's writer; S5 adds statements as Java decoding becomes queries, and is judged on per-edit recapture time.

## Tests

* The S0 gate is the item's measure: graphitron-owned relations with a foreign key into a `graphql_ast_*_entry`, graphitron rule files reading one, and gatherer-side Java outside the graphql package reading one, each with a ceiling the slice that earns it lowers. The item is done when all three read zero.
* Each slice moves the fact-document claims on the relations it replaces to their coordinate-keyed successors, negative-testing each moved claim once; no fact document changes outcome, and the entry-defect documents keep their positions.
* The pilot adds a fact document claiming an anchored path element and the code reference reaching it by key, for a field path, an argument path and a sort-key path.
* Build time per slice, as above, in the slice's commit body.

## Retired vocabulary

Filled per slice: each `graphitron_ast_*_entry` relation a slice replaces, and the phrase "the as-written half of `graphitron_`" once S5 lands.

## Documentation each stage changes

* S0: `fact-model.adoc` § Gatherers build the model in a declared order (anchor phases read upstream anchors) and the "correct and permanent" sentence; `modeling-discipline.adoc` § Entries and anchors.
* S1 to S3: `fact-model.adoc` § Entry facts (its path-element example and the naming paragraph), its ownership sentences on the as-written half and the decode's foreign key; `modeling-discipline.adoc`'s `graphitron_ast_field_path_entry` example.
* S4: the opening of `defects-as-facts.adoc`.
* S5: `pipeline-overview.adoc` § Capture transcribes, which then describes the code; "Gathering reads one corpus", as graphitron would gather none.
