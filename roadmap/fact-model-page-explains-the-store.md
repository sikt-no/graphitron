---
id: R1235
title: "The fact-model page explains the store, and what is not explanation moves to the page that owns it"
status: Backlog
bucket: cleanup
priority: 4
theme: docs
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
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
