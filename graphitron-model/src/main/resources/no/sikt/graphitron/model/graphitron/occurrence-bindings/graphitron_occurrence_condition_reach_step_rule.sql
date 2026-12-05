-- One step of the reach rule, from the occurrences at the depth ?2 binds to the depth ?3 binds: each
-- field of an input object reached at the depth above that is an input object and not a list. The
-- stage applies it a depth at a time from the seeds graphitron_occurrence_condition_reach_start_rule
-- states until a step reaches nothing new. An occurrence has one parent, so an element reaches each
-- occurrence along one chain and at one depth, and no step states a row an earlier one held.
SELECT r.graph_name, r.slot_coordinate, t.coordinate, CAST(?3 AS INT) AS depth
  FROM graphitron_occurrence_condition_reach r
  JOIN graphitron_occurrence t ON t.graph_name = r.graph_name AND t.parent_coordinate = r.coordinate
  JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
 WHERE r.graph_name = ?1 AND r.depth = ?2 AND ti.type_kind = 'INPUT_OBJECT' AND NOT ti.is_list
