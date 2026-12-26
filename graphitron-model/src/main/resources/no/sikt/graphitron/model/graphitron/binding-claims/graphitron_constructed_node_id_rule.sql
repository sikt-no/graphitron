-- A constructed node's own id field: a field of a node a @construct builds that claims @nodeId naming
-- its own type or none, and nothing else. It reads the node's key slots, so it is stated before the
-- element slots that read it.
SELECT DISTINCT f.graph_name, f.coordinate, f.type_name
  FROM graphitron_field f
  JOIN graphitron_node_constructed nc ON nc.graph_name = f.graph_name AND nc.type_name = f.type_name
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = f.graph_name AND cl.coordinate = f.coordinate AND cl.kind = 'NODE_ID'
 WHERE f.graph_name = ?1 AND ((cl.named IS NULL OR cl.named = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = cl.graph_name AND x.coordinate = cl.coordinate
                      AND x.kind <> 'NODE_ID'))
