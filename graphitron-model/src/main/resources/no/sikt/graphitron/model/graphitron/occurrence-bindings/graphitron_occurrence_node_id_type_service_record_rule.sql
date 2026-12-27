-- One rule's node id decisions in graphitron_occurrence_node_id_type_over_table, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- An argument's or input field's bare @nodeId that a @service takes as a table's generated record, as
-- a parameter or as a bean member: the one node over the record's table, ahead of the field's return
-- table and @mutation(table:), the record's type saying which id the service takes. Only where every
-- record the occurrence fills is of that one table, as graphitron_occurrence_service_record states
-- them.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       nt.table_schema || '.' || nt.table_name AS bound,
       'RECORD_TABLE_NODE_TYPE' AS basis,
       nt.node_type_name,
       nt.table_source_name,
       nt.table_schema,
       nt.table_name,
       CAST(NULL AS VARCHAR) AS discriminating_container,
       'TABLE' AS backing
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_occurrence_service_record r
    ON r.graph_name = o.graph_name AND r.coordinate = o.coordinate
  JOIN graphitron_node_table nt
    ON nt.graph_name = r.graph_name AND nt.table_source_name = r.table_source_name
   AND nt.table_schema = r.table_schema AND nt.table_name = r.table_name AND nt.node_count = 1
 WHERE o.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_service_record r2
                    WHERE r2.graph_name = o.graph_name AND r2.coordinate = o.coordinate
                      AND NOT (r2.table_source_name = nt.table_source_name
                               AND r2.table_schema = nt.table_schema AND r2.table_name = nt.table_name)))
