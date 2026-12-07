# Graphitron Project - Claude Code Reference

Rules and constraints for working in this repo. The whole repo is the rewrite reactor and in scope. `/docs/` is the source for the public documentation site at `graphitron.sikt.no`; see [Documentation site](#documentation-site) below.

Links elsewhere in this file point at deep references. **Don't fetch them up front;** open one only when its stated trigger applies to the task at hand. The rules and commands here are meant to be self-contained for routine work.

## What graphitron-rewrite is

The next-generation Graphitron generator: a Maven-based code generator that turns GraphQL schemas + jOOQ-generated database models into Java resolvers. The repo root is the reactor, with its parent pom (`graphitron-rewrite-parent`, `10-SNAPSHOT`). Modules: `graphitron-store-functions`, `graphitron-model`, `graphitron`, `graphitron-fixtures-codegen`, `graphitron-sakila-db`, `graphitron-sakila-service`, `graphitron-mcp`, `graphitron-jakarta-rest`, `graphitron-maven-plugin`, `graphitron-sakila-example`, `graphitron-lsp`, `roadmap-tool`, `docs` (plus the `graphitron-tree-sitter-natives` subdirectory). What each one is for: `docs/architecture/reference/modules.adoc`. Developed by Sikt.

## Technology constraints

- **Java 25** for generator code (`<release>25</release>` in the root `pom.xml` and most child modules). Generator implementation may use Java 25 features freely. The parent pom's `requireJavaVersion` enforcer rule fails the build with a clear message when run on a JDK older than 25.
- **Java 17** is the floor in two places, for two different reasons. Generated source files must target 17 because consumers may still be on 17 and we control what syntax appears in those files; `graphitron-sakila-example` compiles emitted sources with `<release>17</release>` to verify that. Separately, `graphitron-jakarta-rest` is hand-written runtime code that consumers put on their classpath, so its `default-compile` execution pins `<release>17</release>` too: **anything you type in that module must compile at 17**, Java 25 syntax there fails the build.
- **jOOQ 3.20.11**, **GraphQL-Java 25.0**, **JUnit 6.1.3 + AssertJ 3.27.7**, **PostgreSQL 42.7.13** (Testcontainers 2.0.5). Versions are pinned in the root `pom.xml` properties; don't add dependencies without checking that pom first.

## Environment (agent sessions)

Maven 3.9.11 at `/opt/maven`; Java 25 default. Pre-configured, no installation needed.

Verify before building:

```bash
mvn -version  # expect "Java version: 25.x"
```

If `mvn -version` reports Java 21, the session inherited a stale `JAVA_HOME`; see `.claude/web-environment.md` for the JDK 25 install + `JAVA_HOME` export. The parent pom's enforcer fails loudly with "Detected JDK … 21", so this is not silent.

**Claude Code Web** uses a web-sandbox setup (no Docker, native PostgreSQL via `-Plocal-db`). The SessionStart hook runs asynchronously and warms the full reactor build in the background; a PreToolUse guard holds your first `mvn`/`mvnd` command until the warm-up finishes, so an unusually long first invocation is the guard waiting, not a hang. For PostgreSQL/Testcontainers errors there, see `.claude/web-environment.md`.

**Prefer `mvnd` over `mvn` in web sessions.** The hook installs mvnd (Maven Daemon) and warms its daemon, so repeat Maven commands skip the 3-8 s JVM start that plain `mvn` pays each time. Every `mvn` command in this file works verbatim as `mvnd`; behaviour is identical (mvnd runs modules in parallel by default, which the test suite supports and CI enforces with `-T 1C`). If `mvnd` is absent its install failed; plain `mvn` is always correct. One quirk: don't combine `mvnd` with `-q` when you need a tool's stdout (it can be swallowed); details in `.claude/web-environment.md`.

**Give your session its own local Maven repository.** Sessions on one machine share `~/.m2`, and the workflow puts several of them there at once: the reviewer rule wants a different session, and worktrees under `.claude/worktrees/` are how that is usually arranged. Installs are the only writes, so they are the only thing that collides, and a concurrent `mvn install` replaces the `no.sikt:*:10-SNAPSHOT` artifacts another session is resolving mid-build. Add both flags to every `mvn` / `mvnd` invocation, not just the verification build:

```bash
-Dmaven.repo.local=$HOME/.m2-<session>/repository \
-Dmaven.repo.local.tail=$HOME/.m2/repository
```

The first sends this session's installs somewhere nobody else reads. The second is Maven 3.9's chained local repository: the resolver reads the head first, falls back to the tail, and never writes to the tail, so the shared cache of third-party releases stays shared instead of being downloaded again, which on a populated machine is tens of gigabytes. After one full `install` the head holds this session's own snapshots, so a scoped `-pl` build resolves upstream modules from artifacts it built itself.

Without it the failure is easy to misread, because your tree is clean and your diff is unrelated: a scoped build fails to compile against a helper that is plainly in the source tree, or a test fails on a relation your DDL plainly declares. Suspect the shared repository before you suspect your own change, and compare the installed jar's *content* rather than its timestamp, since the clobbering write is recent by definition and so looks fresh.

## Common commands

```bash
# Build the rewrite (always include -Plocal-db; see footgun below). -T 1C builds independent modules side by side, as CI does
mvn install -Plocal-db -T 1C

# Regenerate roadmap/README.md from item front-matter
mvn -pl roadmap-tool exec:java -q

# Inner loop: generator tests only, no PostgreSQL. Assumes a prior full install
mvn test -pl :graphitron -Plocal-db -DexcludedGroups=execution

# Does it compile at all? Skips the tests; the {@link} reference gate still runs, it is part of compiling
mvn install -Plocal-db -Pquick
```

The full install is fast; it is the *verification build* defined under "Building and testing" below. The scoped command above is for the inner loop only: it reads the *installed* artifacts of every upstream module, so add `-am` (also-make) whenever an upstream module changed in this session, and `-amd` (also-make-dependents) when you need the modules downstream of your edit rebuilt. A bare `-pl` on a dirty upstream produces stale results silently, and on a shared local repository it can read an artifact no session in this worktree built at all, which is what the per-session repository above removes. `docs/architecture/how-to/testing.adoc` is the full command reference.

## Building and testing

The `mvn install -Plocal-db` command above runs the full pipeline (build-fixtures → test → compile-spec → execute-spec). That full install is the **verification build**: the check a tree passes before it is pushed. Prefer it over targeted `-pl` builds for anything you intend to trust as verification, and never push a tree it did not cover. Coverage survives a rebase by judgment, not by ritual: every commit already on trunk passed its own verification build, so when a rebase brings in only changes that plainly cannot interact with yours (disjoint files, no shared build surface: say another item's roadmap metadata against your generator change), the two green builds jointly cover the merged tree and yours carries forward; where a cheap targeted check exists for the one touching point (a `mvn -pl roadmap-tool exec:java -q` regenerate after concurrent roadmap edits), run it instead of a full rebuild. The criterion is symmetric interaction, not which side carries code: incoming generator code against your markdown-only commit carries forward just as cleanly as the reverse. Rebuild before pushing when either side touches build configuration or anything the other side reads, or when in doubt. The judgment covers incoming rebased changes only: a new commit of your own always needs a verification build that covers it. The session flow in "Git Workflow" below and the `publish` skill both lean on this definition rather than restating it.

**A roadmap-only diff owes a scoped build, not the whole reactor.** A tree whose own commits are entirely under `roadmap/` is verified by `mvn verify -pl roadmap-tool,docs`, which runs every build step that reads `roadmap/` and nothing else. One file outside `roadmap/` in your own commits and you owe the full build. Three precisions, or the rule gets misread:

- `verify`, not `install`, and no `-Plocal-db`: neither module declares that profile, so passing it earns a Maven warning and nothing else. The catalog-jar footgun below lives in `graphitron-sakila-db`, which this scope does not touch.
- Like every scoped `-pl` command here it reads the *installed* artifacts of upstream modules, so it assumes a prior full install in the session. For a roadmap-only diff that is sound rather than a caveat: nothing you changed is upstream of these two modules, so a stale upstream cannot mask your change.
- The predicate is on **your own commits**, not on the tree, so it composes with the carry-forward judgment above rather than replacing it.

This is not "skip the build for markdown": both halves of the scope catch faults that happen. A stale `roadmap/README.md` fails `verify-roadmap-readme`, and an item body is rendered into the published site, so its prose can fail `check-adoc-xrefs` in `graphitron-docs`. What holds the rule up is that no build step and no test outside those two modules reads roadmap content a roadmap-only diff can change; `check-roadmap-consumers` and the roadmap-consumer guard in `graphitron`'s test tier fail the build when a third module starts naming a path into `roadmap/`.

Reach for the deeper docs only when the task requires it:

- Writing or changing a test that reads the fact store: it starts from a fact document, and `docs/architecture/how-to/testing.adoc` § "What a test is built out of" says where one goes and how a test reads it.
- Adding/structuring tests, or unsure which tier (unit vs pipeline vs compilation vs execution) to put a test in: `docs/architecture/how-to/testing.adoc`, which carries the tier names, locations, decision rubric, and per-tier commands. For *why* the tiers are shaped that way: `docs/architecture/principles/development-principles.adoc`.
- Navigating the sealed variant hierarchy, classification taxonomy, or runtime extension points: `docs/architecture/index.adoc`.
- Diagnosing build/test failures specific to the web sandbox: `.claude/web-environment.md`.

**Footgun: catalog-jar clobber.** Omitting `-Plocal-db` silently empties the jOOQ catalog jar. A build that compiles `graphitron-sakila-db`'s tests then stops there, `package no.sikt.graphitron.rewrite.test.jooq does not exist`; one that skips test compilation (`-Pquick`) installs the empty jar, and pipeline tests downstream fail with `UnclassifiedType` / `NoSuchElement` / "table … could not be resolved" cascades. Recovery: rerun with `-Plocal-db`.

**Sub-module gotcha (handled): reactor siblings.** Every graphitron goal, `generate` and `dev` among them, reads a reactor sibling from its own output: its `target/classes`, else its jar in `target`, in the place Maven put the module, falling back to the installed copy only where the sibling has no output. The workspace is every module under the outermost aggregator, so a class added to a sibling since its last `mvn install` is seen rather than refused as undeclared. See the "Multi-module projects" note in `docs/architecture/how-to/dev-loop-internals.adoc`.

**Javadoc `{@link}` reference gate.** The main compile of every in-scope module runs javac's `-Xdoclint:reference/protected` and fails the build on a dangling `{@link}`/`{@see}` in a public or protected member's comment, so a link that names a live symbol is build-enforced. It costs nothing beyond compiling, so there is no switch for it and `-Pquick` keeps it. A module outside its scope sets `graphitron.doclint` to `-Xdoclint:none`; `JavadocReferenceGateTest` pins which do. When the gate fires, repoint the link to the current symbol; only downgrade to `{@code}` when the target genuinely is not a resolvable symbol (generated-only, or another module's non-dependency internals), never merely to silence the tool.

## Adding a relation to the fact store

Every fact in the store is there because somebody decided it was worth capturing in the model. Nothing arrives because it was available.

**Start with provenance.** Either the fact comes from a corpus outside the store (the SDL documents, the classpath, the jOOQ catalog, the configuration, the Java sources) or it is derived from facts the store already holds. Everything else follows from which.

**From a corpus:** capture it into a family shaped by the questions we expect to ask against that corpus, not by the shape the corpus happens to have. Mirroring the corpus feels neutral and is not: a family that describes its source without saying what any of it is for leaves every consumer deriving the same thing again at query time. Start from the use sites, then normalize against the queries that actually get written.

**Otherwise it is derived,** and gathering is kept apart from deriving. Put the base facts in first; derive in the anchoring phase, which is the gatherer's last step. It is last because aggregating needs the base facts for the whole corpus, not for one document. Base and aggregated facts answer different questions and facts are additive, so neither replaces the other. And SQL is very good at deriving tables: once the base facts are in, the aggregation is a statement rather than code.

**Anchor into a table, never a view.** A table carries a primary key, foreign keys, uniques and checks, which is how integrity rules live in the database rather than in the code that fills it. A view carries none of them.

**A relation filled from several sources is a supertype with a subtype per source,** each written by its owner; a view unioning the sources states a missing supertype.

**Reads go upstream only.** `meta_gatherer_dependency` names the upstream families a gatherer may reach during anchoring. Reading a family that runs later does not work: best case the rows are not there yet, worst case they are there and subtly wrong.

**A stored relation owes three things:** an owner, which is the code that writes it, declared in `meta_relation`; a grain, said as a sentence that finishes cleanly; and a mark and a sweep, which is what makes deletion work, since the sweep is what lets `ON DELETE CASCADE` collect anything that hung off a thing the corpus no longer has.

The `intent_` family follows none of this. It accumulated before the discipline settled and is dissolving; do not take a shape found there as precedent.

Full version: `docs/architecture/explanation/modeling-discipline.adoc`.

## Writing style

Do not write em dashes (—) into prose you author. Use a comma, semicolon, colon, or restructure the sentence instead. This binds what you write; it is style guidance with no build gate, and the em dashes already in the tree are not a cleanup backlog. Leave them alone unless you are rewriting the sentence anyway.

In `.adoc` files, use AsciiDoc table syntax (`[cols="..."]` + `|===` block) for tables; the markdown form (`| col | col |` header followed by a `|---|---|` separator) renders as paragraph text with literal pipes. The roadmap-tool `check-adoc-tables` step fails the build on any such row outside a structural block.

When writing roadmap items, state the goal first, then the plan that reaches it, glossing project terms on first use; `roadmap/workflow.adoc` § Item file conventions owns the body shape.

## Javadoc conventions

Comments and javadoc name live things, never transient ones. A roadmap item id (`R<n>`) or a `roadmap/<slug>` path is transient: items get renumbered, ship and leave a numbering gap, or get discarded, so a comment that leans on one is stale the moment the item moves. Do not cite roadmap items in javadoc or implementation comments. Instead, reference a live symbol with `{@link}` (compiler- and javadoc-checked, so it cannot silently rot), reference the published docs (the user manual for author-facing behavior, `docs/architecture/` for contributor-facing rationale), or just state the fact and drop the citation. Prefer terse over verbose. The three permanent roadmap artifacts (`roadmap/changelog.md`, `roadmap/workflow.adoc`, `roadmap/README.md`) are not transient items and may be cited by path.

This is enforced mechanically: `RoadmapReferenceGuardTest` (a `graphitron` test-tier meta-test) fails the build if an `R<n>` or `roadmap/<slug>` citation appears in an in-scope module, in either of two lexically-scoped habitats. The comment scan inspects comment and javadoc regions across main and test sources. The string-literal scan inspects string, character, and text-block literals across *main* sources: the rejection messages, invariant-throw messages, and documentation text emitted into generated output that would render a rotting id at a consumer with no `roadmap/` directory. (Test-source string literals citing an item as provenance, a `@DisplayName` or an assertion description, render to no consumer surface and are deliberately out of the string scan's scope.) If the guard fires, rewrite the comment per the above, or, in a message string, state the fact or name the live class/method in prose; do not suppress it.

The same rule covers this file. `RoadmapReferenceGuardTest` parses Java, so the markdown documents an agent reads first sat outside every scan and drifted; the roadmap-tool `check-transient-citations` step now fails the build on an `R<n>` or `roadmap/<slug>` citation in `CLAUDE.md` or `.claude/web-environment.md`. Skill documents under `.claude/skills/` are deliberately out of scope: an id there is worked-example syntax (a `move R<n> to Ready` command shape), not a provenance claim. The sibling `check-module-enumeration` step fails the build when either this file or `docs/architecture/reference/modules.adoc` stops naming a module the root pom declares, so the module list above cannot silently fall behind the reactor.

When a change retires a symbol or mechanism, declare the retired vocabulary in the roadmap item's body (a `## Retired vocabulary` section) and run the retirement sweep at the Done gate; see the "Retirement sweep" check in `roadmap/workflow.adoc`.

## Interaction style

Do not use the `AskUserQuestion` tool for open-ended design dialog or spec exploration. The structured multi-choice format constrains a conversation that should be free-flowing prose, and the user has explicitly flagged it as friction. Surface design forks inline: state the choice, give your recommendation and the reasoning, invite redirect. The user answers with a sentence, pushes back on the framing, or pivots, none of which fit the question/options shape. Reserve `AskUserQuestion` for genuinely bounded decisions where the option set is closed and prose framing would be wasteful (for example "discard the merge conflict or keep your local copy"); even there, prose first is usually fine.

## Editing large files

Prefer many small `Edit` calls over one large `Write` when trimming or rewriting a long file. Full-file writes on plans/docs of ~300+ lines tend to time out mid-response and leave the file half-written. Sequence of targeted `Edit` calls (remove section A, remove section B, replace section C) is both safer and faster.

## Documentation site

`/docs/` is a Maven module (`graphitron-docs`, packaging `pom`) that renders an AsciiDoc site to `docs/target/generated-docs/`; on a trunk push the `build` job in `.github/workflows/rewrite-build.yml` renders it after the reactor and `docs-deploy` publishes it to GitHub Pages. The contributor-facing architecture docs under `/docs/architecture/` and the roadmap under `/roadmap/` also render into the site. PR preview builds run through `.github/workflows/preview-docs.yml` and upload `target/generated-docs/` as a workflow artifact. Doc changes ship through the same trunk-based flow as code; PR breakage on `.adoc` files fails CI.

To skip the AsciiDoctor render in a local build (saves ~10s of JRuby startup):

```bash
mvn install -P!docs -Plocal-db
```

## Development Workflow

**Before editing the reactor, confirm a roadmap item covers the change.** If none exists, file a Backlog item first via the `roadmap` skill; this applies even to "fix this error" / "make it accept X" framings. The default when unsure is to file a Backlog stub and ask whether to skip the gate, not to implement and ask later; the case for bypassing the pipeline is the user's to make.

**Size is not an exemption.** The documented workflow applies to *every* change in the reactor, including one-line patches, "trivial" bug fixes, and obvious-looking corrections. Small or urgent-feeling does not mean skip the roadmap item, the Spec → ... → Done states, or the reviewer-rule gates; a bug fix moves through the same pipeline as a feature. If the workflow genuinely should be short-circuited for a given fix, that is the user's call to make explicitly, not a default you reach for because the change looks simple.

Every change moves Backlog → Spec → Ready → In Progress → In Review → Done. Each item has its own file in `roadmap/` carrying YAML front-matter (`status:`, `bucket:`, etc.); `roadmap/README.md` is the rendered roll-up, regenerated by `mvn -pl roadmap-tool exec:java -q`. Reviewer must be a different party than the author (for Spec → Ready) and the implementer (for In Review → Done). Any session can add Backlog items.

**Fast-forward trunk before and after every transition.** Because we work trunk-based and many sessions edit `roadmap/` concurrently, bracket each state change with a trunk sync on both ends: fast-forward trunk into your branch *before* you make the transition (so you transition from the roadmap's true current state and don't clobber another session's edit or miss a sign-off/reopen), and push your branch and fast-forward trunk *after* you commit it (so the new state is visible before anyone acts on it). See the Publishing section of `roadmap/workflow.adoc`.

When transitioning a roadmap item between states, or unsure of the file conventions for a new item, consult `roadmap/workflow.adoc` for the full state table and canonical paths.

**Consult the `principles-architect` subagent; it is a step, not an option.** Consult it when a node or item is taken up, at a design fork, and before handing work over for harvest or review; the handover names what it raised and what the author did with it. It is read-only and advisory and gives no verdict: the author weighs it, and Alf and Filip decide. A ruling reaches a page only as a decision Alf or Filip sign off: the session proposes the page, the passages it touches and any it contradicts, and the page then states it in its own voice, the record in the commit message (`roadmap/workflow.adoc`, the architect paragraph); the architect reads those pages, so that is how a ruling reaches every session. Reviewer-rule gates stay with `srp` / `reviewer-prompt`, which hand off to a *different* Claude Code session; identity is the `https://claude.ai/code/session_<id>` trailer on each commit, not git author.

## Git Workflow

Trunk-based development against `claude/graphitron-rewrite`.

**Standing permission.** The user authorizes pushing committed work from your feature branch to `claude/graphitron-rewrite` (fast-forward only) without asking each time; do not force-push trunk; do not push to other branches (e.g. `main`) without asking. `claude/graphitron-rewrite` is the integration trunk for all rewrite work, so if your session was started on a different feature branch, that is expected: keep developing on that branch and additionally fast-forward `claude/graphitron-rewrite` as the final step of the session flow below.

**Commit subjects follow [Conventional Commits 1.0.0](https://www.conventionalcommits.org/en/v1.0.0/)**, so trunk's history tells a new capability, a fix and a breaking change apart. The shape is `<type>(<scope>)[!]: <description>`, the description a sentence stating what is now true. The scope is the item id, `<type>(R<n>): ...`; a commit no single item covers takes its area, `roadmap`, `docs`, `deps`. The types are `feat` (what an author or consumer can do changes: a new capability, but also a removed argument, a new refusal, a relaxed one or a changed message), `fix` (behaviour corrected to what was intended), `refactor` (changes nothing an author or consumer sees), `perf`, `test`, `docs`, `build`, `ci`, `chore`, and `revert`, whose body names the hash it reverts (reword git's own `Revert "..."` subject before pushing). Roadmap commits are `chore`: `chore(R<n>): <from> -> <to>` for one item, `chore(roadmap): ...` for a regeneration or several items. `!` marks a breaking change, and a `BREAKING-CHANGE:` footer (the hyphenated form, so it is a git trailer beside `Co-Authored-By:`) says what a consumer must change. Whoever puts a commit on trunk gives it its type, rewriting a `wip`, `draft` or `spike` subject on the way, including a co-author's commits taken onto trunk by another session. The convention holds from its cut-over; older history is not rewritten. Concrete examples: the Publishing section of `roadmap/workflow.adoc`.

**Every commit ships to trunk** (including review fixes, docs-only commits, plan updates) unless flagged not-for-trunk by one of:

- a `wip`, `draft` or `spike` commit type (`wip: ...`, `wip(R<n>): ...`, with or without `!`), or
- a branch named `wip/...`, `draft/...`, or `spike/...`, or
- the user saying "don't ship this to trunk yet".

**Session flow:** sync → work + commit → rebase on trunk → verification build → push own branch → fast-forward trunk. This names a build step the old flow left implicit: rebase onto trunk *before* the verification build (defined in "Building and testing" above), so the build verifies the exact tree that gets pushed. In the web sandbox a mid-session rebase that moves `init.sql` re-triggers the jOOQ-catalog cascade; see `.claude/web-environment.md` for the recovery. Trunk is fast-forward only; never force-push it. Force-push-with-lease on your own branch is fine. The exception path: if trunk moves again after your rebase (that is, during the build), rebase again and re-establish coverage before pushing, per the judgment in "Building and testing": full rebuild by default, carried-forward coverage when the incoming commits plainly cannot interact with yours. Never push a tree no verification covers.

**Use the `publish` skill for the push half.** It does the branch push and the trunk fast-forward in one step, and adds what the raw commands cannot: a dirty-tree stop, the wip/draft/spike check against the rules above, a trunk-divergence pre-check that backstops the rare race where trunk moved during your verification build, and network retry. The commands below are the fallback for when the skill is unavailable or the flow has to deviate.

```bash
git fetch origin claude/graphitron-rewrite
git rebase origin/claude/graphitron-rewrite
# ... work, commit ...
git fetch origin claude/graphitron-rewrite
git rebase origin/claude/graphitron-rewrite
mvn install -Plocal-db -T 1C  # verification build, on the exact tree the pushes ship
git push -u origin <your-branch>
git push origin <your-branch>:claude/graphitron-rewrite
```
