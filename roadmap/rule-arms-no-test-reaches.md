---
id: R1307
title: "Every arm of a rule file yields a row under test, and a gate holds it"
status: Spec
bucket: dx
priority: 5
theme: testing
depends-on: []
created: 2026-12-28
last-updated: 2026-12-29
---

# Every arm of a rule file yields a row under test, and a gate holds it

## Goal

Every refusal and every derived row a rule file states has been seen to happen. A rule file is one `SELECT` a stage of the fact store writes a relation from, and many are a `UNION` whose arms each state a case, often one defect an author can be told about. Today a rule counts as tested as soon as any arm yields a row, so an arm no test has ever made yield goes unnoticed, and an author may be the first to meet it. When this lands, the build fails naming each arm that yields a row in no fact document's capture. The arms it names today are covered by a document or deleted with the reason no row can reach them.

The claim is that an arm yields, not that its row is right: a document's claim pins the row, and review holds that it does.

## What was measured

On the branch `spike/rule-graph-lookup` (`41e016a24`, not for trunk), 2026-12-29, over the fact documents alone, the population `FactExpectationTest` captures. Rules have changed on trunk since the branch was cut, so the first step measures again.

- The 515 rule files hold 972 arms: 334 rules of one arm, and 638 arms in the 181 rules with a union at the top. Another 178 operands sit in unions inside brackets, `graphitron_field_minted_candidate_rule`'s balanced tree among them.
- Before the branch's documents, 11 of the 638 yielded in no document. Eight documents cover eight of them, and every one worked as written:

| Document | Arm it reaches |
|---|---|
| `defects/discriminator-union` | `DISCRIMINATOR_DUPLICATE` in a union |
| `defects/assert-type-lone-condition` | a lone condition under `anyOf` |
| `defects/context-key-pair-type-disagrees` | `CONTEXT_KEY_TYPE_DISAGREES` through a `$context` pair |
| `defects/node-constructed-type-id-shared` | `NODE_TYPE_ID_SHARED` at a constructed node |
| `defects/write-id-of-another-table-on-its-field` | `WRITE_ID_OF_ANOTHER_TABLE` on the write's own field |
| `defects/lookup-key-input-field-off-table` | `LOOKUP_KEY_OFF_TABLE` through an input object's field |
| `defects/voucher-guard-connection-not-loaded` | `VOUCHER_GUARD_TARGET_UNSUPPORTED` on a connection |
| `scenarios/support-type-named-by-argument` | a support type only an argument names |

- Four arms are left, three of those 638 and one rule of a single arm. *Arms to settle* takes each.
- Eleven nested operands yielded nothing. One is dead. Others are cases with no example: no document mentions `SESSION_MEMBER_AMBIGUOUS`. Some can never yield alone, feeding a count over the whole union.
- The cost: 152,000 questions, 49 s summed over the threads that asked, in a class that takes 225 s without them. The run took 494 s, most of the rest being the spike's recording and matching of every statement, which this plan does not have. What the check alone adds to the build is not measured.

## Plan

**1. `RuleText` reports what it is about to run.** `RuleText` runs every rule and holds the path, the text and the values. It gets a test-only configuration key beside `VERIFY_SHAPES`, off in production, naming an observer that is handed all three before the statement runs. The callers of `RuleText.table`, which takes no `DSLContext`, hand theirs over. The question has to be put then and not to the finished store: a step rule reads the depth above less what is already held, stage tables are emptied, and a later step of a scenario overwrites an earlier one.

**2. The observer asks each arm.** It runs the arm alone, with the same values on the same connection, until the arm has yielded once in the run. An arm is a top-level operand of a rule's `UNION`, or the whole of a rule without one, so splitting a dead arm into a file of its own does not hide it. `FactGraphs` sets the key while a document's scenario is captured and clears it after, so no inline capture counts. `code_classpath_class_rule` and `code_read_slot_name_rule` are the exception: they bind a classpath and a source rather than a graph, a pooled store derives them once for whoever comes first, and any capture of the population counts for them.

**3. The gate.** `FactExpectationTest` already asks for every document, so it asserts after its last case. It fails naming each arm that yielded nothing, by rule file and position, and separately each arm never asked or whose question failed. The message says what to do: write the document, or delete the arm and say what excludes its rows. A run narrowed by `-Dfacts` or to single cases asserts nothing.

**4. One splitter.** `RuleText.arms` stays, since production refuses an arm without `?1` by it. It drops the `ALL` or `DISTINCT` it leaves on the next arm, and `ViewComplexityTest.topLevelArms` is deleted in its favour. Both number arms from 0, as `arms.tsv` does.

**5. The nested operands are listed, not gated.** The gate names the rules holding a union inside brackets in a list that only shrinks, so the claim it makes is true of the arms it covers. Taking them in is a later item: an operand feeding a count over its union has to be judged with it, and the four in `graphitron_result_step_rule` are copies of one parent list.

**6. The rule is written down.** The fact model page states beside its other rule-shape gates that every arm yields in some fact document's capture, with its *Enforced by* line. See *To be signed off*.

No parser is needed: the splitter is enough. Neither the spike's statement recording nor its report lands.

### Arms to settle

- `graphitron_minted_conflict_rule`, the argument arm: **delete**, with the `FIELD_ARGUMENT` operand reading it in `graphitron_macro_expansion_entry_defect_rule`. It counts distinct payloads per coordinate, and the primary key of `graphitron_argument_minted_candidate` is the columns the coordinate is generated from, so the count is always one. `MINTED_NAME_CONTESTED` keeps its other two operands.
- `graphitron_path_element_written_primary_key_rule`, a key written by its generated constant: **cover**. Every primary key in the sakila catalogs has a constant equal to its SQL name in upper case, and the SQL name wins. It takes a table in `graphitron-sakila-db` whose primary key's name is no Java identifier. If that table cannot be made to reach the arm, the item returns to this point rather than dropping it.
- `graphitron_occurrence_identifying_key_column_rule`, the unique key arm: **cover**. The generator's own tests reach it, so a document with a lookup on a table with an identifying unique key does.
- `graphitron_module_defect_rule`, a stale or unbuilt module: **exempt by name**. `StaleModuleTest` covers it. It judges files' ages in a reactor, which no document states, and a vocabulary for that would serve one rule.

## Tests

- The gate, seen failing for the right reason: a test runs the observer over a rule with an arm that cannot yield, one whose question fails and one never asked, and pins the three messages.
- The splitter's cases: `ALL` and `DISTINCT`, a union in brackets, in a string and in a comment. `ViewComplexityTest` reports the same arms as before.
- The eight documents above, each claiming the row its arm yields, and one for each arm covered under *Arms to settle*.
- A capture without the key asks nothing.

## Acceptance

- The verification build passes with the gate on, no arm unasked, and the exemption list holding `graphitron_module_defect_rule` alone.
- `FactExpectationTest` is timed with and without the key on one machine, three runs each, and the medians recorded here. Above 10 s of added wall clock, the check is made cheaper before it lands, first by not asking the arms of a rule that yielded nothing as a whole. R1131 holds the build's time to a budget.

## To be signed off

`docs/architecture/how-to/testing.adoc`, § "Pipeline tier", says "a check that could only be stated across documents is not made, since no document's correctness depends on another's". This gate is such a check. The proposal is one sentence after it:

> The exception is a check whose subject is the rules rather than a document: `FactExpectationTest` holds, once every document is captured, that each arm of each rule file yielded a row in one of them.

Alf or Filip decides. Without it the plan has no home for the gate, and the item stops at the documents and the deletion.

## Architect consultation

Consulted 2026-12-29 on taking the item up. Taken: asking from `RuleText` rather than from a statement listener; counting rules of one arm; measuring over the documents alone; no parser; one splitter; no extension of `ViewCensusReport`, which answers another question; the relation lookup as an item of its own; the conflict with the testing page, stated above; a deletion naming what excludes the row. Weighed otherwise: it offered nested operands in scope or as listed debt, and the plan lists them.
