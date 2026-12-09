-- Every type, and the fields of a root operation type, left undocumented. Two populations, because
-- the question is whether the author documented something they could have documented: a type
-- extension carries no description slot at all, while a field declared inside one is an ordinary
-- field. The fix is a placeholder on a line of its own above the declaration, indented to its
-- 1-based column, withheld where the position is a description already, blank or not, a second
-- string above the first parsing as nothing the grammar admits. The newline code point is an
-- expression over the row: a constant one is folded into a Unicode-escaped literal that the
-- definition walks parser cannot read.
SELECT t.graph_name,
       'types-and-fields-have-descriptions' AS lint_rule,
       t.source_name,
       t.source_line,
       t.source_column,
       t.source_name || ':' || t.source_line || ':' || t.source_column AS place,
       'Type ''' || t.name || ''' should have a description.' AS message,
       CASE WHEN t.description IS NULL THEN 'Add a description placeholder' END AS fix_description,
       t.source_line AS start_line,
       t.source_column AS start_column,
       t.source_line AS end_line,
       t.source_column AS end_column,
       CASE WHEN t.description IS NULL
            THEN '"""TODO: describe."""' || CHAR(10 + 0 * t.source_column) || REPEAT(' ', t.source_column - 1)
       END AS replacement
  FROM graphql_ast_type_declaration_entry t
 WHERE t.graph_name = ?1
   AND t.is_extension = FALSE
   AND (t.description IS NULL OR TRIM(t.description) = '')
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = t.graph_name AND i.source_name = t.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = t.graph_name AND x.source_name = t.source_name
                      AND x.source_line = t.source_line AND x.source_column = t.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = t.graph_name AND r.rule_id = 'types-and-fields-have-descriptions')
UNION ALL
SELECT f.graph_name,
       'types-and-fields-have-descriptions',
       f.source_name,
       f.source_line,
       f.source_column,
       f.source_name || ':' || f.source_line || ':' || f.source_column,
       'Root-operation field ''' || f.name || ''' should have a description.',
       CASE WHEN f.description IS NULL THEN 'Add a description placeholder' END,
       f.source_line,
       f.source_column,
       f.source_line,
       f.source_column,
       CASE WHEN f.description IS NULL
            THEN '"""TODO: describe."""' || CHAR(10 + 0 * f.source_column) || REPEAT(' ', f.source_column - 1)
       END
  FROM graphql_ast_field_definition_entry f
 WHERE f.graph_name = ?1
   AND (f.description IS NULL OR TRIM(f.description) = '')
   AND EXISTS (SELECT 1 FROM graphql_root_operation o
                WHERE o.graph_name = f.graph_name AND o.type_name = f.type_name)
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = f.graph_name AND i.source_name = f.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = f.graph_name AND x.source_name = f.source_name
                      AND x.source_line = f.source_line AND x.source_column = f.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = f.graph_name AND r.rule_id = 'types-and-fields-have-descriptions')
