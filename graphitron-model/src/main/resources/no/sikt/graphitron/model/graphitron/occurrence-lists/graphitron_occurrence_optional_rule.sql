-- Optional occurrence rule: the rows the occurrence-lists stage writes into
-- graphitron_occurrence_optional, for the occurrences at one depth, the depth binding ?3.
-- Nullable where it is declared.
SELECT o.graph_name, o.coordinate, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  LEFT JOIN graphitron_argument a
    ON o.kind = 'FIELD_ARGUMENT' AND a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f
    ON o.kind = 'INPUT_FIELD' AND f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND (NOT a.non_null OR NOT f.non_null)
UNION
-- Under an argument or input field a call may be given no value for, the depth above's rows.
SELECT o.graph_name, o.coordinate, CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_optional p
    ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'INPUT_FIELD'
UNION
-- Read per element of a list whose elements may be null.
SELECT o.graph_name, o.coordinate, CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p
    ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  LEFT JOIN graphitron_argument a
    ON p.kind = 'FIELD_ARGUMENT' AND a.graph_name = p.graph_name AND a.coordinate = p.element_coordinate
  LEFT JOIN graphitron_field f
    ON p.kind = 'INPUT_FIELD' AND f.graph_name = p.graph_name AND f.coordinate = p.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'INPUT_FIELD'
   AND (NOT a.item_non_null OR NOT f.item_non_null)
