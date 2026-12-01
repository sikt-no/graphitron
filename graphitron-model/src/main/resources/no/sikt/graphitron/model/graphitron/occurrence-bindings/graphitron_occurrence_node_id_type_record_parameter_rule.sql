-- One rule's node id decisions in graphitron_occurrence_node_id_type, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- An argument's or input field's bare @nodeId that a @service takes as a table's generated record, as
-- a parameter: the one node over the record's table, ahead of the field's return table and
-- @mutation(table:), the parameter's type saying which id the method takes. Only where every record
-- the occurrence fills is of that one table.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       nt.table_schema || '.' || nt.table_name AS bound,
       'RECORD_TABLE_NODE_TYPE' AS basis,
       nt.node_type_name,
       nt.table_source_name,
       nt.table_schema,
       nt.table_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = o.graph_name AND cp.landing_coordinate = o.coordinate
   AND cp.fill = 'ARGUMENT' AND cp.call_kind = 'SERVICE' AND cp.record_table IS NOT NULL
  JOIN graphitron_node_table nt
    ON nt.graph_name = cp.graph_name AND nt.table_source_name = cp.record_source_name
   AND nt.table_schema = cp.record_schema AND nt.table_name = cp.record_table AND nt.node_count = 1
 WHERE o.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c2
                    WHERE c2.graph_name = o.graph_name AND c2.landing_coordinate = o.coordinate
                      AND c2.fill = 'ARGUMENT' AND c2.call_kind = 'SERVICE' AND c2.record_table IS NOT NULL
                      AND NOT (c2.record_source_name = nt.table_source_name
                               AND c2.record_schema = nt.table_schema AND c2.record_table = nt.table_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member m2
                    WHERE m2.graph_name = o.graph_name AND m2.coordinate = o.coordinate
                      AND m2.stated_by = 'SERVICE' AND m2.record_table IS NOT NULL
                      AND NOT (m2.record_source_name = nt.table_source_name
                               AND m2.record_schema = nt.table_schema AND m2.record_table = nt.table_name)))
