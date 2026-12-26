-- A @node(keyColumns:) on a node over a table naming a column the bound table cannot answer to with
-- exactly one column: an entry graphitron_node_key_written_column resolves to nothing. One row per @node,
-- naming the first entry in the order written that fails; the pinned tier yields nothing for the whole
-- list when any position fails. A type whose @table did not resolve is no node over a table, has no
-- entries, and is that defect instead.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'NODE_KEY_COLUMN_UNRESOLVED' AS code, ke.spelling AS detail, 'node-key-columns' AS stage
  FROM graphitron_node_key_written ke
  JOIN graphql_directive_application d
    ON d.graph_name = ke.graph_name AND d.coordinate = ke.type_name
   AND d.directive_name = 'node' AND d.ordinal = 0
 WHERE ke.graph_name = ?1 AND (ke.backing = 'TABLE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_node_key_written_column kc
                    WHERE kc.graph_name = ke.graph_name AND kc.type_name = ke.type_name
                      AND kc.position = ke.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_node_key_written f
                    WHERE f.graph_name = ke.graph_name AND f.type_name = ke.type_name
                      AND f.position < ke.position
                      AND NOT EXISTS (SELECT 1 FROM graphitron_node_key_written_column fc
                                       WHERE fc.graph_name = f.graph_name AND fc.type_name = f.type_name
                                         AND fc.position = f.position)))
