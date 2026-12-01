-- The first @link written: in the first file holding one, its first line holding one, its first column.
SELECT a.graph_name,
       'AUTHORED' AS origin,
       a.version,
       a.source_name,
       a.source_line,
       a.source_column, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT graph_name, MIN(source_name) AS source_name
          FROM graphitron_ast_federation_link_entry GROUP BY graph_name) fs
  JOIN (SELECT graph_name, source_name, MIN(source_line) AS source_line
          FROM graphitron_ast_federation_link_entry GROUP BY graph_name, source_name) fl
    ON fl.graph_name = fs.graph_name AND fl.source_name = fs.source_name
  JOIN (SELECT graph_name, source_name, source_line, MIN(source_column) AS source_column
          FROM graphitron_ast_federation_link_entry GROUP BY graph_name, source_name, source_line) fc
    ON fc.graph_name = fl.graph_name AND fc.source_name = fl.source_name AND fc.source_line = fl.source_line
  JOIN graphitron_ast_federation_link_entry a
    ON a.graph_name = fc.graph_name AND a.source_name = fc.source_name
   AND a.source_line = fc.source_line AND a.source_column = fc.source_column
 WHERE fs.graph_name = ?1
UNION ALL
-- The configured link names the version graphitron writes, as the federation gatherer recorded it
-- under the library the graph claims.
SELECT g.graph_name,
       'CONFIGURED' AS origin,
       (SELECT w.version FROM federation_written_version w
          JOIN store_graph_source m ON m.source_name = w.source_name
         WHERE m.graph_name = g.graph_name) AS version,
       CAST(NULL AS VARCHAR) AS source_name,
       CAST(NULL AS INT) AS source_line,
       CAST(NULL AS INT) AS source_column, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT DISTINCT graph_name FROM store_graph_source_input WHERE tag IS NOT NULL) g
  -- A graph writing no @link of its own.
  LEFT JOIN (SELECT DISTINCT graph_name FROM graphitron_ast_federation_link_entry) w
    ON w.graph_name = g.graph_name
 WHERE g.graph_name = ?1 AND (w.graph_name IS NULL)
