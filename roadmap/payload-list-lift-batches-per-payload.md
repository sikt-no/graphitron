---
id: R1300
title: "A root field returning a list of payloads lifts once per payload, not once over all"
status: Backlog
bucket: bug
priority: 6
theme: classification-model
depends-on: []
created: 2026-12-24
last-updated: 2026-12-24
---

# A root field returning a list of payloads lifts once per payload, not once over all

## Goal

A payload field lifted after a root field (a write's payload, a routine read's) runs one statement over every record the root field handed, whatever the shape of the root field's value. Today the lift runs once per payload object: a root field returning a list of payloads, such as `addFilms(in: [FilmInput!]!): [FilmAdded!]`, each wrapping its own written row, issues one statement per payload. That breaks "we always batch" (Alf, 2026-12-24: "Vi skal alltid batche ... Løft skjer etter load"). No fixture has the shape today, and a mutation normally has one payload wrapping many results, so this is filed rather than built with the payload lift step of R1228.

The fix gathers the handed records across all payloads of the root field, lifts them once, and scatters the answers back to each payload in input order, as the lift already does within one payload.
