-- Identifying write match rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write_match, off graphitron_occurrence_identifying_write_column
-- just staged. A delete whose input covers no key matches many rows where @mutation(multiRow: true)
-- admits it; one covering a key matches one row by each input, whatever multiRow says. It hands many
-- where it matches many or its field takes a list argument.
SELECT m.graph_name, m.coordinate, m.matches,
       CASE WHEN m.matches = 'MANY' OR m.list_argument THEN 'MANY' ELSE 'ONE' END AS hands
  FROM (SELECT w.graph_name, w.coordinate,
               CASE WHEN w.matches = 'MANY'
                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                                          WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate
                                            AND c.role = 'KEY')
                    THEN 'MANY' ELSE 'ONE' END AS matches,
               EXISTS (SELECT 1 FROM graphitron_argument a
                        WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                          AND a.field_name = f.field_name AND a.is_list) AS list_argument
          FROM graphitron_occurrence_producer_write w
          JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
          JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
         WHERE w.graph_name = ?1 AND w.kind = 'DELETE') m
 WHERE m.graph_name = ?1
