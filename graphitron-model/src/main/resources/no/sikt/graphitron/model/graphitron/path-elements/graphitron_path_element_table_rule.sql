-- A qualified name binds the schema and the name; an unqualified one, whose namespace half is null,
-- matches on its name in any of the graph's catalogs. Both sides are stored folded columns.
SELECT t.graph_name,
       t.source_name,
       t.source_line,
       t.source_column,
       st.source_name AS table_source_name,
       st.table_schema,
       st.table_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_reference_table_step_entry t
  JOIN store_graph_source m ON m.graph_name = t.graph_name
  JOIN sql_table st
    ON st.source_name = m.source_name AND st.table_name_upper = t.table_ref_name_part_upper
 WHERE t.graph_name = ?1 AND (t.table_ref_namespace_part_upper IS NULL OR st.table_schema_upper = t.table_ref_namespace_part_upper)
