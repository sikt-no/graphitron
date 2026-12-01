-- Overridden rule: the rows the occurrence-overrides stage writes into graphitron_occurrence_overridden,
-- for the occurrences at one depth, the depth binding ?3.
-- An occurrence whose declaration carries @condition written with override: true.
SELECT o.graph_name, o.coordinate, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
 WHERE o.graph_name = ?1 AND o.depth = ?3
   AND EXISTS (SELECT 1 FROM graphitron_directive_application_arg a
                WHERE a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
                  AND a.directive_name = 'condition' AND a.directive_argument_name = 'override'
                  AND a.value_sdl = 'true')
UNION
-- An argument or input field under one, the depth above's stored rows; a field nested under it
-- filters by its own arguments.
SELECT o.graph_name, o.coordinate, CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_overridden p
    ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
