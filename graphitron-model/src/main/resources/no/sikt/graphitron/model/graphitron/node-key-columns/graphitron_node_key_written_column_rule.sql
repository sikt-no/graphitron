-- The column a keyColumns entry of a node over a table resolves to: the one column of the bound table
-- the entry names, as sql_column_spelling states a name's reach, its SQL name before its generated
-- field name, where the reach is one. An entry naming no column, or two, resolves to nothing, which is
-- NODE_KEY_COLUMN_UNRESOLVED.
SELECT ke.graph_name,
       ke.type_name,
       ke.position,
       ke.backing,
       b.table_source_name,
       b.table_schema,
       b.table_name,
       c.column_name
  FROM graphitron_node_key_written ke
  JOIN graphitron_tabletype b ON b.graph_name = ke.graph_name AND b.type_name = ke.type_name
  JOIN sql_column_spelling c
    ON c.source_name = b.table_source_name AND c.table_schema = b.table_schema
   AND c.table_name = b.table_name AND c.spelling_upper = UPPER(ke.spelling) AND c.reach = 1
 WHERE ke.graph_name = ?1 AND ke.backing = 'TABLE'
