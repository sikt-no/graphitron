-- The configured value is a pattern, matched as jOOQ's code generator matches its includes: a Java
-- regular expression, case-insensitive, matching the whole of a column's name, its table-qualified
-- name or its schema-qualified name. One match against the schema-qualified name serves all three,
-- the optional prefix taking off none, the schema, or the schema and the table. A table on which the
-- pattern names two columns resolves neither.
--
-- A pattern reaches no index, so every column of the graph's catalogs is a candidate: the columns
-- drive their own block, read once through the graph's sources, rather than being probed by source
-- per row of a join. The flag is written inline, (?i), since jOOQ's parser reads REGEXP_LIKE with two
-- arguments only.
SELECT t.graph_name,
       x.source_name,
       x.table_schema,
       x.table_name,
       x.column_name
  FROM store_graph_tenant_column t
  JOIN (SELECT c.source_name,
               c.table_schema,
               c.table_name,
               MIN(c.column_name) AS column_name
          FROM sql_column c
         WHERE c.source_name IN (SELECT m.source_name FROM store_graph_source m WHERE m.graph_name = ?1)
           AND REGEXP_LIKE(c.table_schema || '.' || c.table_name || '.' || c.column_name,
                           '(?i)^(?:(?:[^.]*\.)?[^.]*\.)?(?:'
                             || (SELECT p.column_name FROM store_graph_tenant_column p WHERE p.graph_name = ?1)
                             || ')$')
         GROUP BY c.source_name, c.table_schema, c.table_name
        HAVING COUNT(*) = 1) x ON TRUE
 WHERE t.graph_name = ?1
