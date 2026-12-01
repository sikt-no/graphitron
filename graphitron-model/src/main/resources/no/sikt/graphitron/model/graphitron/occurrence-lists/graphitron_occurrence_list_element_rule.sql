-- List element rule: the rows the occurrence-lists stage writes into graphitron_occurrence_list_element,
-- for the occurrences at one depth, the depth binding ?3.
-- An input field read once per element of a list above it: its parent where that is a list, and each
-- list its parent is read per element of, the depth above's stored rows.
SELECT o.graph_name, o.coordinate, p.coordinate AS list_coordinate, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p
    ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  LEFT JOIN graphitron_argument a
    ON p.kind = 'FIELD_ARGUMENT' AND a.graph_name = p.graph_name AND a.coordinate = p.element_coordinate
  LEFT JOIN graphitron_field f
    ON p.kind = 'INPUT_FIELD' AND f.graph_name = p.graph_name AND f.coordinate = p.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'INPUT_FIELD' AND (a.is_list OR f.is_list)
UNION ALL
SELECT o.graph_name, o.coordinate, l.list_coordinate, CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_list_element l
    ON l.graph_name = o.graph_name AND l.coordinate = o.parent_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'INPUT_FIELD'
