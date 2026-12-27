-- One rule's node id decisions in graphitron_occurrence_node_id_type_over_table, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- A bare @nodeId on an output field with no @reference: its declaring type, a node.
SELECT o.graph_name,
       o.coordinate,
       bt.table_schema || '.' || bt.table_name AS bound,
       'CONTAINING_NODE_TYPE' AS basis,
       f.type_name AS node_type_name,
       bt.table_source_name,
       bt.table_schema,
       bt.table_name,
       CAST(NULL AS VARCHAR) AS discriminating_container,
       'TABLE' AS backing
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'NODE_ID' AND cl.named IS NULL
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_node n
    ON n.graph_name = f.graph_name AND n.type_name = f.type_name
  JOIN graphitron_tabletype bt
    ON bt.graph_name = n.graph_name AND bt.type_name = n.type_name
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name = 'reference'))
