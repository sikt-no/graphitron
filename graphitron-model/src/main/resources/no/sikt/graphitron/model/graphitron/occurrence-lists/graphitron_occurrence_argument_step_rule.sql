-- Argument step rule: the rows the occurrence-lists stage writes into graphitron_occurrence_argument_step,
-- for the occurrences at one depth, the depth binding ?3.
-- The occurrence's own step, at its depth below its argument.
SELECT o.graph_name, o.coordinate, o.depth - ao.depth AS depth, o.coordinate AS step_coordinate, o.name,
       COALESCE(a.is_list, f.is_list) AS is_list, COALESCE(a.non_null, f.non_null) AS non_null,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence ao ON ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate
  LEFT JOIN graphitron_argument a
    ON o.kind = 'FIELD_ARGUMENT' AND a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f
    ON o.kind = 'INPUT_FIELD' AND f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
UNION ALL
-- An input field's steps above it are its parent's, the depth above's stored rows.
SELECT o.graph_name, o.coordinate, p.depth, p.step_coordinate, p.name, p.is_list, p.non_null,
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_argument_step p
    ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'INPUT_FIELD'
