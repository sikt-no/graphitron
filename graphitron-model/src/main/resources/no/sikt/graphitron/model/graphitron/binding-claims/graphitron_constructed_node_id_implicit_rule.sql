-- A constructed node's own id written as a node's own id may be, by convention
-- (graphitron_node_own_id_field): it reads the node's key slots as a written @nodeId does.
SELECT o.graph_name, o.coordinate, f.type_name
  FROM graphitron_node_own_id_field o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.coordinate
  JOIN graphitron_node_constructed nc ON nc.graph_name = f.graph_name AND nc.type_name = f.type_name
 WHERE o.graph_name = ?1
