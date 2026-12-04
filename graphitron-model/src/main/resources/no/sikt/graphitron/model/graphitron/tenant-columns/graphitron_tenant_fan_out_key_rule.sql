-- Each column pair of each foreign key, in each graph configuring a tenant column, with the tenant
-- column each side's table carries, if any. The parent is the side no tenant column scopes; its
-- column paired with the other side's tenant column names the tenant.
SELECT g.graph_name,
       rcc.source_name AS constraint_source_name,
       rcc.table_schema AS constraint_schema,
       rcc.table_name AS constraint_table,
       rcc.constraint_name,
       CASE WHEN kt.column_name IS NULL THEN TRUE ELSE FALSE END AS parent_on_key_table,
       CASE WHEN kt.column_name IS NULL THEN oc.column_name ELSE rcol.column_name END AS parent_column
  FROM store_graph_tenant_column g
  CROSS JOIN sql_referential_constraint_column rcc
  JOIN sql_constraint_column oc
    ON oc.source_name = rcc.source_name AND oc.table_schema = rcc.table_schema
   AND oc.table_name = rcc.table_name AND oc.constraint_name = rcc.constraint_name
   AND oc.position = rcc.position
  JOIN sql_constraint_column rcol
    ON rcol.source_name = rcc.referenced_source_name AND rcol.table_schema = rcc.referenced_schema
   AND rcol.table_name = rcc.referenced_table AND rcol.constraint_name = rcc.referenced_constraint_name
   AND rcol.position = rcc.referenced_position
  LEFT JOIN graphitron_tenant_column kt
    ON kt.graph_name = g.graph_name AND kt.source_name = rcc.source_name
   AND kt.table_schema = rcc.table_schema AND kt.table_name = rcc.table_name
  LEFT JOIN graphitron_tenant_column rt
    ON rt.graph_name = g.graph_name AND rt.source_name = rcc.referenced_source_name
   AND rt.table_schema = rcc.referenced_schema AND rt.table_name = rcc.referenced_table
 WHERE g.graph_name = ?1
   AND ((kt.column_name IS NULL AND rcol.column_name = rt.column_name)
    OR (rt.column_name IS NULL AND oc.column_name = kt.column_name))
