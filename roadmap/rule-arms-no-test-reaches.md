---
id: R1307
title: "Every arm of a rule file yields a row under test, and a gate holds it"
status: In Progress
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

- An arm is an operand of the statement's own `UNION`, brackets opened, since five rules write a long union as a balanced tree to keep it shallow. A rule without a union is one arm. The 515 rule files measured hold 997 arms, 334 of them a whole rule. Trunk on the same day holds 1,018 in 525 files, 340 of them a whole rule.
- Another 100 unions, in 31 rules, sit in a derived table inside an arm (112 in 34 on trunk). They feed the arm rather than state a case of their own.
- Before the branch's documents, 14 of the 997 yielded in no document. Eight documents cover eight of them, and every one worked as written:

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

- Six arms are left. *Arms to settle* takes each.
- Nine operands inside derived tables yielded nothing: operands 1002, 1006, 1010 and 1011 of `graphitron_result_step_rule`, each a copy of one of the three lists of parents it reads; 1001, 1003 and 1005 of `graphitron_write_entry_defect_rule`, the errors field's own container in three refusals; the `PARAMETER` operand in the third arm of `graphitron_occurrence_generated_scalar_entry_defect_rule`; and the dead one in `graphitron_macro_expansion_entry_defect_rule`. The numbers are the spike's, in reading order from 1000. An operand feeding a count over its union can never yield alone.
- The cost: 152,000 questions, 49 s summed over the threads that asked, in a class that takes 225 s without them. The run took 494 s, most of the rest being the spike's recording and matching of every statement, which this plan does not have. What the check alone adds to the build is not measured.

## What landed, and where it left the plan

The gate, the observer, the splitter, the documents and the deletion are delivered as planned but for these.

- **When the question is asked** (steps 1 and 2). The observer is told right after the statement, and before it only where the rule names the relation it writes or is read through `RuleText.table`. That is the cheaper form *Acceptance* names, and it lets the row count answer: no arm yields where the rule stated no row, and a rule of one arm yields where it stated any. It cut the questions from 152,000 to 18,000, 8.6 s summed over the threads. `RuleObserver` states what it rests on: no rule reads its target through a view, nor the stage table it fills. The architect searched the rules for the first and found none.
- **How it is asked.** Asked as a `SELECT`, those 8.6 s added 83 s to the class (medians 348 s against 265 s). H2 keeps each prepared query in the session's cache and walks every cached query at each write, to drop what it kept of the result. The question is therefore an insert into a session-local table, which H2 walks past, run without the store's listeners.
- **The arm the plan did not know.** The first measurement on trunk named one more: `NO_ROUTE_TO_TARGET` at a filter term, in `graphitron_occurrence_need_entry_defect_rule`, whose document went when the refusal of off-table object members landed. A row still reaches it, through an interface that is a member of a table-bound interface, so it is covered by `defects/filter-term-interface-member-off-table` and not deleted. That the row should be drawn is not claimed: the same shape refuses a valid argument, one binding a column both tables have. The finding is with the open point on that arm in `emitters-read-the-store.md`; when it settles, arm and document go together.
- **The two classpath rules** yield under documents alone, as the second consultation expected.
- **The property's absence is held.** `RuleArmsTest` fails where this module's run does not carry it, so the gate cannot be switched off unseen.

### What it costs

`FactExpectationTest` on one machine of four cores, 2026-12-29, runs with and without the property taken in turn, nothing else running:

| | Run 1 | Run 2 | Run 3 | Median |
|---|---|---|---|---|
| With | 269.3 s | 259.6 s | 285.8 s | 269.3 s |
| Without | 254.5 s | 273.9 s | 278.2 s | 273.9 s |

The difference is within the runs' spread. The peak heap is the 6 GB ceiling in all six, which the population fills with or without the check, and it has not had to grow.

## Plan

**1. `RuleText` reports what it is about to run.** `RuleText` runs every rule and holds the path, the text and the values. It gets a test-only configuration key beside `VERIFY_SHAPES`, absent in production, naming an observer that is handed all three before the statement runs. The five callers of `RuleText.table`, which takes no `DSLContext`, hand theirs over; `add` and `sweep`, which nothing calls, are deleted rather than threaded through. The question has to be put then and not to the finished store: a step rule reads the depth above less what is already held, stage tables are emptied, and a later step of a scenario overwrites an earlier one.

**2. The observer asks each arm.** It runs the arm alone, with the same values on the same session, until the arm has yielded once in the run. A question that fails is recorded and never thrown into the capture. A rule of one arm is not asked where `write` or `insert` runs it: the row count they already have is the answer.

**3. Only documents count, and only where the gate runs.** `FactGraphs` gives a document's capture a configuration derived from the store's and carrying the key, as `RuleText.firstReading` does, so an inline capture never holds it and nothing is cleared afterwards. It does so only under a system property set in `graphitron-model`'s surefire block beside `graphitron.populationShards`: `FactGraphs` ships in the test jar, and the generator's, LSP's and MCP's test runs would otherwise pay for a gate they do not hold. The property rather than the test class turns it on, since another class may be the first to ask for a document. The answers are collected for the whole JVM, thread-safe.

**4. The gate.** `FactExpectationTest` already asks for every document, so it asserts after its last case. The rules it holds are `StageRuleFiles.all()`. It fails naming each arm that yielded nothing, by rule file and position, and separately each arm never asked or whose question failed. The message says what to do: write the document, or delete the arm and say what excludes its rows. It asserts only when every document in `FactDocuments.claimed()` was captured, which `FactGraphs` counts already: that covers `-Dfacts`, a single case, and a document whose own capture failed.

**5. One splitter.** `RuleText.arms` becomes public and is the one statement of what an arm is: it opens the brackets of an operand that is itself a union, and drops the `ALL` or `DISTINCT` it leaves on the next arm. `ViewComplexityTest.topLevelArms` is deleted in its favour, keeping what it does for the DDL's views, whose `WITH` list goes with each arm. Both number arms from 0, as `arms.tsv` does.

**6. Unions in derived tables are listed, not gated.** The gate names the rules holding one in a list held by equality: a rule that gains one joins it in the open, and a listed rule that has lost its last one fails. Taking them in is a later item, and *What was measured* names the nine it starts from.

**7. The rule is written down.** The fact model page states beside its other rule-shape gates that every arm yields in some fact document's capture, with its *Enforced by* line. The testing page already carries the exception, see *Signed off*.

No parser is needed: the splitter is enough. Neither the spike's statement recording nor its report lands.

### Arms to settle

- `graphitron_minted_conflict_rule`, the argument arm: **delete**. It counts distinct payloads per coordinate, and the primary key of `graphitron_argument_minted_candidate` is the columns the coordinate is generated from, so the count is always one. What rests on it goes too: the `FIELD_ARGUMENT` operand in `graphitron_macro_expansion_entry_defect_rule`, that value in the table's `CHECK`, the index `graphitron_argument_minted_candidate_coordinate_ix`, the test against a conflict at the argument's own coordinate in the view `graphitron_argument_minted`, and the column comments saying an argument can be contested. The view's second test, against a contested field or type, stays, and so does `MINTED_NAME_CONTESTED` for those two.
- `graphitron_path_element_written_primary_key_rule`, a key written by its generated constant: **cover**. Every primary key in the sakila catalogs has a constant equal to its SQL name in upper case, and the SQL name wins. It takes a table in `graphitron-sakila-db` whose primary key's name is no Java identifier. If that table cannot be made to reach the arm, the item returns to this point rather than dropping it.
- `graphitron_occurrence_identifying_key_column_rule`, the unique key arm: **cover**. The generator's own tests reach it, so a document with a lookup on a table with an identifying unique key does.
- `graphitron_argmapping_pair_entry_defect_pair_rule`, `SESSION_MEMBER_AMBIGUOUS` and `SESSION_HANDLE_UNNAMED`: **cover**, a document under `defects/` each, or delete with what excludes the row. Neither has been tried.
- `graphitron_module_defect_rule`, a stale or unbuilt module: **exempt by name**. `StaleModuleTest` covers it. It judges files' ages in a reactor, which no document states, and a vocabulary for that would serve one rule. The exemption is held by equality: if the rule yields in a document, it fails.

## Tests

- The gate, seen failing for the right reason: a test runs the observer over a rule with an arm that cannot yield, one whose question fails and one never asked, and pins the three messages.
- The splitter's cases: `ALL` and `DISTINCT`, an operand that is a bracketed union, a union in a derived table, in a string and in a comment. `ViewComplexityTest` reports the same arms as before except in the five rules written as a balanced tree.
- The eight documents above, taken from the spike branch, each claiming the row its arm yields, and one for each arm covered under *Arms to settle*.
- An inline capture asks nothing, and neither does a run without the property.

## Acceptance

- The verification build passes with the gate on, no arm unasked, and the exemption list holding `graphitron_module_defect_rule` alone.
- `FactExpectationTest` is timed with and without the key on one machine, three runs each, and the medians recorded here with the peak heap. The heap matters because the questions run on the writer's session, where each is one more statement in H2's cache, which every write walks. Above 10 s of added wall clock, or if the module's 6 GB test heap has to grow, the check is made cheaper before it lands: the arms of a rule are asked only once the whole rule has yielded in that capture, which means asking after the statement where what it reads is unchanged. R1131 holds the build's time to a budget.

## Signed off

`docs/architecture/how-to/testing.adoc`, § "Pipeline tier", says that a check that could only be stated across documents is not made. Alf signed off the exception this gate needs on 2026-12-29, and the page states it: a check whose subject is the rules rather than a document. The page names the gate ahead of its landing, so discarding this item takes the sentence out again.

## Architect consultation

Consulted 2026-12-29 on taking the item up. Taken: asking from `RuleText` rather than from a statement listener; counting rules of one arm; measuring over the documents alone; no parser; one splitter; no extension of `ViewCensusReport`, which answers another question; the relation lookup as an item of its own; the conflict with the testing page, stated above; a deletion naming what excludes the row. Weighed otherwise: it offered nested operands in scope or as listed debt, and the plan lists those in derived tables.

Consulted again the same day before the handover, on the whole plan. All eight points are taken: brackets around a set operand are opened, which found two more refusals without an example; the two classpath rules' exception is dropped, since documents naming a fixture of their own capture in stores no inline capture shares, to be confirmed by the first measurement; where the key is turned on; the statement cache in the cost; how a narrowed run is known; the observer's precisions; the full reach of the deletion; and lists held by equality.

Consulted a third time the same day, on what was delivered. Taken: the sentences the deletion left behind in the DDL, one of them `MINTED_NAME_CONTESTED`'s own message; the observer's premises written down; the property held by a test; the new document saying it pins what happens and not a ruling. Its reading that the arm above also refuses a valid schema was tried in a scratch document and holds. Left to Alf and Filip: a gate that no rule file names a view.
