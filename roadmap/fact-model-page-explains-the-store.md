---
id: R1235
title: "The fact-model page explains the store, and what is not explanation moves to the page that owns it"
status: Spec
bucket: cleanup
priority: 4
theme: docs
depends-on: []
created: 2026-12-02
last-updated: 2026-12-03
---

# The fact-model page explains the store, and what is not explanation moves to the page that owns it

## Goal

`docs/architecture/explanation/fact-model.adoc` reads as a Diátaxis explanation again: why the store keys, grains, owns and derives facts as it does, short enough to read. It has grown into a log of dated rulings with quotes, H2 measurements, "Enforced by" lists and cases about single features, and on 2026-12-02 a paragraph about `@orderBy` choices landed there that belongs in the `@orderBy` reference (Alf: "It seems we've started filling it with random crap. This is supposed to be diataxis."). When this lands, each rule an author meets is in `docs/manual/reference/`, each enforcer list and measurement in an architecture reference page, the rulings' history in the commits that made them, and the page keeps the principles and the examples that make them clear.

### Scope, widened (2026-12-02)

The fact-model page is the worst case of a wider habit, and the habit has a cause. Fixing one page without the cause refills it.

**The cause.** Three instructions together make every session write a ruling into an architecture page as a dated quote:
- `CLAUDE.md`, "Development Workflow": "A design ruling from Alf or Filip enters the page under `docs/architecture/` that owns its subject the day it is given, as a `docs` commit to trunk, by whoever heard it".
- `.claude/agents/principles-architect.md`: the architect applies only rulings it can find in those pages and cites page and section, so a ruling counts only once written there.
- `.claude/skills/delegate-to-subagents/SKILL.md`: a brief carries "the user's rulings for this task, quoted as binding".
Coordinating sessions then asked authors to record rulings "with Alf's words", which turned each into a dated quote.

**The rule instead.** A ruling changes what the page that owns its subject explains, in that page's own voice: the principle and why it holds, with no quote, no attribution and no date. Who decided and when lives in the commit message. A rule an author meets goes to `docs/manual/reference/`; the architecture pages explain. The three instructions are rewritten to say so, and the architect cites the page and section that state the principle, not a quote.

**The clean, every page that carries dated rulings,** about 260 attributions over 23 pages on trunk at the time of writing:
- `docs/architecture/`: `fact-model.adoc` (58), `code-generation-triggers.adoc` (39), `defects-as-facts.adoc` (35), `how-to/testing.adoc` (15), `runtime-extension-points.adoc` (13), `emitter-conventions.adoc` (11), `pipeline-overview.adoc` (9), `modeling-discipline.adoc` (4);
- `docs/manual/`: `node.adoc` and `result-types.adoc` (3 each) and one each in about a dozen directive references and `mojo-configuration.adoc`. The manual is the author's, so an attribution there goes without trace;
- main sources: seven Java files carry a dated ruling in a comment, which the comment rule (state the fact, name the live symbol) already forbids.
Each page is rewritten as its Diátaxis kind asks: an explanation keeps principles and examples, a reference states the rule, a how-to the steps. Passages that only restate a ruling fold into the reasoning around them or go.

**A gate keeps it clean.** A check in the roadmap tool (beside `check-transient-citations`) fails the build on a dated attribution (`Alf, 2026-…`, `Filip, …`) or a quoted ruling in `docs/` and in main-source comments. Roadmap items and commit messages stay free to quote: they are the history.

### One write mechanism: the sweep passages

Every relation is staged, `code_graph_class` included, and `graphql_ast_touched_coordinate` is dissolved, the anchors' scope handed over within the reading. Each owner stages its rule's rows, prunes its own slice of the rows the stage lacks (leaf to root, with `ON DELETE CASCADE` collecting what hung off them), and merges only new or changed rows (root to leaf). Deletion is the prune; there is no mark and no sweep. These passages still describe sweeping and are rewritten in the same pass as the de-quoting (section names as of the final staging batch):

`fact-model.adoc`:
- "Ownership: the second axis, and why intent_ dissolves": a gatherer "sweeps its own rows from a list it holds itself"; a kind-split relation's stages "writing and sweeping only its own kind", "a stage never sweeps a row of another's kind", the argument-binding case "writes and sweeps". Each owner prunes its own slice; the kind is part of the slice.
- "Every relation has a grain; derived facts are stored...": a derived relation "marked and swept like any captured row" (staged, pruned and merged); the shared-sources paragraph's "sweep forgets a source", "then sweeps the source itself" and the refused-delete case (say what the readings' own delete does now); per-source derivations "rather than recomputing and sweeping them", "never through a graph's sweep"; an H2 figure for a per-graph sweep (state what it measured, or drop); the stage-write paragraph's `MERGE ... T.TOUCHED_AT` shape and "its mark or a constant" (no mark: constants only); the staging paragraph's chronicle of families and its measurement sentence (one statement of the mechanism: stage, prune leaf to root, filtered merge root to leaf, identity columns, stepped fixpoints, per-graph, per-source and per-document slices; "owes no owner, grain or prune"); "a stage table's merge and sweep" (merge and prune).

`modeling-discipline.adoc`:
- "A missing fact is a capture question first": "marks and sweeps it with the rest of its path rows".
- "Otherwise the facts are derived": "marks and sweeps it like any other".
- "What a stored relation owes": "A sweep." as the third owed thing and its two ways (marked, or staged): one way only, "a prune" of its own slice, the root of the cascade.
- "Where it pinches": "Nothing enforces the sweep", and the decode's clear set and its guard, both now gone. Restate it about the prune: whether a gate checks every stored relation is pruned is open.

`CLAUDE.md`, "Adding a relation to the fact store": a stored relation owes "a mark and a sweep, which is what makes deletion work". It becomes a prune of its own slice.

## Plan

Commits one per distinct change (the clean one per page), each on trunk only after one full verification build covers it (the instruction files and the Java and SQL comments are outside the roadmap-only scope).

### Where rulings live

The documentation follows Diátaxis, and none of its four kinds is a decision record. A ruling therefore lives in two places, each holding a different half of it:

- **What it says now lives in the page that owns its subject,** as that page's kind asks: an explanation states the principle and why it holds, a reference states the rule, a how-to the steps. The page says what is true, never who decided it, when, or what it replaced, so a superseded ruling leaves no trace there; the page simply says the current thing.
- **The record lives in git.** The `docs` commit that captures a ruling is its record, and its message is written to stand alone: the ruling in the words it was given, who signed it off, the passages it changed, and any contradiction it settled with the choice made. The roadmap item whose work raised it may quote it too, while the item lives. Why a passage says what it says is answered by `git log` or `git blame` on that passage.

No decision log, decision record directory or ruling index is added, in `docs/` or beside it: a second home for rulings would drift from the pages as the dated quotes did. The gate (commit 4) keeps the record out of the pages; the capture step (commit 1) makes sure every commit that writes one carries it.

### 1. The cause: capturing a ruling is a decision, not a side effect

The deeper fault is not the quote but how a ruling reached the page: by whoever heard it, the day it was given, as a side effect of the conversation, with nobody checking where it belongs or what it contradicts. Capturing a ruling is a design decision Alf or Filip sign off, and the session's part is gardening: proposing where it goes and keeping the related rulings aligned.

- `CLAUDE.md`, "Development Workflow": the sentence that has a ruling enter the owning page "the day it is given ... by whoever heard it" becomes the capture step. When something a session hears may be a ruling, it asks Alf or Filip whether to capture it. If so, it proposes the page and section that own the subject, shows the passages already written that the ruling touches, and names any it contradicts as a choice for them to make. Nothing enters the docs before that sign-off, and a coordinating session relaying "record this" is not one. Once signed off, the ruling changes what the page explains, in the page's own voice, with no quote, name or date; who decided and when goes in the commit message; a rule an author meets goes to `docs/manual/reference/`. A page on trunk states what is current, an open point is written as open, and a proposal lives in a roadmap item; that is how a reader tells settled from proposed, not by a date.
- `CLAUDE.md`, "Adding a relation to the fact store": "a mark and a sweep" becomes a prune of the owner's own slice, the root `ON DELETE CASCADE` collects from.
- `.claude/agents/principles-architect.md`: when advice rests on something said in conversation that no page states, the architect names it as a candidate ruling for Alf or Filip to sign off, with the page it would change, rather than applying it; l.12 cites "the page and section that state the principle or rule" instead of a ruling (keeping "say it is unwritten, an open question for Alf and Filip"); l.70's owed "mark and sweep" becomes the prune; l.85 and l.114 lose nothing but the word ruling where a principle is meant.
- `.claude/skills/delegate-to-subagents/SKILL.md` l.46: a brief may still quote the user's rulings as binding, being transient like a commit; the line gains that an agent writes no ruling into `docs/` or a comment itself: it hands back a proposed capture (page, section, touched and contradicted passages) for the session to take to Alf or Filip.
- `docs/architecture/principles/development-principles.adoc` § "Documentation names only live tests/code" gains the rule as a principle (docs explain in their own voice, history lives in commits, author rules in the manual reference), with commit 4's check as its enforcer line. The page's 3,500-word budget (`DocSizeBudgetTest`) holds, so the addition displaces text there.

### 2. The prune: one write mechanism, stated once

`modeling-discipline.adoc` § "What a stored relation owes" owns the single statement: an owner stages its rule's rows, prunes its own slice of what the stage lacks leaf to root (the slice including any kind column; the root is what the cascade collects from), and merges new or changed rows root to leaf, citing `RuleText` by `{@link}`-checked name. The two relations still marked, `graphql_ast_touched_coordinate` and `code_graph_class`, are named as exceptions so the page does not contradict the DDL; if C's dissolve of the first has landed when this is written, only the second. Every other passage points there and keeps only what is its own: the per-graph, per-source and per-document slices on `fact-model.adoc`, a defect's slice being its stage on `defects-as-facts.adoc`. Rewritten: the passages the section above lists, plus `fact-model.adoc` l.23 and l.203, `modeling-discipline.adoc` l.49 (a DDL sample with a `touched_at` the DDL no longer has), and the `meta_stage_write_kind` rationale and `meta_stage_write` grain rows in `graphitron-model.sql`. `IdempotentWriter`'s orphan sweep of generated files is another mechanism and stays.

### 3. The clean: gardening every attributed page

The attributed passages are past rulings, and rewriting them in the page's voice is where duplicates, superseded rulings and contradictions surface. They are not resolved silently. The clean goes page by page, `fact-model.adoc` first: the session rewrites what is plain restatement, and brings Alf or Filip, per page, a short list of the rulings that repeat, that a later one replaced, or that disagree, each with a recommendation. A contested passage changes only on their choice, and each page lands as its own commit once its list is settled.

Census on trunk `ddf142a6f3`, by `\b(Alf|Filip)\b`: 221 in 23 `docs/` pages (202 dated); in main sources 53 lines over 15 `.sql` files (35 in `graphitron-model.sql`, among them `COMMENT ON` strings and `meta_*` rationale and grain rows that render into the published schema reference), 9 lines over 8 Java files, and the defect guidance fragment `ROOT_OPERATION_TYPE_TABLE_BOUND.adoc`, which renders into the diagnostics reference; in test sources 28 lines over 20 files.

- Explanation pages keep principles and examples, a reference states the rule, a how-to the steps. A passage that only restates a ruling folds into the reasoning around it or goes. A chronicle (a ruling, then the ruling it replaced) keeps only the current rule.
- Status the date carried is kept in words: `fact-model.adoc:25`'s "One case is settled" beside "not yet settled"; `defects-as-facts.adoc:202`'s "Three rulings narrow that rule" becomes three conditions of the rule; `code-generation-triggers.adoc:353`'s supersession becomes the current rule.
- `fact-model.adoc`: the per-section enforcer line stays, terse, as the page's own preamble requires; the enforcer essays go (l.94, l.119-125). H2 measurements go, their history in the commits. Single-feature cases (l.464-521 and the `@orderBy` paragraph) move: author-facing ones to the directive pages under `docs/manual/reference/` (node, federation, orderBy), contributor-facing ones to the `COMMENT ON` of the relation carrying the fact.
- Main-source comments, Java and SQL alike, and `COMMENT ON` and `meta_*` strings state the fact or name the live symbol. Test-source comments are cleaned too; test string literals (`@DisplayName`, assertion descriptions) stay as provenance, as the roadmap-reference guard treats them. The `undecided` ceiling's javadoc (`testing.adoc:167`) states the emitter gap and the node, the ruling in the commit.
- The manual goes without trace of who decided. Nothing an author cut is restored.

### 4. The gate

A roadmap-tool check `check-dated-attributions`, beside `check-transient-citations` and run at the same phase, failing on `\b(Alf|Filip)\b` followed within one clause by a date (`20\d\d-\d\d`), or preceded by "ruled by", or followed by a colon and a quotation, in: `.adoc` files under `docs/` and under main resources (defect guidance); comment regions of main and test Java; `--` comments and string literals of main `.sql` files. Exempt: `roadmap/` and commit messages (the history), the defect guidance review mark by its exact `// reviewed:` prefix (a data format, `DefectGuidance`), and role statements with no date ("Alf and Filip decide"). Its own tests pin a hit per habitat and each exemption. It lands after the clean, on a tree it passes.

### Not in scope

A generated enforcer roster and a word budget for `fact-model.adoc` are both open questions, left to Alf and Filip rather than created here.

## Retired vocabulary

`mark and sweep`, `marks and sweeps`, `marked and swept`, `swept like any other`, `sweeps its own rows`, said of a staged relation's deletion. Not bare "sweep": the generated-file orphan sweep and other senses stay.
