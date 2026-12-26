-- A node a @construct builds whose @node names no key slot. A constructed node is no row of a table,
-- so it has no primary key or published key to fall back on: its id encodes the values its
-- @node(keyColumns:) names, and with none it has nothing to encode. Reported once at the @node, where
-- the author writes the key, rather than at each @construct building the type.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'NODE_CONSTRUCTED_KEY_MISSING' AS code, CAST(NULL AS VARCHAR) AS detail,
       'node-key-columns' AS stage
  FROM graphitron_node_constructed nc
  JOIN graphql_directive_application a
    ON a.graph_name = nc.graph_name AND a.coordinate = nc.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
 WHERE nc.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_node_key_slot ks
                                            WHERE ks.graph_name = nc.graph_name
                                              AND ks.type_name = nc.type_name))
