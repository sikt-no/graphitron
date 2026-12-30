-- The primary key of each table an element names, where some function's result exposes every one of
-- its columns by name, as sql_name_matched_key_column states. An element writing a key:
-- matches none, whether or not the key it names exists.
SELECT t.graph_name,
       t.source_name,
       t.source_line,
       t.source_column,
       p.source_name AS constraint_source_name,
       p.table_schema AS constraint_schema,
       p.table_name AS constraint_table,
       p.constraint_name,
       'MATCHED_PRIMARY_KEY' AS kind
  FROM graphitron_path_element_table t
  JOIN sql_primary_key p
    ON p.source_name = t.table_source_name AND p.table_schema = t.table_schema
   AND p.table_name = t.table_name
 WHERE t.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_key_step_entry w
                    WHERE w.graph_name = t.graph_name AND w.source_name = t.source_name
                      AND w.source_line = t.source_line AND w.source_column = t.source_column
                      AND TRIM(w.key_ref) <> '')
   AND EXISTS (SELECT 1 FROM sql_name_matched_key_column n
                WHERE n.to_source_name = p.source_name AND n.to_schema = p.table_schema
                  AND n.to_table = p.table_name)
