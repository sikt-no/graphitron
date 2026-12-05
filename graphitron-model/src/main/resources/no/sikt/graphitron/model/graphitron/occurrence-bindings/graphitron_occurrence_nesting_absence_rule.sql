-- The nesting occurrences that can be absent, and by any or all of their column-mapped fields. A
-- nesting occurrence can be absent where a field of it has absence columns, or where a nesting field
-- of it can be absent itself, which graphitron_occurrence_absence_reach closes upward from the
-- deepest; a field of either kind is column-mapped. It is ANY where one of its column-mapped fields
-- is non-null, ALL otherwise.
SELECT a.graph_name,
       a.coordinate,
       -- Each column-mapped field, under the nesting occurrence it is a field of.
       CASE WHEN EXISTS (SELECT 1
                           FROM (SELECT ac.graph_name, ac.coordinate, ac.nesting_coordinate
                                   FROM graphitron_occurrence_absence_column ac
                                  WHERE ac.graph_name = ?1
                                 UNION
                                 SELECT m.graph_name, m.coordinate, mo.parent_coordinate
                                   FROM graphitron_occurrence_absence_reach m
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
  FROM graphitron_occurrence_absence_reach a
 WHERE a.graph_name = ?1
