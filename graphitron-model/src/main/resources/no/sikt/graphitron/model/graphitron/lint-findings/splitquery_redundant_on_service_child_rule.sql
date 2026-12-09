-- @splitQuery beside @service on a field of a type no root operation names: a child service is
-- called once per batch of parents, so the split the directive asks for is already its delivery.
-- The fix deletes the bare directive, the at sign and its name being the one span a position and a
-- name give, withheld where it was written with arguments.
SELECT a.graph_name,
       'splitquery-redundant-on-service-child' AS lint_rule,
       a.source_name,
       a.source_line,
       a.source_column,
       a.source_name || ':' || a.source_line || ':' || a.source_column AS place,
       f.type_name || '.' || f.name || ': @splitQuery is redundant on a child @service field; the service'
         || ' call is already batched through a DataLoader. The directive will be ignored.' AS message,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphql_ast_applied_argument_entry w
                              WHERE w.graph_name = a.graph_name AND w.source_name = a.source_name
                                AND w.parent_line = a.source_line AND w.parent_column = a.source_column)
            THEN 'Remove the redundant @splitQuery' END AS fix_description,
       a.source_line AS start_line,
       a.source_column AS start_column,
       a.source_line AS end_line,
       a.source_column + 11 AS end_column,
       '' AS replacement
  FROM graphql_ast_directive_application_entry a
  JOIN graphql_ast_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
  JOIN graphql_ast_field_definition_entry f
    ON f.graph_name = e.graph_name AND f.source_name = e.source_name
   AND f.source_line = e.parent_line AND f.source_column = e.parent_column
 WHERE a.graph_name = ?1
   AND a.name = 'splitQuery'
   AND EXISTS (SELECT 1 FROM graphql_ast_directive_application_entry s
                 JOIN graphql_ast_entry se
                   ON se.graph_name = s.graph_name AND se.source_name = s.source_name
                  AND se.source_line = s.source_line AND se.source_column = s.source_column
                WHERE s.graph_name = f.graph_name AND s.name = 'service'
                  AND se.source_name = f.source_name AND se.parent_line = f.source_line
                  AND se.parent_column = f.source_column)
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation o
                    WHERE o.graph_name = f.graph_name AND o.type_name = f.type_name)
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = a.graph_name AND i.source_name = a.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = f.graph_name AND x.source_name = f.source_name
                      AND x.source_line = f.source_line AND x.source_column = f.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = a.graph_name AND r.rule_id = 'splitquery-redundant-on-service-child')
