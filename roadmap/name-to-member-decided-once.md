---
id: R1276
title: "Which member a name reaches on a class is decided once, for every reader"
status: Backlog
bucket: architecture
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-16
last-updated: 2026-12-16
---

# Which member a name reaches on a class is decided once, for every reader

## Goal

A name looked up on a Java class reaches the same member, or the same refusal, wherever graphitron looks it up: a field read off a service's object, a `@construct` slot filled from one, a lift, a condition or producer binding, and the LSP's and MCP's answers about that class. Today each reader joins `code_read_slot.slot_name` itself and arbitrates on its own when a class offers one name twice, which the relation allows on purpose (a record component and a getter, or `getTitle()` beside `isTitle()`; see the column comment on `code_read_slot.slot_name`). The readers do not agree. `AccessorPaths` resolves a field's member only where exactly one row matches (`AccessorPaths.java`, the `selectCount ... eq(1)` guard), so a doubly spelled property gets no accessor path, while the LSP's `ClassMemberSlots.named` takes the first row, so the editor names a member the generator does not use. When this lands, the choice is made in one place, every reader takes it from there, and an author sees one answer from the build and the editor.

## What was asked, and what is settled

The item was filed asking whether a field's own accessor path is an implicit argMapping entry, so that `graphitron_accessor_path` with its steps and the accessor-valued slot fill R1232 adds for a `@construct` under a service's object would be one relation. Researched with the principles architect on 2026-12-16; Alf agreed with the finding the same day. They stay two relations:

- **Different questions at different keys.** The accessor path answers "how is occurrence o's need for type t met", keyed (graph, coordinate, target type), the `ACCESSOR` sibling of `graphitron_join_path` under `graphitron_path`. The slot fill answers "what fills slot p of occurrence o", keyed (graph, coordinate, position), a sibling of the column fill under `graphitron_occurrence_slot_fill`. A merged relation's grain sentence does not finish ("the chain that either meets a need or fills a slot"), and each side already sits under the supertype of its own question, so the supertype-per-source rule in `modeling-discipline.adoc` does not apply: no reader would read the union whole.
- **Different places in the traversal.** The path is an input to it: the next depth's object source is the class the path reaches, so it is written a depth at a time in `occurrence-depths`, and it is at most one member call, a deeper chain being a sequence of occurrences. The slot fill consumes the traversal, needing the parent's object source, and is written at `occurrence-bindings`; its chain is of Java members with no GraphQL field between them.
- **The column side already chose this.** R1232 keeps the construct's column fill apart from `graphitron_occurrence_column`, though both say "occurrence o reads column c"; merging only the accessor side would leave the two kinds of fill lopsided.
- **"Implicit argMapping entry" runs the wrong way.** Where an argMapping path reads values today (`$result.` paths at an `@outbox`, `OutboxQuery.accessors`), it is built out of field occurrences and their `VALUE` bindings, not the reverse. Treating a field's name as an entry would write pair rows no author wrote, mixing authored and inferred rows, and would delete nothing: no reader in classification, emission, the LSP or MCP reads both relations.

What the two share is the lookup underneath, which Alf's 2026-12-15 ruling in R1232 already makes one resolver ("one resolver for an accessor chain", a field's own name a list of one). This item widens that from two consumers to all of them.

## Plan sketch

1. **Inventory the readers** that resolve a name against `code_read_slot.slot_name`, and record how each arbitrates two rows for one name: exactly one, first, all as candidates. At filing, the model's `AccessorPaths` and the rules under `type-backing-seeds`, `type-backings`, `anchor` (session handle members), `occurrence-depths` (lift candidates), `occurrence-depth-defects`, `occurrence-producers` and `occurrence-builds`; emission's `BuildQuery`; the LSP's `ClassMemberSlots`, `DeclarationFacts`, `InlayFacts` and `DiagnosticFacts`; MCP's `SchemaQueries` and `CodeQueries`. Offering candidates (completion) is a different question from resolving one and may rightly keep both rows.
2. **Decide the rule** for a name with more than one member: refuse it as ambiguous, prefer one spelling by a stated order, or something else. This is a rule about what an author may write and goes to Alf and Filip; whatever is decided is stated in the manual's reference page for member resolution.
3. **Decide where the decision lives** (the open question below), then move every resolving reader onto it and leave the candidate-offering readers on `code_read_slot` directly.

## Open question for Alf and Filip

Is the resolution a stored fact or a shared rule? A stored fact would be derived in the classpath family's anchoring phase, upstream of every stage that resolves names: grain "class C offers name n by member m", or by several, which a reader then judges. Every resolver joins it and none re-derives the choice, which is what `development-principles.adoc` § "Decide once, at capture" asks of a predicate two consumers evaluate. The alternative is the shared resolver R1232 introduces, applied everywhere, with no new relation; cheaper, but the LSP and MCP read the store rather than calling model code, so they would still restate the rule. No page rules on this either way.

## Relation to R1232

R1232 step 3 delivers the accessor-valued slot fill and the shared chain resolver, and is not blocked by this item. Its plan names the relation `graphitron_occurrence_slot_fill_value` under `graphitron_occurrence_slot_fill`; the name this item was filed with, an argMapping landing, contradicts that plan and the reasons it gives for keeping construct rows out of `graphitron_argmapping_landing`, and has been put to R1232's implementer. Whichever way R1232's resolver arbitrates two rows for one name is the first concrete answer to step 2 above.
