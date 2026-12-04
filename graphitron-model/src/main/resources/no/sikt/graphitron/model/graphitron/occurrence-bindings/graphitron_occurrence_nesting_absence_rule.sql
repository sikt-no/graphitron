-- The nesting occurrences that can be absent, and by any or all of their column-mapped fields. A
-- nesting occurrence can be absent where a field of it has absence columns, or where a nesting field
-- of it can be absent itself, closed upward from the deepest; a field of either kind is
-- column-mapped. It is ANY where one of its column-mapped fields is non-null, ALL otherwise. The
-- chain of parents is a tree, so the closure ends at its root without a guard.
WITH RECURSIVE absent (graph_name, coordinate) AS (
  SELECT DISTINCT ac.graph_name, ac.nesting_coordinate
    FROM graphitron_occurrence_absence_column ac
   WHERE ac.graph_name = ?1
  UNION ALL
  SELECT o.graph_name, o.parent_coordinate
    FROM absent a
    JOIN graphitron_occurrence o ON o.graph_name = a.graph_name AND o.coordinate = a.coordinate
    JOIN graphitron_occurrence_nesting n ON n.graph_name = o.graph_name AND n.coordinate = o.parent_coordinate
   WHERE a.graph_name = ?1
)
SELECT DISTINCT a.graph_name,
       a.coordinate,
       -- Each column-mapped field, under the nesting occurrence it is a field of.
       CASE WHEN EXISTS (SELECT 1
                           FROM (SELECT ac.graph_name, ac.coordinate, ac.nesting_coordinate
                                   FROM graphitron_occurrence_absence_column ac
                                  WHERE ac.graph_name = ?1
                                 UNION
                                 SELECT m.graph_name, m.coordinate, mo.parent_coordinate
                                   FROM absent m
                                   JOIN graphitron_occurrence mo
                                     ON mo.graph_name = m.graph_name AND mo.coordinate = m.coordinate
                                  WHERE m.graph_name = ?1 AND mo.parent_coordinate IS NOT NULL)
                                mp (graph_name, coordinate, nesting_coordinate)
                           JOIN graphitron_occurrence o
                             ON o.graph_name = mp.graph_name AND o.coordinate = mp.coordinate
                           JOIN graphitron_field f
                             ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                          WHERE mp.graph_name = a.graph_name AND mp.nesting_coordinate = a.coordinate
                            AND f.non_null)
            THEN 'ANY' ELSE 'ALL' END AS mode
  FROM absent a
 WHERE a.graph_name = ?1
