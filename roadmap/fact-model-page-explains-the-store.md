---
id: R1235
title: "The fact-model page explains the store, and what is not explanation moves to the page that owns it"
status: In Progress
bucket: cleanup
priority: 4
theme: docs
depends-on: []
created: 2026-12-02
last-updated: 2026-12-04
---

# The fact-model page explains the store, and what is not explanation moves to the page that owns it

## Goal

The architecture pages read as Diátaxis again, and a ruling reaches them only as a decision Alf or Filip sign off. `docs/architecture/explanation/fact-model.adoc` is the worst case: it has grown into a log of dated rulings with quotes, H2 measurements, enforcer essays and cases about single features (Alf, 2026-12-02: "It seems we've started filling it with random crap. This is supposed to be diataxis."), and some 22 other pages and the comments in the sources carry the same dated quotes. When this lands, each page states what is true in its kind's voice, a rule an author meets is in `docs/manual/reference/`, the record of who decided what and when is in git, a session proposes a ruling's capture instead of writing it, and a gate keeps dated attributions out.

The habit has a cause, so fixing the pages without it refills them. Four instructions have every session that hears a ruling write it into the owning page as a dated quote, the day it is given: `CLAUDE.md` "Development Workflow", `roadmap/workflow.adoc` (the architect paragraph, l.41), `.claude/agents/principles-architect.md` (which applies only what pages state), and `.claude/skills/delegate-to-subagents/SKILL.md` (a brief carries rulings "quoted as binding"). Capturing a ruling thus happened as a side effect of the conversation, with nobody deciding that it was a ruling, where it belongs, or what it contradicts (Alf, 2026-12-03: "Capturing rulings is important, but it should not happen as a side effect. It should happen as an active design decision made with a sign off from me or Filip that this is indeed a ruling that should be captured. When we capture it, we should make sure we place it correctly and that related rulings are aligned. Contradictory rulings mean we must make a choice. This means it's a cooperative process where the agents job is to help us groom and maintain a lovely garden.").

The prune passages, prose still describing a mark and a sweep, were part of this item and are R1236's now.

## Plan

### Where rulings live

The documentation follows Diátaxis, and none of its four kinds is a decision record (Alf, 2026-12-03). A ruling lives in two places, each holding a different half of it:

- **What it says now lives in the page that owns its subject,** as that page's kind asks: an explanation states the principle and why it holds, a reference states the rule, a how-to the steps. The page says what is true, never who decided it, when, or what it replaced. A rejected alternative stays only in the present tense, at two grains: an explanation page keeps a "why not X" passage where X is the shape a reader would naturally reach for (a materialized view, say), and a relation's `COMMENT ON` or `meta_relation` rationale keeps the alternative that lost at that relation. Neither carries a measurement or a date; an alternative nobody would propose again lives in git only.
- **The record lives in git.** The commit that captures a ruling is its record, and its message stands alone: the ruling in the words it was given, who signed it off, the passages it changed, any contradiction it settled with the choice made, and the roadmap item whose work raised it, so `git log` on a passage leads to the item body and its alternatives. Why a passage says what it says is answered by `git log` or `git blame` on it.

No decision log, decision-record directory or ruling index is added, in `docs/` or anywhere beside it. `roadmap/changelog.md` (landings, not rulings) and an item's "Other solutions we've considered" section are untouched, and roadmap items stay free to quote.

### What needs sign-off

Every new or changed rule on a page under `docs/architecture/` or `docs/manual/reference/` goes through Alf's or Filip's sign-off, whether a session heard it from them or wrote it while documenting its own design (Alf, 2026-12-03). That is what lets the architect apply what pages state: nothing on a page is a session's unreviewed description. A correction that changes no rule (a renamed symbol, a dead link, prose made to match the DDL) needs none.

### 1. The capture step, with the gate

One commit, the instruction files waiting on Alf's own yes in the authoring session.

- `roadmap/workflow.adoc`, the architect paragraph (l.41), states the capture step once, as the page that owns process: when a session meets something that may be a ruling, or wants to add or change a rule on a page, it asks Alf or Filip whether to capture it; if so it proposes the page and section, shows the passages it touches, and names any it contradicts as a choice for them. Until signed off, a candidate lives in the roadmap item whose work raised it, which is what keeps it out of a session's memory alone. A coordinating session relaying "record this" is not a sign-off. Once signed off, the page changes in its own voice and the commit carries the record (see "Where rulings live").
- `CLAUDE.md` "Development Workflow" replaces its "the day it is given ... by whoever heard it" sentence with a summary of the step pointing to `workflow.adoc`.
- `.claude/agents/principles-architect.md`: l.12 cites "the page and section that state the principle or rule"; l.17 and the output field at l.104 say "principle" or "rests on" for ruling; advice that rests on something said in conversation and stated on no page names it as a candidate for sign-off, with the page it would change, rather than applying it. l.85's "by Alf's or Filip's ruling" stays: it is a role statement, and the gate exempts it.
- `.claude/skills/delegate-to-subagents/SKILL.md` l.46: a brief may still quote the user's rulings as binding, being transient like a commit; an agent writes no ruling into `docs/` or a comment, and hands back a proposed capture (page, section, touched and contradicted passages). `.claude/skills/fact-documents/SKILL.md` l.23 ("The session holds every ruling") is aligned with the step.
- `docs/architecture/principles/development-principles.adoc` § "Documentation names only live tests/code" gains the principle (pages explain in their kind's voice, the record lives in git, rules an author meets in the manual reference), with the gate as its enforcer line, displacing text to stay within its 3,500-word budget (`DocSizeBudgetTest`).
- **The gate**, `check-dated-attributions` in the roadmap tool beside `check-transient-citations`, at the same phase. It fails on `\b(Alf|Filip)\b` followed within one clause by a date (`20\d\d-\d\d`), on `ruled by` followed by a name, on `ruled 20\d\d-` with no name, and on a name followed by a colon and a quotation. Habitats: `.adoc` under `docs/` and under main resources (defect guidance); comment regions of main and test Java; `--` comments and string literals of main `.sql` files; `CLAUDE.md`, `.claude/agents/` and `.claude/skills/`. Exempt: `roadmap/` and commit messages (the history), the guidance review mark by its exact `// reviewed:` prefix (a data format, `DefectGuidance`), and role statements with no date ("Alf and Filip decide"). It lands with this commit, not after the clean, so nothing new is added while the gardening waits on sign-off: a per-file count of the attributions present at landing is its ceiling, the build fails when a file exceeds its ceiling, and the ceiling only falls, each page commit lowering it to zero, as the `undecided` ceiling in `testing.adoc` does. Its own tests pin a hit per habitat and each exemption.

### 2. The gardening: one commit per page

The attributed passages are past rulings, and stating them in the page's voice is where repeated, superseded and contradictory rulings surface. They are not resolved silently. Page by page, `fact-model.adoc` first, the session rewrites what is plain restatement and brings Alf or Filip a short list of the rulings that repeat, that a later one replaced, or that disagree, each with a recommendation. A contested passage changes only on their choice, and a page lands once its list is settled, lowering its ceiling to zero.

- **Each page's commit is the record of what it removed,** because after it `git blame` lands on that commit: per rewritten passage, the attribution removed, verbatim, with the hash of the commit that introduced it (`git log -S`), and the choice made on each contested passage.
- Census on trunk `ddf142a6f3`, by `\b(Alf|Filip)\b`: 221 in 23 `docs/` pages (202 dated, among them `ruled 2026-11-10` and `ruled 2026-11-12` with no name on `fact-model.adoc`); main sources 53 lines over 15 `.sql` files (35 in `graphitron-model.sql`, among them `COMMENT ON` strings and `meta_*` rationale and grain rows that render into the published schema reference), 9 lines over 8 Java files, and the defect guidance fragment `ROOT_OPERATION_TYPE_TABLE_BOUND.adoc`, rendered into the diagnostics reference; test sources 28 lines over 20 files. The source comments are gardened per file group as the pages are.
- Explanation pages keep principles, examples and the present-tense "why not X"; a reference states the rule; a how-to the steps. A chronicle (a ruling, then the ruling it replaced) keeps only the current rule.
- Status the date carried is kept in words: `fact-model.adoc:25`'s "One case is settled" beside "not yet settled"; `defects-as-facts.adoc:202`'s "Three rulings narrow that rule" becomes three conditions of the rule; `code-generation-triggers.adoc:353`'s supersession becomes the current rule.
- `fact-model.adoc`: the per-section enforcer line stays, terse, as the page's preamble requires; the enforcer essays go (l.94, l.119-125). H2 measurements go, their history in the commits. Single-feature cases (l.464-521 and the `@orderBy` paragraph) move: author-facing ones to the directive pages under `docs/manual/reference/` (node, federation, orderBy), contributor-facing ones to the `COMMENT ON` of the relation carrying the fact.
- Skills that cite a page's sections or measurements are updated in that page's commit: `nested-jooq`, `store-performance` (which also points at `meta_relation.rationale` and stage javadoc for alternatives that lost, consistent with "Where rulings live", but at l.360-368 at measurements on `fact-model.adoc` that go) and `reviewer-prompt`.
- Main-source comments, Java and SQL, and `COMMENT ON` and `meta_*` strings state the fact or name the live symbol. Test-source comments are cleaned; test string literals (`@DisplayName`, assertion descriptions) stay as provenance, as the roadmap-reference guard treats them. The `undecided` ceiling's javadoc (`testing.adoc:167`) states the emitter gap and the node, the ruling in the commit.
- The manual goes without trace of who decided. Nothing an author cut is restored.

### Not in scope

- A generated enforcer roster, and a word budget for `fact-model.adoc`: open questions for Alf and Filip.
- Session memory outside the repo also holds dated rulings, some stating the superseded capture rule. It is beyond the gate; a design ruling found there is a candidate capture under the step, not a settled one, and the sessions owning those memories rewrite them.
- The prune passages: R1236.

### Verification

Commit 1 and each page commit that touches an instruction file, Java or SQL take one full verification build; a page commit touching only `docs/` and `roadmap/` takes the scoped `verify -pl roadmap-tool,docs` plus any test class that reads the page (`ArchitectureDocSymbolGuardTest` for the architecture pages).
