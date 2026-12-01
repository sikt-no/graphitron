-- The routine name meets the graph's catalogs as a written table name does, a routine with no
-- generated call naming nothing the generator could call.
SELECT r.graph_name,
       r.source_name,
       r.source_line,
       r.source_column,
       sr.source_name AS routine_source_name,
       sr.table_schema,
       sr.routine_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_routine_entry r
  JOIN graphitron_spelled_table s
    ON s.graph_name = r.graph_name AND s.spelling = r.routine_ref
  JOIN sql_routine sr
    ON sr.source_name = s.table_source_name AND sr.table_schema = s.table_schema
   AND sr.routine_name = s.table_name
 WHERE r.graph_name = ?1 AND (sr.routines_class_fqn IS NOT NULL)
