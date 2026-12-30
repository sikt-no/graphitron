-- Each foreign key between a table an element names and a neighbour, the table either declaring it or
-- referencing it. A key from the table to itself is one row; which way it is ridden is the reader's.
-- An element writing a key: infers none, whether or not the key it names exists.
SELECT t.graph_name,
       t.source_name,
       t.source_line,
       t.source_column,
       rc.source_name AS constraint_source_name,
       rc.table_schema AS constraint_schema,
       rc.table_name AS constraint_table,
       rc.constraint_name,
       t.table_source_name,
       t.table_schema,
       t.table_name,
       'INFERRED_FOREIGN_KEY' AS kind
  FROM graphitron_path_element_table t
  JOIN sql_referential_constraint rc
    ON rc.source_name = t.table_source_name AND rc.table_schema = t.table_schema
   AND rc.table_name = t.table_name
 WHERE t.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_key_step_entry w
                    WHERE w.graph_name = t.graph_name AND w.source_name = t.source_name
                      AND w.source_line = t.source_line AND w.source_column = t.source_column
                      AND TRIM(w.key_ref) <> '')
UNION
SELECT t.graph_name,
       t.source_name,
       t.source_line,
       t.source_column,
       rc.source_name AS constraint_source_name,
       rc.table_schema AS constraint_schema,
       rc.table_name AS constraint_table,
       rc.constraint_name,
       t.table_source_name,
       t.table_schema,
       t.table_name,
       'INFERRED_FOREIGN_KEY' AS kind
  FROM graphitron_path_element_table t
  JOIN sql_referential_constraint rc
    ON rc.referenced_source_name = t.table_source_name AND rc.referenced_schema = t.table_schema
   AND rc.referenced_table = t.table_name
 WHERE t.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_key_step_entry w
                    WHERE w.graph_name = t.graph_name AND w.source_name = t.source_name
                      AND w.source_line = t.source_line AND w.source_column = t.source_column
                      AND TRIM(w.key_ref) <> '')
