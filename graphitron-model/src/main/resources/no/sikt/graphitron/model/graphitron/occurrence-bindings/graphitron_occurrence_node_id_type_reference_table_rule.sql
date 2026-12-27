-- One rule's node id decisions in graphitron_occurrence_node_id_type_over_table, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- A bare @nodeId on an output field with a @reference: the one node over the table it reaches.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       nt.table_schema || '.' || nt.table_name AS bound,
       'TARGET_TABLE_NODE_TYPE' AS basis,
       nt.node_type_name,
       nt.table_source_name,
       nt.table_schema,
       nt.table_name,
       CAST(NULL AS VARCHAR) AS discriminating_container,
       'TABLE' AS backing
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'NODE_ID' AND cl.named IS NULL
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
  JOIN graphitron_node_table nt
    ON nt.graph_name = pn.graph_name AND nt.table_source_name = pn.reached_source_name
   AND nt.table_schema = pn.reached_schema AND nt.table_name = pn.reached_table
   AND nt.node_count = 1
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD'
   AND EXISTS (SELECT 1 FROM graphql_directive_application d
                WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                  AND d.directive_name = 'reference'))
