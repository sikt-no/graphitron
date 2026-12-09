-- An input field or a field argument whose name is not camelCase, anchored at both ends: the two
-- kinds of input value an author names, worded alike. No fix, a rename of either rippling to every
-- client that sends it.
SELECT t.graph_name,
       'input-and-argument-names-camel-case' AS lint_rule,
       t.source_name,
       t.source_line,
       t.source_column,
       t.source_name || ':' || t.source_line || ':' || t.source_column AS place,
       'Name ''' || t.name || ''' should be camelCase.' AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       t.source_line AS start_line,
       t.source_column AS start_column,
       t.source_line AS end_line,
       t.source_column AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM graphql_ast_input_field_entry t
 WHERE t.graph_name = ?1
   AND NOT REGEXP_LIKE(t.name, '^[a-z][A-Za-z0-9]*$')
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = t.graph_name AND i.source_name = t.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = t.graph_name AND x.source_name = t.source_name
                      AND x.source_line = t.source_line AND x.source_column = t.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = t.graph_name AND r.rule_id = 'input-and-argument-names-camel-case')
UNION ALL
SELECT t.graph_name,
       'input-and-argument-names-camel-case',
       t.source_name,
       t.source_line,
       t.source_column,
       t.source_name || ':' || t.source_line || ':' || t.source_column,
       'Name ''' || t.name || ''' should be camelCase.',
       CAST(NULL AS VARCHAR),
       t.source_line,
       t.source_column,
       t.source_line,
       t.source_column,
       CAST(NULL AS VARCHAR)
  FROM graphql_ast_field_argument_entry t
 WHERE t.graph_name = ?1
   AND NOT REGEXP_LIKE(t.name, '^[a-z][A-Za-z0-9]*$')
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = t.graph_name AND i.source_name = t.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = t.graph_name AND x.source_name = t.source_name
                      AND x.source_line = t.source_line AND x.source_column = t.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = t.graph_name AND r.rule_id = 'input-and-argument-names-camel-case')
