---
id: R1276
title: "Which member a name reaches on a class is decided once, for every reader"
status: Backlog
bucket: architecture
priority: 5
theme: model-cleanup
depends-on: []
created: 2026-12-16
last-updated: 2026-12-27
---

# Which member a name reaches on a class is decided once, for every reader

## Goal

A name looked up on a Java class reaches the same member, or the same refusal, wherever graphitron looks it up: a field read off a service's object, a `@construct` slot filled from one, a lift, a condition or producer binding, a session handle, and the LSP's and MCP's answers about that class. A class may offer one name by more than one member, which `code_read_slot` allows on purpose (a record component and a getter, or `getTitle()` beside `isTitle()`; see the column comment on `code_read_slot.slot_name`). Today most readers still join `code_read_slot.slot_name` themselves and arbitrate such a name on their own, and they do not agree: the model's accessor paths resolve a name only where exactly one member answers it, while the LSP's `ClassMemberSlots.named` takes the first row, so the editor names a member the generator does not use. When this lands, every reader that resolves a name takes the answer from one stored fact, and an author sees one answer from the build and the editor.

## What is settled

**Where the decision lives: a stored fact, and it exists.** R1232 step 3 stored it as `code_read_slot_name`, in the code family, written by the `slot-names` anchor stage from a rule file: one row per name a class offers, with `reach`, the number of members that name reaches on the class. A reader that resolves a name filters `reach = 1` and takes the member from `code_read_slot`; a reader that offers candidates takes every member the name reaches. Alf ruled on 2026-12-16 that a shared Java resolver is a missing fact (`docs/architecture/explanation/fact-model.adoc`, "A derivation gets a relation as soon as a second reader asks it"), which is why the stored fact replaced the shared resolver R1232 first introduced. The question this item carried, stored fact or shared resolver, is closed.

**A field's own accessor path and a `@construct`'s accessor landing stay two relations.** The item was filed asking whether a field's own accessor path is an implicit argMapping entry, so that the two would be one relation. Researched with the principles architect on 2026-12-16; Alf agreed the same day. They answer different questions at different keys (how occurrence o's need for type t is met, keyed by occurrence and target type, against where a mapping pair's path lands under a construct occurrence, keyed by pair and occurrence), they sit at different places in the traversal (`occurrence-depths`, an input to the next depth, against `occurrence-bindings`), and treating a field's name as an argMapping entry would write pair rows no author wrote and delete nothing. What they share is the name lookup, and both now read `code_read_slot_name`.

**Readers already on the stored fact.** `graphitron_accessor_path` and its steps (`occurrence-depths`), and the `@construct` accessor landing's lookups (`graphitron_argmapping_landing_accessor_lookup`, `occurrence-bindings`), whose `reach` also gives `ARGMAPPING_PATH_UNRESOLVED` its "names several members" detail. Both resolve exactly one member, so the rule they apply is exactly one.

## Plan

1. **Decide the rule** for a name more than one member answers: refuse it as ambiguous, which is what the readers on the stored fact do today, or prefer one spelling by a stated order. This is a rule about what an author may write and goes to Alf and Filip. Whatever is decided is stated in the manual's reference page for member resolution, and, if it is a preference order, in how `code_read_slot_name` is derived, so that no reader states it again.
2. **Move every reader that resolves a name onto `code_read_slot_name`.** Each takes `reach = 1`, or the stated order if step 1 chooses one. Still joining `code_read_slot.slot_name` themselves as of 2026-12-27:
   - model rules: `type-backing-seeds/graphitron_type_backing_rule.sql`, `type-backings/graphitron_type_backing_accessor_rule.sql`, `anchor/graphitron_session_handle_member_rule.sql`, `occurrence-depths/graphitron_occurrence_producer_lift_candidate_rule.sql`, `occurrence-depth-defects/graphitron_occurrence_column_entry_defect_rule.sql` and `graphitron_occurrence_depth_entry_defect_rule.sql`, `occurrence-producers/graphitron_occurrence_producer_binding_member_rule.sql`, `occurrence-builds/graphitron_occurrence_condition_binding_member_rule.sql` and `graphitron_occurrence_member_fill_entry_defect_rule.sql`;
   - emission: `BuildQuery`;
   - the LSP: `ClassMemberSlots` (`named` takes the first row), `DeclarationFacts`, `InlayFacts`, `DiagnosticFacts`;
   - MCP: `SchemaQueries`, `CodeQueries`.

   The implementer re-greps before starting, and sorts each reader into one that resolves a name or one that offers candidates.
3. **Leave the candidate readers on every member.** Completion offers every member a name reaches and may rightly show both rows; where it helps an author, it reads `reach` to mark a name the build will refuse.

Readers in step 2 that move from first-wins to the rule decided in step 1 change what an author sees, so each such move is a `feat` and its manual page changes with it.

## Relation to R1232

R1232 delivered the stored fact and its first two readers and is not blocked by this item. What R1232 stored: `code_read_slot_name` (one name per class, with `reach`), `code_read_slot.delivered_class` (the class a member hands to the next step of a chain), and the accessor landing's per-position lookup. Its rule for a name several members answer is exactly one, which is the first concrete answer to step 1.
