-- Occurrence chain rule: the rows the occurrences stage writes into graphitron_occurrence_chain, for
-- the occurrences this reading wrote at one depth, the depth binding ?3.
-- The types an occurrence's chain has passed through: the type declaring its own field, and every type
-- on its parent's chain, which the depth above wrote.
SELECT o.graph_name, o.coordinate, f.type_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.touched_at = ?2
UNION
SELECT o.graph_name, o.coordinate, ch.type_name, CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_chain ch ON ch.graph_name = o.graph_name AND ch.coordinate = o.parent_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.touched_at = ?2
