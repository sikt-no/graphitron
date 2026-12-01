-- The nodes stage's own defects: two node types answering to one type id.
-- Two node types answering to one type id, so Query.node has an id it cannot dispatch. Reported at
-- each type's @table, which every node carries where only some carry @node: a node the backing
-- class publishes is a node without one. The detail is the shared id.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column,
       'NODE_TYPE_ID_SHARED' AS code, n.type_id AS detail, 'nodes' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_node n
  JOIN graphql_directive_application t
    ON t.graph_name = n.graph_name AND t.coordinate = n.type_name
   AND t.directive_name = 'table' AND t.ordinal = 0
 WHERE n.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_node o
                WHERE o.graph_name = n.graph_name AND o.type_id = n.type_id
                  AND o.type_name <> n.type_name))
