-- Root lift defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect, for the fields read off the rows a root field hands back.
-- A field read off the rows a root field hands back, its lift's path stepping through a routine after
-- where the lift starts, at the field: the lift joins from those rows by keys, and a step calling a
-- function is not generated in it yet. The detail is the routine.
SELECT DISTINCT l.graph_name, el.source_name, el.source_line, el.source_column,
       'LIFT_THROUGH_ROUTINE_UNSUPPORTED' AS code, sr.routine_name AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer_lift l
  JOIN graphitron_occurrence o ON o.graph_name = l.graph_name AND o.coordinate = l.coordinate
  JOIN graphitron_occurrence_producer pp
    ON pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate AND pp.start = 'ROOT'
  JOIN graphitron_join_path_step_routine sr
    ON sr.graph_name = l.graph_name AND sr.coordinate = l.coordinate AND sr.target_type = l.path_target_type
   AND sr.position > COALESCE(l.start_position, -1)
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE l.graph_name = ?1 AND l.read = 'COLUMNS'
