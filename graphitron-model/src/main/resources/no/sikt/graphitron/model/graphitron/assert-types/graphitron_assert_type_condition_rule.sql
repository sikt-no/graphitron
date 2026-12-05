-- Each condition written under an @assertType's type: argument, an object literal setting exactly one
-- of TypeCondition's fields, with that field's value. One setting none or two is no condition. Reads
-- the graph alone, ?1.
SELECT o.graph_name, o.source_name, o.source_line, o.source_column,
       f.object_field_name AS field_name, f.source_line AS field_line, f.source_column AS field_column,
       f.kind AS field_kind, f.written_text AS field_text
  FROM graphql_ast_value_entry o
  JOIN graphql_ast_applied_argument_entry a
    ON a.graph_name = o.graph_name AND a.source_name = o.source_name
   AND a.source_line = o.holder_line AND a.source_column = o.holder_column AND a.name = 'type'
  JOIN graphql_ast_directive_application_entry d
    ON d.graph_name = a.graph_name AND d.source_name = a.source_name
   AND d.source_line = a.parent_line AND d.source_column = a.parent_column AND d.name = 'assertType'
  JOIN graphql_ast_value_entry f
    ON f.graph_name = o.graph_name AND f.source_name = o.source_name
   AND f.parent_line = o.source_line AND f.parent_column = o.source_column
 WHERE o.graph_name = ?1 AND o.kind = 'OBJECT'
   AND f.object_field_name IN ('is', 'implements', 'anyOf', 'allOf', 'not')
   AND NOT EXISTS (SELECT 1 FROM graphql_ast_value_entry g
                    WHERE g.graph_name = o.graph_name AND g.source_name = o.source_name
                      AND g.parent_line = o.source_line AND g.parent_column = o.source_column
                      AND g.object_field_name IS NOT NULL
                      AND NOT (g.source_line = f.source_line AND g.source_column = f.source_column))
