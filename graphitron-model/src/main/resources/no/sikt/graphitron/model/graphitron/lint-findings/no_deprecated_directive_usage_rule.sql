-- An author writing something the vocabulary has retired. Three arms, because three different things
-- can be deprecated and each is written somewhere different, so each arm draws its row at the words
-- that have to change: a directive, an argument of one, and a field of an input object passed to
-- one. Each spells the coordinate of the thing it found and asks graphitron_deprecated once, which
-- holds whatever the corpus retired whichever marker said so. @record is passed over, its redundancy
-- being a classifier advisory with its own rule id, and two rules reporting one application would
-- be two findings for one edit. Only an application written on a declaration counts, the element
-- one hop up the tree, which is also what a consumer exclusion is matched against. No fix: the
-- replacement is named in prose by the definition.
SELECT a.graph_name,
       'no-deprecated-directive-usage' AS lint_rule,
       a.source_name,
       a.source_line,
       a.source_column,
       a.source_name || ':' || a.source_line || ':' || a.source_column AS place,
       'Directive @' || a.name || ' is deprecated; see its description for the replacement.' AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       a.source_line AS start_line,
       a.source_column AS start_column,
       a.source_line AS end_line,
       a.source_column AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM graphql_ast_directive_application_entry a
  JOIN graphql_ast_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
  JOIN graphql_ast_element_entry d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.parent_line AND d.source_column = e.parent_column
  JOIN graphitron_deprecated p
    ON p.graph_name = a.graph_name AND p.coordinate = '@' || a.name
 WHERE a.graph_name = ?1
   AND a.name <> 'record'
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = a.graph_name AND i.source_name = a.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = d.graph_name AND x.source_name = d.source_name
                      AND x.source_line = d.source_line AND x.source_column = d.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = a.graph_name AND r.rule_id = 'no-deprecated-directive-usage')
UNION ALL
SELECT g.graph_name,
       'no-deprecated-directive-usage',
       g.source_name,
       g.source_line,
       g.source_column,
       g.source_name || ':' || g.source_line || ':' || g.source_column,
       'Argument ''' || g.name || ''' of @' || a.name || ' is deprecated; see its definition for the replacement.',
       CAST(NULL AS VARCHAR),
       g.source_line,
       g.source_column,
       g.source_line,
       g.source_column,
       CAST(NULL AS VARCHAR)
  FROM graphql_ast_applied_argument_entry g
  JOIN graphql_ast_directive_application_entry a
    ON a.graph_name = g.graph_name AND a.source_name = g.source_name
   AND a.source_line = g.parent_line AND a.source_column = g.parent_column
  JOIN graphql_ast_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
  JOIN graphql_ast_element_entry d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.parent_line AND d.source_column = e.parent_column
  JOIN graphitron_deprecated p
    ON p.graph_name = g.graph_name AND p.coordinate = '@' || a.name || '(' || g.name || ':)'
 WHERE g.graph_name = ?1
   AND a.name <> 'record'
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = g.graph_name AND i.source_name = g.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = d.graph_name AND x.source_name = d.source_name
                      AND x.source_line = d.source_line AND x.source_column = d.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = g.graph_name AND r.rule_id = 'no-deprecated-directive-usage')
UNION ALL
SELECT v.graph_name,
       'no-deprecated-directive-usage',
       v.source_name,
       v.source_line,
       v.source_column,
       v.source_name || ':' || v.source_line || ':' || v.source_column,
       'Field ''' || v.object_field_name || ''' of input ''' || f.named_type
         || ''' is deprecated; see its definition for the replacement.',
       CAST(NULL AS VARCHAR),
       v.source_line,
       v.source_column,
       v.source_line,
       v.source_column,
       CAST(NULL AS VARCHAR)
  FROM graphql_ast_value_entry v
  JOIN graphql_ast_applied_argument_entry g
    ON g.graph_name = v.graph_name AND g.source_name = v.source_name
   AND g.source_line = v.holder_line AND g.source_column = v.holder_column
  JOIN graphql_ast_directive_application_entry a
    ON a.graph_name = g.graph_name AND a.source_name = g.source_name
   AND a.source_line = g.parent_line AND a.source_column = g.parent_column
  JOIN graphql_ast_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
  JOIN graphql_ast_element_entry d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.parent_line AND d.source_column = e.parent_column
  JOIN graphql_directive_argument f
    ON f.graph_name = a.graph_name AND f.directive_name = a.name AND f.argument_name = g.name
 WHERE v.graph_name = ?1
   AND v.object_field_name IS NOT NULL
   AND a.name <> 'record'
   AND EXISTS (SELECT 1 FROM graphitron_deprecated p
                WHERE p.graph_name = v.graph_name
                  AND p.coordinate = f.named_type || '.' || v.object_field_name)
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = v.graph_name AND i.source_name = v.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = d.graph_name AND x.source_name = d.source_name
                      AND x.source_line = d.source_line AND x.source_column = d.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = v.graph_name AND r.rule_id = 'no-deprecated-directive-usage')
