-- The catalog's own tier of a node's key columns, for a node graphitron_node_key_tier hands to it:
-- the bound table's primary key, in the constraint's order. A table with no primary key has no rows
-- here.
SELECT n.graph_name,
       n.type_name,
       cc.position,
       cc.column_name,
       'CATALOG_PRIMARY_KEY' AS column_origin,
       b.table_source_name,
       b.table_schema,
       b.table_name,
       'COLUMN' AS source
  FROM graphitron_node_key_tier n
  JOIN graphitron_tabletype b ON b.graph_name = n.graph_name AND b.type_name = n.type_name
  JOIN sql_primary_key pk
    ON pk.source_name = b.table_source_name AND pk.table_schema = b.table_schema
   AND pk.table_name = b.table_name
  JOIN sql_constraint_column cc
    ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
   AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
 WHERE n.graph_name = ?1 AND n.column_origin = 'CATALOG_PRIMARY_KEY'
