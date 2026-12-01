SELECT b.graph_name,
       b.table_source_name,
       b.table_schema,
       b.table_name,
       CAST(COUNT(*) AS INT) AS node_count,
       CASE WHEN COUNT(*) = 1 THEN MIN(n.type_name) END AS node_type_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_tabletype b
  JOIN graphitron_node n ON n.graph_name = b.graph_name AND n.type_name = b.type_name
 WHERE b.graph_name = ?1
 GROUP BY b.graph_name, b.table_source_name, b.table_schema, b.table_name
