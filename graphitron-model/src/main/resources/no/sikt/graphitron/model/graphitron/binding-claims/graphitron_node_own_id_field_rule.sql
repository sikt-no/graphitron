-- A field that is its node's own id by convention: id: ID on a node type, of either backing, or on a
-- type implementing Node, with no claim saying it is something else, a @nodeId, a foreign @nodeId or a
-- @field naming a column. Every reader asking whether a field is such an id reads this.
SELECT f.graph_name, f.coordinate
  FROM graphitron_field f
 WHERE f.graph_name = ?1 AND (f.field_name = 'id' AND f.named_type = 'ID'
   AND (EXISTS (SELECT 1 FROM graphitron_node n
                 WHERE n.graph_name = f.graph_name AND n.type_name = f.type_name)
        OR EXISTS (SELECT 1 FROM graphql_implements_interface ii
                    WHERE ii.graph_name = f.graph_name AND ii.type_name = f.type_name
                      AND ii.interface_name = 'Node'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = f.graph_name AND x.coordinate = f.coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'COLUMN')))
