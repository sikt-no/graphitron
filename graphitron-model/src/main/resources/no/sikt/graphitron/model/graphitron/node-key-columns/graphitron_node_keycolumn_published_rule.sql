-- The generated class's tier of a node's key columns, for a node graphitron_node_key_tier hands to
-- it: the columns the bound table's class publishes as its node key, in its order. The tier is
-- handed a node only where every published position resolves to exactly one column of the bound
-- table, as sql_column_spelling states a name's reach, so each position meets one column here.
SELECT n.graph_name,
       n.type_name,
       k.position,
       c.column_name,
       'JOOQ_METADATA' AS column_origin,
       b.table_source_name,
       b.table_schema,
       b.table_name,
       'COLUMN' AS source
  FROM graphitron_node_key_tier n
  JOIN graphitron_tabletype b ON b.graph_name = n.graph_name AND b.type_name = n.type_name
  JOIN sql_node_key_column k
    ON k.source_name = b.table_source_name AND k.table_schema = b.table_schema
   AND k.table_name = b.table_name
  JOIN sql_column_spelling c
    ON c.source_name = b.table_source_name AND c.table_schema = b.table_schema
   AND c.table_name = b.table_name AND c.spelling_upper = UPPER(k.column_name) AND c.reach = 1
 WHERE n.graph_name = ?1 AND n.column_origin = 'JOOQ_METADATA'
