SELECT t.graph_name,
       sp.source_name,
       sp.table_schema,
       sp.table_name,
       sp.column_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM store_graph_tenant_column t
  JOIN store_graph_source m ON m.graph_name = t.graph_name
  -- The store's one column-match fold: the SQL name where a column of the table carries it, else
  -- the jOOQ name. A spelling reaching two columns of one table resolves neither.
  JOIN sql_column_spelling sp
    ON sp.source_name = m.source_name AND sp.spelling_upper = UPPER(t.column_name) AND sp.reach = 1
 WHERE t.graph_name = ?1
