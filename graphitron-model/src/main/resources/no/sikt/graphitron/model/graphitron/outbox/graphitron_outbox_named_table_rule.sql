-- The one table the configured <table> name meets in the graph's own catalogs: the name split at its
-- first dot into a schema and a table, each folded. A name two tables answer to meets none.
SELECT b.graph_name,
       MIN(st.source_name) AS table_source_name,
       MIN(st.table_schema) AS table_schema,
       MIN(st.table_name) AS table_name
  FROM store_graph_outbox b
  JOIN store_graph_source m ON m.graph_name = b.graph_name
  JOIN sql_table st
    ON st.source_name = m.source_name
   AND st.table_name_upper = UPPER(CASE WHEN POSITION('.' IN b.table_name) = 0 THEN b.table_name
                                        ELSE REGEXP_REPLACE(b.table_name, '^[^.]*\.', '') END)
   AND (POSITION('.' IN b.table_name) = 0
        OR st.table_schema_upper = UPPER(REGEXP_REPLACE(b.table_name, '\..*$', '')))
 WHERE b.graph_name = ?1 AND (b.table_name IS NOT NULL)
 GROUP BY b.graph_name
HAVING COUNT(*) = 1
