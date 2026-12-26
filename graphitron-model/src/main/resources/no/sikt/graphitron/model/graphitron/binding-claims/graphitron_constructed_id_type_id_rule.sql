-- The type id each node id field of a type a @construct builds encodes under: a foreign @nodeId's
-- written typeId, its FOREIGN_NODE_ID claim naming it; and a constructed node's own id, the node's
-- type id.
SELECT f.graph_name, f.coordinate, cl.named AS type_id, 'FOREIGN' AS origin
  FROM graphitron_field f
  JOIN graphitron_constructed_type ct ON ct.graph_name = f.graph_name AND ct.type_name = f.type_name
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = f.graph_name AND cl.coordinate = f.coordinate AND cl.kind = 'FOREIGN_NODE_ID'
 WHERE f.graph_name = ?1 AND cl.named IS NOT NULL
UNION ALL
SELECT ci.graph_name, ci.coordinate, n.type_id, 'OWN'
  FROM graphitron_constructed_node_id ci
  JOIN graphitron_node n ON n.graph_name = ci.graph_name AND n.type_name = ci.type_name
 WHERE ci.graph_name = ?1
