-- The tables on which the pattern matched exactly one column, naming it. A table on which it matched
-- two resolves neither, which the stage's defect rule reports at the configuration.
SELECT m.graph_name,
       m.source_name,
       m.table_schema,
       m.table_name,
       MIN(m.column_name) AS column_name
  FROM graphitron_tenant_column_match m
 WHERE m.graph_name = ?1
 GROUP BY m.graph_name, m.source_name, m.table_schema, m.table_name
HAVING COUNT(*) = 1
