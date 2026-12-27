-- One rule's node id decisions in graphitron_occurrence_node_id_type_over_table, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- @nodeId(typeName:) naming a node.
SELECT o.graph_name,
       o.coordinate,
       bt.table_schema || '.' || bt.table_name AS bound,
       'EXPLICIT_TYPE_NAME' AS basis,
       cl.named AS node_type_name,
       bt.table_source_name,
       bt.table_schema,
       bt.table_name,
       CAST(NULL AS VARCHAR) AS discriminating_container,
       'TABLE' AS backing
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'NODE_ID'
  JOIN graphitron_node n
    ON n.graph_name = cl.graph_name AND n.type_name = cl.named
  JOIN graphitron_tabletype bt
    ON bt.graph_name = n.graph_name AND bt.type_name = n.type_name
 WHERE o.graph_name = ?1
