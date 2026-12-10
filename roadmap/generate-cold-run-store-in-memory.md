---
id: R1248
title: "A cold graphitron:generate holds its fact store in memory"
status: Backlog
bucket: dx
priority: 4
theme: dev-loop
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# A cold graphitron:generate holds its fact store in memory

## Goal

A cold `graphitron:generate` (a fresh `target/`, as every CI run is) no longer pays for a file-backed fact store it will not reuse: measured on a consumer, holding the store in memory cuts the step from 25.1 s to 19.3 s with byte-identical output, and the warm-start path the dev loop relies on keeps its file store. Origin: [issue 589](https://github.com/sikt-no/graphitron/issues/589).
