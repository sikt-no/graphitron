-- A @routine's name, every application: jOOQ models a function's result as a catalog table, so the
-- name meets the catalog as a written table name does. Matched as a @table's spelling is.
SELECT sp.graph_name,
       sp.spelling,
       st.source_name AS table_source_name,
       st.table_schema,
       st.table_name,
       CAST(COUNT(*) OVER (PARTITION BY sp.graph_name, sp.spelling) AS INTEGER) AS candidates
  FROM (SELECT DISTINCT r.graph_name,
               r.routine_ref AS spelling,
               r.routine_ref_namespace_part_upper AS namespace_part_upper,
               r.routine_ref_name_part_upper AS name_part_upper
          FROM graphitron_ast_routine_entry r
         WHERE r.graph_name = ?1) sp
  JOIN store_graph_source m ON m.graph_name = sp.graph_name
  JOIN sql_table st
    ON st.source_name = m.source_name AND st.table_name_upper = sp.name_part_upper
 WHERE sp.graph_name = ?1
   AND (sp.namespace_part_upper IS NULL OR st.table_schema_upper = sp.namespace_part_upper)
