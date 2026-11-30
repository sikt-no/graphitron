---
id: R1222
title: "Whether two needs take the same steps is spelled out in two defect rules"
status: Backlog
bucket: cleanup
priority: 5
theme: classification-model
depends-on: []
created: 2026-11-30
last-updated: 2026-11-30
---

# Whether two needs take the same steps is spelled out in two defect rules

## Goal

Whether two path needs take the same steps is stored once, as a path identity per need, and the defect rules that compare paths read it. Today `LIST_ELEMENT_PATHS_DIFFER` (in `graphitron_occurrence_list_element_defect_rule`) and `FILTER_CONDITION_PATHS_DIVERGE` (`graphitron_occurrence_filter_condition_entry_defect_rule`) each compare step count, the table each position reaches, column pairs and method hops, both ways, over four step relations. The second also compares routine hops, which the first does not. A stored identity would reduce each to an equality, and a third rule asking the same question would not write it out again. Raised by principles-architect at the handover of the item that added `FILTER_CONDITION_PATHS_DIVERGE`.
