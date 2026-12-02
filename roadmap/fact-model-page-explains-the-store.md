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
