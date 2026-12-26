-- The nodes stage's own defects: two node types answering to one type id, a @node with nothing to be
-- a node of, and a constructed node written resolvable.
-- Two node types answering to one type id, so Query.node has an id it cannot dispatch. Reported at
-- each node over a table's @table, which every such node carries where only some carry @node: a node
-- the backing class publishes is a node without one; a constructed node is reported at its @node, the
-- arm below. The detail is the shared id.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column,
       'NODE_TYPE_ID_SHARED' AS code, n.type_id AS detail, 'nodes' AS stage
  FROM graphitron_node n
  JOIN graphql_directive_application t
    ON t.graph_name = n.graph_name AND t.coordinate = n.type_name
   AND t.directive_name = 'table' AND t.ordinal = 0
 WHERE n.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_node o
                WHERE o.graph_name = n.graph_name AND o.type_id = n.type_id
                  AND o.type_name <> n.type_name))
UNION ALL
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'NODE_TYPE_ID_SHARED', n.type_id, 'nodes'
  FROM graphitron_node_constructed nc
  JOIN graphitron_node n ON n.graph_name = nc.graph_name AND n.type_name = nc.type_name
  JOIN graphql_directive_application a
    ON a.graph_name = n.graph_name AND a.coordinate = n.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
 WHERE nc.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_node o
                WHERE o.graph_name = n.graph_name AND o.type_id = n.type_id
                  AND o.type_name <> n.type_name))
UNION ALL
-- A @node on a type with no @table that no @construct returns. A node is a row of a table or a value
-- a @construct builds, its id encoding that row's or that value's key, so a type with neither has
-- nothing to be a node of. Judged here rather than at the anchor, since whether a @construct returns
-- the type is graphitron_constructed_type, which this stage states. The @table read is the written
-- application, so one that binds no table is not this defect. Reported at the @node; a root operation
-- type draws ROOT_OPERATION_TYPE_TABLE_BOUND alone, and a type that also lacks the interface is both
-- defects, each its own decision for the author.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column,
       'NODE_WITHOUT_TABLE', CAST(NULL AS VARCHAR), 'nodes'
  FROM graphql_directive_application n
 WHERE n.graph_name = ?1 AND (n.directive_name = 'node' AND n.ordinal = 0
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application t
                    WHERE t.graph_name = n.graph_name AND t.coordinate = n.coordinate
                      AND t.directive_name = 'table')
   AND NOT EXISTS (SELECT 1 FROM graphitron_constructed_type ct
                    WHERE ct.graph_name = n.graph_name AND ct.type_name = n.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation r
                    WHERE r.graph_name = n.graph_name AND r.type_name = n.coordinate))
UNION ALL
-- A constructed node whose @node writes resolvable: true. It has no table this subgraph could fetch
-- it from by id, so it is never resolvable here. Reported at the @node.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'NODE_CONSTRUCTED_RESOLVABLE', CAST(NULL AS VARCHAR), 'nodes'
  FROM graphitron_node_constructed nc
  JOIN graphql_directive_application a
    ON a.graph_name = nc.graph_name AND a.coordinate = nc.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
  JOIN graphitron_ast_node_entry ne
    ON ne.graph_name = a.graph_name AND ne.source_name = a.source_name
   AND ne.source_line = a.source_line AND ne.source_column = a.source_column
 WHERE nc.graph_name = ?1 AND ne.resolvable = TRUE
