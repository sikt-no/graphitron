-- Occurrence input type rule: the rows the occurrences stage writes into
-- graphitron_occurrence_input_type, the type each argument and input field occurrence takes and the
-- Java class its values arrive as.
SELECT e.graph_name, e.coordinate, t.type_name, t.kind AS type_kind, COALESCE(ga.is_list, gf.is_list) AS is_list,
       sc.java_class, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence e
  LEFT JOIN graphitron_argument ga ON ga.graph_name = e.graph_name AND ga.coordinate = e.element_coordinate
  LEFT JOIN graphitron_field gf ON gf.graph_name = e.graph_name AND gf.coordinate = e.element_coordinate
  JOIN graphitron_type t ON t.graph_name = e.graph_name AND t.type_name = COALESCE(ga.named_type, gf.named_type)
  LEFT JOIN graphitron_scalar_class sc ON sc.graph_name = t.graph_name AND sc.type_name = t.type_name
 WHERE e.graph_name = ?1 AND e.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND t.kind IN ('SCALAR', 'ENUM', 'INPUT_OBJECT')
