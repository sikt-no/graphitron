-- What is wrong with the configured tenant column, read off the matches this stage has just written
-- and the tables they scope: a pattern matching nothing, a table on which it matches more than one
-- column, and scoped tables whose tenant columns disagree on type. Each is one defect at the
-- parameter, a row per part of its detail naming what it is about: the pattern, each column a table
-- matches beside another, and each type with how many tables carry it and one of them. The number
-- of a part is the place of its row in name order within its arm, which reads the rows of one
-- graph: the window runs after the graph filter of the arm, over the handful of columns or types
-- the pattern of one graph matches, where a self-join counting the rows before each read the whole
-- partition of the graph per row. The comment holds no apostrophe, as the rule plan gate counts
-- bind markers outside quotes over the whole text.
SELECT t.graph_name,
       'tenantColumn' AS parameter,
       'TENANT_COLUMN_UNMATCHED' AS code,
       'tenant-columns' AS stage,
       0 AS part,
       t.column_name AS detail
  FROM store_graph_tenant_column t
 WHERE t.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_tenant_column_match m WHERE m.graph_name = ?1)
UNION ALL
SELECT m.graph_name,
       'tenantColumn',
       'TENANT_COLUMN_AMBIGUOUS',
       'tenant-columns',
       ROW_NUMBER() OVER (ORDER BY m.table_schema, m.table_name, m.column_name, m.source_name) - 1,
       m.table_schema || '.' || m.table_name || '.' || m.column_name
  FROM graphitron_tenant_column_match m
 WHERE m.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_tenant_column_match o
                WHERE o.graph_name = ?1 AND o.source_name = m.source_name
                  AND o.table_schema = m.table_schema AND o.table_name = m.table_name
                  AND o.column_name <> m.column_name)
UNION ALL
SELECT k.graph_name,
       'tenantColumn',
       'TENANT_COLUMN_TYPE_DISAGREEMENT',
       'tenant-columns',
       ROW_NUMBER() OVER (ORDER BY c.binding_type, c.database_type) - 1,
       c.binding_type || ' (' || c.database_type || ') on ' || COUNT(*)
         || CASE WHEN COUNT(*) = 1 THEN ' table, ' ELSE ' tables, among them ' END
         || MIN(k.table_schema || '.' || k.table_name || '.' || k.column_name)
  FROM graphitron_tenant_column k
  JOIN sql_column c
    ON c.source_name = k.source_name AND c.table_schema = k.table_schema
   AND c.table_name = k.table_name AND c.column_name = k.column_name
 WHERE k.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_tenant_column k3
                 JOIN sql_column c3
                   ON c3.source_name = k3.source_name AND c3.table_schema = k3.table_schema
                  AND c3.table_name = k3.table_name AND c3.column_name = k3.column_name
                WHERE k3.graph_name = ?1
                  AND (c3.binding_type <> c.binding_type OR c3.database_type <> c.database_type))
 GROUP BY k.graph_name, c.binding_type, c.database_type
