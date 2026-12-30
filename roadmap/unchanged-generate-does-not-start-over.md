---
id: R1309
title: "Running generate again with nothing changed does not start over"
status: Backlog
bucket: architecture
priority: 6
theme: model-cleanup
depends-on: []
created: 2026-12-30
last-updated: 2026-12-30
---

# Running generate again with nothing changed does not start over

## Goal

A consumer who builds again without having changed the schema, the configuration or the classpath gets the same generated code without waiting for it to be worked out again. Today `graphitron:generate` takes as long the second time as the first: about 18 s for a schema of 188 lines, of which the schema itself accounts for about a third. The rest is Maven, starting the fact store and reading the classpath. Clean builds, CI builds and builds after an edit are not to become slower for it.

The *fact store* is the database graphitron reads its input into and generates from. `generate` keeps it in memory and it is gone when the goal ends, so each run reads and derives everything again.

## What a spike showed, 2026-12-27

The branch `spike/generate-keeps-its-store` (`d1c4ea5828`, not for trunk) keeps the store under `target/`, and skips deriving graphitron's own facts when every input reads as unchanged.

| | as today | nothing changed | first build | after an edit |
|---|---|---|---|---|
| schema of 188 lines | 18 s | 8.6 s | 21 s | not measured |
| sakila, 8,190 lines | 28 s | 15 s | 34 s | 31 s, 29 s today |

The generated files were the same in every case, also after the output was deleted and after a schema was edited. The first build pays 3 to 6 s to write the store to disk, so the spike is not the answer as it stands.

## Open questions

- **Keep the store, or skip the goal?** Skipping `generate` altogether when a fingerprint of its inputs and its output is unchanged costs the first build next to nothing and could bring an unchanged run near Maven's own 3 s. Not tried. It fails by missing an input, and warnings from the last run would have to be repeated.
- **What counts as an input:** schema files, configuration, the classpath, graphitron's own version, and generated files somebody changed or deleted.
- **If the store is kept,** two items come first. A capture that stopped partway must not read as finished (R1303), which the spike did not check. And a regeneration over a kept store has been seen to stop on a duplicate row where an empty store builds (R1203).
- **Reading the classpath** was 6.3 of the 18 s and is the largest part. Making it cheaper would help every build, clean ones included, and may be an item of its own.
