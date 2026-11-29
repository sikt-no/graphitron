---
id: R1215
title: "A capture dated no later than its graph's last reading is refused"
status: In Review
bucket: bug
priority: 2
theme: testing
depends-on: []
created: 2026-11-29
last-updated: 2026-11-29
---

# A capture dated no later than its graph's last reading is refused

## Goal

A capture of a graph dated no later than that graph's last reading fails at once, naming both instants, instead of quietly keeping rows the reading no longer states. Every relation sweeps the rows a reading did not mark by the reading's instant, so a second reading at the first's instant takes the first's rows for its own. A test probe recapturing a scenario at its fixed clock, with the schema file in a new folder, left the old file's directive applications beside the new ones; three stages then met one key twice and H2 refused the merge, and where no stage met them the stale rows would simply have stayed. `graphitron:dev` dates each reading to the microsecond and is not affected; the guard is for callers that choose their own instant, which in practice means tests.

`ModelCapture.capture` checks the graph's `store_graph.last_captured` before writing anything, and refuses a reading not after it as a generator bug. `WarmStartRefreshTest` captures once, then shows the same instant and an earlier one refused and a later one accepted.

Landed on Alf's go 2026-11-30, built green with the code_graph_class stage range on the R1131 stack 413028b188; Spec→Ready review waived, In Review→Done review owed.
