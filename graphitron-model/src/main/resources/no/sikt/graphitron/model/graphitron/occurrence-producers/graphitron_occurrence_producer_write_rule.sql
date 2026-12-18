-- Write call rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_write.
-- The table a write producer writes and, for an identifying write, how many rows one input may match
-- as multiRow was written. How many rows the write answers is authored, its argument being a list or
-- multiRow written, so no column states it.
SELECT p.graph_name,
       p.coordinate,
       p.kind,
       w.matches,
       w.table_source_name,
       w.table_schema,
       w.table_name
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_producer_write w
    ON w.graph_name = f.graph_name AND w.type_name = f.type_name AND w.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.kind IN ('INSERT', 'UPDATE', 'DELETE')
