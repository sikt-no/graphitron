-- An input object whose name does not end in Input, at every declaration site of one, extensions
-- included, because the name is spelled at each and renaming means editing every line that spells
-- it. A type rename would ripple to every reference, which a token edit cannot see, so no fix.
SELECT t.graph_name,
       'input-object-name-suffix' AS lint_rule,
       t.source_name,
       t.source_line,
       t.source_column,
       t.source_name || ':' || t.source_line || ':' || t.source_column AS place,
       'Input object type ''' || t.name || ''' should have an ''Input'' suffix.' AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       t.source_line AS start_line,
       t.source_column AS start_column,
       t.source_line AS end_line,
       t.source_column AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM graphql_ast_type_declaration_entry t
 WHERE t.graph_name = ?1
   AND t.kind = 'INPUT_OBJECT'
   AND RIGHT(t.name, 5) <> 'Input'
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = t.graph_name AND i.source_name = t.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = t.graph_name AND x.source_name = t.source_name
                      AND x.source_line = t.source_line AND x.source_column = t.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = t.graph_name AND r.rule_id = 'input-object-name-suffix')
