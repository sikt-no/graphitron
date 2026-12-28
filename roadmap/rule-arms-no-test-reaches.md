---
id: R1307
title: "Every arm of a rule file yields a row under test, and a gate holds it"
status: Backlog
bucket: dx
priority: 5
theme: testing
depends-on: []
created: 2026-12-28
last-updated: 2026-12-28
---

# Every arm of a rule file yields a row under test, and a gate holds it

## Goal

A refusal or a derived row the fact store states is known to work, because a test has made it happen. Today a rule file (one `SELECT` a stage of the fact store writes a relation from) can yield rows under test while one arm of its `UNION` never does, and nothing says so: an author may be the first to meet that arm. When this lands the build names every arm no test makes yield, the known ones are covered or deleted, and the record it is read from also answers which statements write and read a relation, by column.

## Findings

Measured 2026-12-28 on the branch `spike/rule-graph-lookup` (`173b92985`, not for trunk), whose statement census records where each statement was sent from, how many rows it touched, and whether each arm of a rule's union ever yielded one. The whole test suite passed with the recording on.

- All 515 rule files ran and yielded rows. Of the 638 arms in the 181 rules holding a union, 10 never did. Three fact documents on the branch cover three of them, and each arm worked as written: a value shared inside a discriminated union, a lone condition written under `anyOf`, and a `$context` pair whose key fills another type.
- Seven are left, arms counted from 1:

| Rule | Arm | What it states |
|---|---|---|
| `graphitron_minted_conflict_rule` | 3 of 3 | an argument coined with two payloads |
| `graphitron_node_entry_defect_rule` | 2 of 4 | `NODE_TYPE_ID_SHARED` at a constructed node |
| `graphitron_occurrence_identifying_write_entry_defect_rule` | 5 of 6 | `WRITE_ID_OF_ANOTHER_TABLE` |
| `graphitron_occurrence_lookup_key_entry_defect_rule` | 2 of 6 | `LOOKUP_KEY_OFF_TABLE` through an input object's field |
| `graphitron_occurrence_read_admission_entry_defect_rule` | 1 of 3 | `VOUCHER_GUARD_TARGET_UNSUPPORTED` on a connection |
| `graphitron_path_element_written_primary_key_rule` | 2 of 2 | a primary key written by its generated constant |
| `graphitron_type_published_step_rule` | 2 of 2 | a type an argument of a published type names |

  The last is probably dead: the rule's own comment says every type the bundled vocabulary declares is an input or an enum, and neither has arguments.
- H2 itself reads the statements. Prepared over the store's own DDL it took every one of the 4742 recorded, and every rule file by column in 2 seconds. sqlglot agreed with it on all 515 rules in 17 seconds; jOOQ's parser with column lookup agreed on the 396 it accepts. The cost is reading H2's internal classes.
- `ViewComplexityTest` already measures plan weight per arm, on the same key. Its weight follows H2's measured planning time (rank correlation 0.78) and says little about run time (0.16). It needs no column lookup and keeps jOOQ's parser.
- No statement of main code is seen reading 14 stored tables. This is a lead, not a verdict: raw JDBC and foreign keys are outside the record.

## Plan sketch

- Extend `ViewCensusReport`, which already gives each view a verdict from the statement census, to rule files, their arms and stored tables, with each arm's plan weight beside it. No second report beside it.
- One splitter of a rule's arms: `RuleText` and `ViewComplexityTest` each have their own.
- Cover or delete the seven arms.
- A gate in the build holding the number of arms that never yield at zero.
- The relation lookup for agents, who writes and reads a relation or a column and what follows from it, is built on the same record, with the rule files parsed as they stand so an edited rule is right before the tests run again.

## Open questions

- What the arm check costs every build. An arm is asked until it first yields, so the cost sits in the arms that never do; it is not measured apart from the rest of the census.
- Where the gate runs. An arm one module's tests leave alone another's may reach. The fact documents alone, all in `graphitron-model`, miss one arm the whole suite reaches, so a gate in that module needs one more document.
- Arms are the finest grain measured. A condition inside an arm, or a statement built in Java that never runs, is not seen.
