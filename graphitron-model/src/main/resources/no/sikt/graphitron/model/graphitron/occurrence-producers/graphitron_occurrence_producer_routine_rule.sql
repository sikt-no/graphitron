-- Routine call rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_routine.
-- The routine a ROUTINE producer calls.
SELECT p.graph_name,
       p.coordinate,
       p.kind,
       r.routine_source_name,
       r.table_schema,
       r.routine_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_producer_routine r
    ON r.graph_name = f.graph_name AND r.type_name = f.type_name AND r.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE'
