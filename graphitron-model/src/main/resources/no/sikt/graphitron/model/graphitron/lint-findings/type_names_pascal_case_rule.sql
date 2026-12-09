-- A type whose name is not PascalCase, anchored at both ends, at every declaration site of it. No
-- fix, a type rename rippling to every reference.
SELECT t.graph_name,
       'type-names-pascal-case' AS lint_rule,
       t.source_name,
       t.source_line,
       t.source_column,
       t.source_name || ':' || t.source_line || ':' || t.source_column AS place,
       'Type name ''' || t.name || ''' should be PascalCase.' AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       t.source_line AS start_line,
       t.source_column AS start_column,
       t.source_line AS end_line,
       t.source_column AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM graphql_ast_type_declaration_entry t
 WHERE t.graph_name = ?1
   AND NOT REGEXP_LIKE(t.name, '^[A-Z][A-Za-z0-9]*$')
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = t.graph_name AND i.source_name = t.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = t.graph_name AND x.source_name = t.source_name
                      AND x.source_line = t.source_line AND x.source_column = t.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = t.graph_name AND r.rule_id = 'type-names-pascal-case')
