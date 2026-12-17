-- Identifying write null clear rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write_null_clear, off graphitron_occurrence_identifying_write_column
-- just staged. Every column a nullable reference of an update's input carries, a node id carried back
-- to the written table through one foreign key, and what an explicit null for the reference does to
-- it. KEPT: the column names the row, as the reference's own KEY or another input's KEY or FILTER, a
-- column the row's own node id encodes among them, or another input present on every call sets it,
-- so the null leaves it to them. SHARED: other inputs a call may leave
-- out set it, so the null clears it only where none of them is given a value, which only the call can
-- say. CLEARED: nothing else binds it, so the null sets it null.
SELECT c.graph_name, c.coordinate, c.input_coordinate, c.column_name, c.kind,
       CASE WHEN c.role = 'KEY'
                 OR EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column h
                             WHERE h.graph_name = c.graph_name AND h.coordinate = c.coordinate
                               AND h.column_name = c.column_name AND h.input_coordinate <> c.input_coordinate
                               AND (h.role IN ('KEY', 'FILTER')
                                    OR h.role = 'SET'
                                       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_optional ho
                                                        WHERE ho.graph_name = h.graph_name
                                                          AND ho.coordinate = h.input_coordinate)))
            THEN 'KEPT'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column s
                          WHERE s.graph_name = c.graph_name AND s.coordinate = c.coordinate
                            AND s.column_name = c.column_name AND s.input_coordinate <> c.input_coordinate
                            AND s.role = 'SET')
            THEN 'SHARED'
            ELSE 'CLEARED' END AS clears
  FROM graphitron_occurrence_identifying_write_column c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.input_coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND NOT f.non_null
 WHERE c.graph_name = ?1 AND c.kind = 'UPDATE' AND c.role IN ('KEY', 'SET')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried x
                WHERE x.graph_name = c.graph_name AND x.coordinate = c.input_coordinate)
