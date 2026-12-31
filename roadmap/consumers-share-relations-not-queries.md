---
id: R684
title: "No consumer of the store imports another, and a guard says so"
status: Spec
bucket: architecture
theme: classification-model
depends-on: []
created: 2026-08-16
last-updated: 2026-12-31
---

# No consumer of the store imports another, and a guard says so

## Goal

A module that queries the fact store cannot reach into another such module for a query, a condition or an answer shape: a test fails the build when one does. The rule itself is already written, in `docs/architecture/explanation/fact-model.adoc` under "One base, many views": each use of the store owns its own query, and a fact two uses need moves into the model as a relation both read. That page says of it "No gate sees a shared helper". When this lands the cross-module half has a gate, and the paragraph names it.

Narrowed on 2026-12-31 (Alf: "narrow to the guard"). The item was filed to write the doctrine and to guard it; the doctrine landed with R1163 (`3dce3653a`), so what is left is the guard.

## The guard

One test in the mould of `PackageImportDirectionTest`, scanning sources as text from `GuardScope.locateRepoRoot()`, so it needs no dependency on the modules it polices.

* **The consumers are derived, then pinned.** A consumer is a module whose main sources import `no.sikt.graphitron.model.read.StoreHandle`. The test scans for that and compares the set with one it states, so a module that starts querying the store joins the guard by a deliberate edit and never silently. Today that is `graphitron`, `graphitron-lsp`, `graphitron-mcp` and `graphitron-maven-plugin`; the set is taken from the scan when the item is implemented, not from this list.
* **The rule.** No consumer imports a class of another consumer, in main or test sources. `graphitron-model` is the store and is not a consumer.
* **The composition roots.** A module that builds the handle and hands it to consumers has to name them: `graphitron-maven-plugin` today, and whatever R1283 and R1310 add for the agent's own server. Such a module is stated in the test as a composition root, with what it may import of a consumer (its entry points), and is not a general exemption. Whether a composition root may also query the store itself is to be answered from what `DevMojo` does today, and stated.
* **Not vacuous.** The test asserts how many files it scanned and that each stated consumer was found, since a guard whose aim is zero findings is otherwise unfalsifiable.
* **Beside the existing guard.** `graphitron-mcp`'s `StoreClientBoundaryTest` holds that module's own imports and its declared dependencies. This test generalises the import half to every pair in both directions. The dependency half stays there. Whether the import half of that test then goes is decided when this lands.

What a guard cannot see stays said as it is today: inside one consumer, a shared reader class is indistinguishable from ordinary decomposition, so that half is a boundary stated in the page and not a test.

## The page

One edit to `fact-model.adoc`: the sentence "No gate sees a shared helper" is replaced by an "Enforced by" line naming the test and saying what it does not cover. Nothing else on the page changes, and `development-principles.adoc`, which is at its word budget, is not touched.

## Tests

The guard is the test. It is shown to fail by a planted import from one consumer to another, removed again, and the failing output is quoted in the landing.

## Done

* The guard is green with no site excused, and its stated consumers equal what the scan derives.
* The planted import fails it.
* `fact-model.adoc` names it, and the docs module builds.
