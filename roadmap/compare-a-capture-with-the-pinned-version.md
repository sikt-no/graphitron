---
id: R1286
title: "Compare what the running graphitron captures for a consumer with what its pinned version said"
status: Backlog
bucket: dx
priority: 4
theme: tooling
depends-on: []
created: 2026-12-20
last-updated: 2026-12-20
---

# Compare what the running graphitron captures for a consumer with what its pinned version said

## Goal

A graphitron developer who has captured a consumer's modules with the running graphitron (R1284) can see what changed against the graphitron version the consumer pins: the defects the running version states that the pinned one did not, and the ones it no longer states. Today the only comparison is a separate session in the consumer's repository bumping the plugin and reporting back by hand. Whether that means capturing twice, or reading a store the pinned build left behind, and what the comparison is keyed on across two versions' stores, is this item's to settle; `fact-model.adoc` § "Name the row" bears on whether a predecessor's answer is worth storing.
