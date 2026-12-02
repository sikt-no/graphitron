---
id: R1234
title: "Settle when a nullable nesting field is null"
status: Backlog
bucket: feature
priority: 5
theme: codegen-correctness
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# Settle when a nullable nesting field is null

## Goal

The rule for when a nullable nesting field (an object field whose type has no table of its own, its fields read off the parent's row) resolves to `null` is settled, recorded in `code-generation-triggers.adoc` § Producer, and rendered alike by the walk and the store-side projection. Today the three disagree. The recorded rule (Alf, 2026-11-15) says a nesting field is present wherever its parent is and never null on its own account. The walk's `Presence` (`PresenceFragments.check`) still returns `null` where every presence leaf of the subtree is absent. `ProjectionEmitter` states no presence for a nesting field, following the recorded rule. Alf's view on 2026-12-02, not a ruling: the recorded rule is "probably wrong", a nesting field should "probably be null on all null", and it "must be null if any non nullable field is null", so the absence lands on the nesting field rather than as a non-null error on a field the schema promised a value. Spec owes a ruling from Alf or Filip, then the docs change and both renderings. It touches R1131, In Progress, whose plan removes the walk's `Presence` on the recorded rule.
