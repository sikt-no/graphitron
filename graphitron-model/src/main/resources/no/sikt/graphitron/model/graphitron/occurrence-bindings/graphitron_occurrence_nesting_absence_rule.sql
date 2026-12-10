-- The nesting occurrences at the depth ?2 binds that the query can prove absent, and whether any or
-- all of their members decide it. A member is a field of the nesting occurrence; it is provable where
-- it has absence columns, or where it is a nesting field with a row here, decided a depth below.
-- Every other member is unprovable: the query runs none to decide. ANY where a provable member is
-- non-null; else ALL where some member is provable and none is unprovable; else no row, never absent.
-- The stage applies it a depth at a time from the deepest, so a nesting field's own row is there
-- before its parent's is decided.
SELECT n.graph_name,
       n.coordinate,
       CASE WHEN EXISTS (SELECT 1
                           FROM graphitron_occurrence m
                           JOIN graphitron_field f
                             ON f.graph_name = m.graph_name AND f.coordinate = m.element_coordinate
                          WHERE m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
                            AND m.kind = 'FIELD' AND f.non_null
                            AND (EXISTS (SELECT 1 FROM graphitron_occurrence_absence_column ac
                                          WHERE ac.graph_name = m.graph_name AND ac.coordinate = m.coordinate)
                                 OR EXISTS (SELECT 1 FROM graphitron_occurrence_nesting_absence na
                                             WHERE na.graph_name = m.graph_name AND na.coordinate = m.coordinate)))
            THEN 'ANY' ELSE 'ALL' END AS mode
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
 WHERE n.graph_name = ?1 AND o.depth = ?2
   -- Some member is provable.
   AND EXISTS (SELECT 1
                 FROM graphitron_occurrence m
                WHERE m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
                  AND m.kind = 'FIELD'
                  AND (EXISTS (SELECT 1 FROM graphitron_occurrence_absence_column ac
                                WHERE ac.graph_name = m.graph_name AND ac.coordinate = m.coordinate)
                       OR EXISTS (SELECT 1 FROM graphitron_occurrence_nesting_absence na
                                   WHERE na.graph_name = m.graph_name AND na.coordinate = m.coordinate)))
   -- And a provable member is non-null, or no member is unprovable.
   AND (EXISTS (SELECT 1
                  FROM graphitron_occurrence m
                  JOIN graphitron_field f
                    ON f.graph_name = m.graph_name AND f.coordinate = m.element_coordinate
                 WHERE m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
                   AND m.kind = 'FIELD' AND f.non_null
                   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_absence_column ac
                                 WHERE ac.graph_name = m.graph_name AND ac.coordinate = m.coordinate)
                        OR EXISTS (SELECT 1 FROM graphitron_occurrence_nesting_absence na
                                    WHERE na.graph_name = m.graph_name AND na.coordinate = m.coordinate)))
        OR NOT EXISTS (SELECT 1
                         FROM graphitron_occurrence m
                        WHERE m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
                          AND m.kind = 'FIELD'
                          AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_absence_column ac
                                           WHERE ac.graph_name = m.graph_name AND ac.coordinate = m.coordinate)
                          AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_nesting_absence na
                                           WHERE na.graph_name = m.graph_name AND na.coordinate = m.coordinate)))
