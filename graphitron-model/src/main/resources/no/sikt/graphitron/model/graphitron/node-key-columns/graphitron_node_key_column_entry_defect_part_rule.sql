-- The node-key-columns stage's own defects, one part per row: a node whose @node(keyColumns:) pins a
-- key other than the one the table's class publishes as __NODE_KEY_COLUMNS, under the type id the
-- class publishes too. One type id is one wire format, so the two lists must be the same columns in
-- the same order; under a type id of its own the node is a separate identity and its pinned key
-- stands, as a pinned key does over the class's everywhere. Reported at the @node, the pinned columns
-- in order as the first parts and the class's after them, each naming its list. A pinned list that
-- does not resolve has no rows here and is NODE_KEY_COLUMN_UNRESOLVED instead.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       k.position AS position, 'NODE_KEY_DISAGREES_WITH_METADATA' AS code, 'node-key-columns' AS stage,
       'keyColumns: ' || k.column_name AS detail
  FROM graphitron_node n
  JOIN graphitron_tabletype b ON b.graph_name = n.graph_name AND b.type_name = n.type_name
  JOIN sql_node_metadata m
    ON m.source_name = b.table_source_name AND m.table_schema = b.table_schema
   AND m.table_name = b.table_name AND m.type_id = n.type_id
  JOIN graphql_directive_application d
    ON d.graph_name = n.graph_name AND d.coordinate = n.type_name
   AND d.directive_name = 'node' AND d.ordinal = 0
  JOIN graphitron_node_keycolumn k ON k.graph_name = n.graph_name AND k.type_name = n.type_name
 WHERE n.graph_name = ?1
   -- pinned, and not the class's list: another length, or a position naming another column
   AND EXISTS (SELECT 1 FROM graphitron_node_keycolumn p
                WHERE p.graph_name = n.graph_name AND p.type_name = n.type_name
                  AND p.column_origin = 'SDL_PINNED')
   AND ((SELECT COUNT(*) FROM graphitron_node_keycolumn p
          WHERE p.graph_name = n.graph_name AND p.type_name = n.type_name)
        <> (SELECT COUNT(*) FROM sql_node_key_column q
             WHERE q.source_name = m.source_name AND q.table_schema = m.table_schema
               AND q.table_name = m.table_name)
        OR EXISTS (SELECT 1 FROM graphitron_node_keycolumn p
                    WHERE p.graph_name = n.graph_name AND p.type_name = n.type_name
                      AND NOT EXISTS (SELECT 1 FROM sql_node_key_column q
                                       WHERE q.source_name = m.source_name
                                         AND q.table_schema = m.table_schema
                                         AND q.table_name = m.table_name
                                         AND q.position = p.position
                                         AND q.column_name = p.column_name)))
UNION ALL
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       (SELECT COUNT(*) FROM graphitron_node_keycolumn p
         WHERE p.graph_name = n.graph_name AND p.type_name = n.type_name) + c.position,
       'NODE_KEY_DISAGREES_WITH_METADATA', 'node-key-columns', '__NODE_KEY_COLUMNS: ' || c.column_name
  FROM graphitron_node n
  JOIN graphitron_tabletype b ON b.graph_name = n.graph_name AND b.type_name = n.type_name
  JOIN sql_node_metadata m
    ON m.source_name = b.table_source_name AND m.table_schema = b.table_schema
   AND m.table_name = b.table_name AND m.type_id = n.type_id
  JOIN graphql_directive_application d
    ON d.graph_name = n.graph_name AND d.coordinate = n.type_name
   AND d.directive_name = 'node' AND d.ordinal = 0
  JOIN sql_node_key_column c
    ON c.source_name = m.source_name AND c.table_schema = m.table_schema AND c.table_name = m.table_name
 WHERE n.graph_name = ?1
   -- pinned, and not the class's list: another length, or a position naming another column
   AND EXISTS (SELECT 1 FROM graphitron_node_keycolumn p
                WHERE p.graph_name = n.graph_name AND p.type_name = n.type_name
                  AND p.column_origin = 'SDL_PINNED')
   AND ((SELECT COUNT(*) FROM graphitron_node_keycolumn p
          WHERE p.graph_name = n.graph_name AND p.type_name = n.type_name)
        <> (SELECT COUNT(*) FROM sql_node_key_column q
             WHERE q.source_name = m.source_name AND q.table_schema = m.table_schema
               AND q.table_name = m.table_name)
        OR EXISTS (SELECT 1 FROM graphitron_node_keycolumn p
                    WHERE p.graph_name = n.graph_name AND p.type_name = n.type_name
                      AND NOT EXISTS (SELECT 1 FROM sql_node_key_column q
                                       WHERE q.source_name = m.source_name
                                         AND q.table_schema = m.table_schema
                                         AND q.table_name = m.table_name
                                         AND q.position = p.position
                                         AND q.column_name = p.column_name)))
