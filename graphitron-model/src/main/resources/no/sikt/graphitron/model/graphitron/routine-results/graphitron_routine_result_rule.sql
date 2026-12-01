-- The function a field's path ends on, where its last written element is a @routine naming one
-- routine: the rows of the type it returns are that function's result. A write's routine is not one,
-- its payload holding an object as any write's does. The declaration read is the one graphql_field
-- anchored, so a field declared twice is read once.
SELECT gf.graph_name,
       gf.type_name,
       gf.field_name,
       ft.target_type_name,
       fn.source_name AS table_source_name,
       fn.table_schema,
       fn.table_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_field gf
  JOIN graphitron_field_target ft
    ON ft.graph_name = gf.graph_name AND ft.type_name = gf.type_name AND ft.field_name = gf.field_name
  JOIN graphitron_ast_field_path_entry e
    ON e.graph_name = gf.graph_name AND e.source_name = gf.source_name
   AND e.field_line = gf.source_line AND e.field_column = gf.source_column
  JOIN graphitron_path_element_routine er
    ON er.graph_name = e.graph_name AND er.source_name = e.source_name
   AND er.source_line = e.element_line AND er.source_column = e.element_column
  JOIN sql_table fn
    ON fn.source_name = er.routine_source_name AND fn.table_schema = er.table_schema
   AND fn.table_name = er.routine_name
 WHERE gf.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_ast_field_path_entry later
                    WHERE later.graph_name = e.graph_name AND later.source_name = e.source_name
                      AND later.field_line = e.field_line AND later.field_column = e.field_column
                      AND later.position > e.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_element_routine other
                    WHERE other.graph_name = er.graph_name AND other.source_name = er.source_name
                      AND other.source_line = er.source_line
                      AND other.source_column = er.source_column
                      AND NOT (other.routine_source_name = er.routine_source_name
                               AND other.table_schema = er.table_schema
                               AND other.routine_name = er.routine_name))
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = gf.graph_name AND ro.type_name = gf.type_name
                      AND ro.operation = 'MUTATION'))
