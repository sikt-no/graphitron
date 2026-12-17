-- The NESTING members of the nesting occurrences at the depth ?2: each field of one that is a nesting
-- field the query can prove absent, its own graphitron_occurrence_nesting_absence row written a depth
-- below, so the parent's absence can rest on the child's.
SELECT na.graph_name,
       na.coordinate,
       n.coordinate AS nesting_coordinate,
       'NESTING' AS proof
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_occurrence_nesting_absence na ON na.graph_name = m.graph_name AND na.coordinate = m.coordinate
 WHERE n.graph_name = ?1 AND o.depth = ?2
