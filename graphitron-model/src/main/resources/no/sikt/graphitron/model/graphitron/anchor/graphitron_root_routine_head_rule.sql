-- The @routine that heads a chain: the last one written at a query- or mutation-root field. An
-- application counts where it names a routine, which is where it has a graphitron_ast_routine_entry.
SELECT r.graph_name,
       fe.type_name,
       fe.field_name,
       r.directive_name,
       r.ordinal
  FROM graphql_directive_application r
  JOIN graphitron_ast_routine_entry re
    ON re.graph_name = r.graph_name AND re.source_name = r.source_name
   AND re.source_line = r.source_line AND re.source_column = r.source_column
  JOIN graphql_field_element fe
    ON fe.graph_name = r.graph_name AND fe.coordinate = r.coordinate
 WHERE r.graph_name = ?1 AND (r.directive_name = 'routine'
   AND EXISTS (SELECT 1 FROM graphql_root_operation ro
                WHERE ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
                  AND ro.operation IN ('QUERY', 'MUTATION'))
   AND r.ordinal = (SELECT MAX(r2.ordinal) FROM graphql_directive_application r2
                      JOIN graphitron_ast_routine_entry re2
                        ON re2.graph_name = r2.graph_name AND re2.source_name = r2.source_name
                       AND re2.source_line = r2.source_line AND re2.source_column = r2.source_column
                     WHERE r2.graph_name = r.graph_name AND r2.coordinate = r.coordinate
                       AND r2.directive_name = 'routine'))
