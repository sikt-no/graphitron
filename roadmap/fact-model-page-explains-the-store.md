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
