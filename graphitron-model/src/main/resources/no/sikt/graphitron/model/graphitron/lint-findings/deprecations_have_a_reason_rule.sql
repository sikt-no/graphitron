-- A deprecation that does not say why, where saying why is a written string with something in it:
-- an argument passed as anything else, a string of spaces and an omitted argument all draw the row,
-- read off the decomposed value rather than the rendered literal. Only an application written on a
-- declaration, the element one hop up the tree. The fix inserts a placeholder reason straight after
-- the name of the directive, withheld where the application was written with arguments, its span
-- ending at the name only when nothing follows it.
SELECT a.graph_name,
       'deprecations-have-a-reason' AS lint_rule,
       a.source_name,
       a.source_line,
       a.source_column,
       a.source_name || ':' || a.source_line || ':' || a.source_column AS place,
       '@deprecated should carry a non-empty ''reason''.' AS message,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphql_ast_applied_argument_entry w
                              WHERE w.graph_name = a.graph_name AND w.source_name = a.source_name
                                AND w.parent_line = a.source_line AND w.parent_column = a.source_column)
            THEN 'Add a reason placeholder' END AS fix_description,
       a.source_line AS start_line,
       a.source_column + 11 AS start_column,
       a.source_line AS end_line,
       a.source_column + 11 AS end_column,
       '(reason: "TODO: describe the deprecation")' AS replacement
  FROM graphql_ast_directive_application_entry a
  JOIN graphql_ast_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
  JOIN graphql_ast_element_entry d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.parent_line AND d.source_column = e.parent_column
 WHERE a.graph_name = ?1
   AND a.name = 'deprecated'
   AND NOT EXISTS (
     SELECT 1 FROM graphql_ast_applied_argument_entry g
       JOIN graphql_ast_value_entry v
         ON v.graph_name = g.graph_name AND v.source_name = g.source_name
        AND v.holder_line = g.source_line AND v.holder_column = g.source_column
      WHERE g.graph_name = a.graph_name AND g.source_name = a.source_name
        AND g.parent_line = a.source_line AND g.parent_column = a.source_column
        AND g.name = 'reason' AND v.kind = 'STRING' AND TRIM(v.written_text) <> '')
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = a.graph_name AND i.source_name = a.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = d.graph_name AND x.source_name = d.source_name
                      AND x.source_line = d.source_line AND x.source_column = d.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = a.graph_name AND r.rule_id = 'deprecations-have-a-reason')
