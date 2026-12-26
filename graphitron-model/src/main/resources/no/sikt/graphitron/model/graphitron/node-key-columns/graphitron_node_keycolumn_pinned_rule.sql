-- The author's tier of a node's key columns, for a node graphitron_node_key_tier hands to it: the
-- columns its @node(keyColumns:) pins, in the order written, as graphitron_node_key_written_column
-- resolves them. It answers only where every entry resolves, so a misspelt or ambiguous entry leaves
-- the whole key unwritten rather than shipping a tuple with a hole; the entry with no resolution is
-- where the author is told, NODE_KEY_COLUMN_UNRESOLVED.
SELECT kc.graph_name,
       kc.type_name,
       kc.position,
       kc.column_name,
       'SDL_PINNED' AS column_origin,
       kc.table_source_name,
       kc.table_schema,
       kc.table_name,
       'COLUMN' AS source
  FROM graphitron_node_key_written_column kc
  JOIN graphitron_node_key_tier n
    ON n.graph_name = kc.graph_name AND n.type_name = kc.type_name AND n.column_origin = 'SDL_PINNED'
 WHERE kc.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_node_key_written u
                    WHERE u.graph_name = kc.graph_name AND u.type_name = kc.type_name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_node_key_written_column uc
                                       WHERE uc.graph_name = u.graph_name AND uc.type_name = u.type_name
                                         AND uc.position = u.position))
