-- Reach start rule: the seeds of graphitron_occurrence_condition_reach at depth 0, each element a
-- condition call sees that is an input object and not a list. DISTINCT, an element several
-- occurrences' calls see.
SELECT DISTINCT s.graph_name, s.slot_coordinate, s.slot_coordinate AS coordinate, CAST(0 AS INT) AS depth
  FROM graphitron_occurrence_condition_slot s
  JOIN graphitron_occurrence_input_type ti ON ti.graph_name = s.graph_name AND ti.coordinate = s.slot_coordinate
 WHERE s.graph_name = ?1 AND ti.type_kind = 'INPUT_OBJECT' AND NOT ti.is_list
