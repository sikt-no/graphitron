-- The generator's precedence: a written name is a key's SQL name wherever one in the graph's
-- catalogs answers it, and only where none does is it the generated Keys constant. A schema written
-- before the name binds the schema of the table holding the key, after that choice and never
-- instead of it. Both sides are stored folded columns, so each match is an equality.
SELECT k.graph_name,
       k.source_name,
       k.source_line,
       k.source_column,
       c.source_name AS constraint_source_name,
       c.table_schema AS constraint_schema,
       c.table_name AS constraint_table,
       c.constraint_name,
       'WRITTEN_FOREIGN_KEY' AS kind,
       'SQL_NAME' AS matched_by
  FROM graphitron_ast_reference_key_step_entry k
  JOIN store_graph_source m ON m.graph_name = k.graph_name
  JOIN sql_constraint c
    ON c.source_name = m.source_name AND c.constraint_name_upper = k.key_ref_name_part_upper
  JOIN sql_referential_constraint rc
    ON rc.source_name = c.source_name AND rc.table_schema = c.table_schema
   AND rc.table_name = c.table_name AND rc.constraint_name = c.constraint_name
 WHERE k.graph_name = ?1 AND (k.key_ref_namespace_part_upper IS NULL OR c.table_schema_upper = k.key_ref_namespace_part_upper)
UNION ALL
SELECT k.graph_name,
       k.source_name,
       k.source_line,
       k.source_column,
       c.source_name AS constraint_source_name,
       c.table_schema AS constraint_schema,
       c.table_name AS constraint_table,
       c.constraint_name,
       'WRITTEN_FOREIGN_KEY' AS kind,
       'JOOQ_NAME' AS matched_by
  FROM graphitron_ast_reference_key_step_entry k
  JOIN store_graph_source m ON m.graph_name = k.graph_name
  JOIN sql_constraint c
    ON c.source_name = m.source_name AND c.jooq_name_upper = k.key_ref_name_part_upper
  JOIN sql_referential_constraint rc
    ON rc.source_name = c.source_name AND rc.table_schema = c.table_schema
   AND rc.table_name = c.table_name AND rc.constraint_name = c.constraint_name
 WHERE k.graph_name = ?1 AND ((k.key_ref_namespace_part_upper IS NULL OR c.table_schema_upper = k.key_ref_namespace_part_upper)
   AND NOT EXISTS (SELECT 1 FROM sql_constraint s
                     JOIN sql_referential_constraint src
                       ON src.source_name = s.source_name AND src.table_schema = s.table_schema
                      AND src.table_name = s.table_name AND src.constraint_name = s.constraint_name
                     JOIN store_graph_source sm ON sm.source_name = s.source_name
                    WHERE sm.graph_name = k.graph_name
                      AND s.constraint_name_upper = k.key_ref_name_part_upper))
