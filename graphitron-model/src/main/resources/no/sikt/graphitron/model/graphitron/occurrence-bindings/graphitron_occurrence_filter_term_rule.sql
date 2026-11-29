-- A row input binding a column or a node id, which the field's filter compares.
SELECT r.graph_name,
       r.coordinate,
       r.table_source_name,
       r.table_schema,
       r.table_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_row_input r
 WHERE r.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_occurrence_column c
                WHERE c.graph_name = r.graph_name AND c.coordinate = r.coordinate)
    OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                WHERE n.graph_name = r.graph_name AND n.coordinate = r.coordinate))
