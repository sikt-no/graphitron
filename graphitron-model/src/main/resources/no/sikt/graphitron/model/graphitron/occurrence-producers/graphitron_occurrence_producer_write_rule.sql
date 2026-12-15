-- Write call rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_write.
-- The table a write producer writes, for an identifying write how many rows one input may match as
-- multiRow was written, and for an insert or an update how many rows it hands its payload's fields:
-- many where one input may match many or the write's field takes a list argument, one otherwise. A
-- delete's match is decided by the key its input covers, which the bindings state, so what it hands
-- is graphitron_occurrence_identifying_write_match's.
SELECT p.graph_name,
       p.coordinate,
       p.kind,
       w.matches,
       CASE WHEN p.kind = 'DELETE' THEN CAST(NULL AS VARCHAR)
            WHEN w.matches = 'MANY'
                 OR EXISTS (SELECT 1 FROM graphitron_argument a
                             WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                               AND a.field_name = f.field_name AND a.is_list)
            THEN 'MANY' ELSE 'ONE' END AS hands,
       w.table_source_name,
       w.table_schema,
       w.table_name
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_producer_write w
    ON w.graph_name = f.graph_name AND w.type_name = f.type_name AND w.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.kind IN ('INSERT', 'UPDATE', 'DELETE')
