---
id: R1269
title: "graphitron:dev reports a regeneration that fails with a runtime exception"
status: Backlog
bucket: bug
theme: tooling
depends-on: []
created: 2026-12-15
last-updated: 2026-12-15
---

# graphitron:dev reports a regeneration that fails with a runtime exception

## Goal

When a schema change makes regeneration in `graphitron:dev` fail with a runtime exception, the developer sees the failure in the dev session's log, as `mvn generate` would show it, instead of nothing. Today the schema watcher schedules the regeneration on a debounce executor, and `DevMojo.regenerate` catches only `MojoExecutionException`, so a runtime exception from the generator (a model-bug guard such as `ProjectionFlip`'s on a `@construct` under a held unit) is kept in the scheduled task's future and never logged: the session stays up, the generated code stays stale, and nothing says why. Since such a guard is reachable from an ordinary schema until the store refuses the shape, the silence costs an author the reason their change did not take.
