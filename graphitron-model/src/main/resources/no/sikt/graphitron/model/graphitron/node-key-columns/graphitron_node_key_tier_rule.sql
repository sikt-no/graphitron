-- Which tier answers a node's key columns, decided once so each tier's rule joins its own verdict
-- rather than restating the tiers before it. SDL_PINNED where the node's @node pins keyColumns,
-- whether or not they resolve: a pinned list that resolves nothing leaves the key unwritten rather
-- than falling through. Else JOOQ_METADATA where the bound table's class publishes a node key every
-- position of which resolves to exactly one column of the table, as sql_column_spelling states a
-- name's reach: its SQL name before its generated field name. Else CATALOG_PRIMARY_KEY, which a table with no primary key answers with nothing.
SELECT n.graph_name,
       n.type_name,
       CASE WHEN EXISTS (SELECT 1
                           FROM graphitron_directive_application_authored pa
                           JOIN graphitron_ast_node_keycolumn_entry pe
                             ON pe.graph_name = pa.graph_name AND pe.source_name = pa.source_name
                            AND pe.application_line = pa.source_line
                            AND pe.application_column = pa.source_column
                          WHERE pa.graph_name = n.graph_name AND pa.coordinate = n.type_name
                            AND pa.directive_name = 'node' AND pa.ordinal = 0)
            THEN 'SDL_PINNED'
            WHEN EXISTS (SELECT 1 FROM sql_node_metadata m
                          WHERE m.source_name = b.table_source_name AND m.table_schema = b.table_schema
                            AND m.table_name = b.table_name)
             AND EXISTS (SELECT 1 FROM sql_node_key_column k
                          WHERE k.source_name = b.table_source_name AND k.table_schema = b.table_schema
                            AND k.table_name = b.table_name)
             AND NOT EXISTS (SELECT 1 FROM sql_node_key_column uk
                              WHERE uk.source_name = b.table_source_name
                                AND uk.table_schema = b.table_schema
                                AND uk.table_name = b.table_name
                                AND NOT EXISTS (SELECT 1 FROM sql_column_spelling us
                                                 WHERE us.source_name = b.table_source_name
                                                   AND us.table_schema = b.table_schema
                                                   AND us.table_name = b.table_name
                                                   AND us.spelling_upper = UPPER(uk.column_name)
                                                   AND us.reach = 1))
            THEN 'JOOQ_METADATA'
            ELSE 'CATALOG_PRIMARY_KEY' END AS column_origin
  FROM graphitron_node n
  JOIN graphitron_tabletype b ON b.graph_name = n.graph_name AND b.type_name = n.type_name
 WHERE n.graph_name = ?1
