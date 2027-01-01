-- @record on an object type bound to a table, or on an object or input type a class stands for: graphitron
-- derives the class from the table, or from the method handing the type over or taking it, and never
-- reads the directive. One on a type nothing gives a class draws nothing. The message names the class derived,
-- and the one written where that is another, which the author may think is used. The fix deletes the bare
-- directive.
SELECT b.graph_name,
       'redundant-record-directive' AS lint_rule,
       b.source_name,
       b.source_line,
       b.source_column,
       b.source_name || ':' || b.source_line || ':' || b.source_column AS place,
       'Type ''' || b.type_name || ''' carries @record'
         || CASE WHEN b.table_name IS NULL AND b.written_class <> b.class_name
                 THEN ' naming ' || b.written_class ELSE '' END
         || ', which is ignored: graphitron derives '
         || CASE WHEN b.table_name IS NOT NULL THEN 'its class from its @table'
                 WHEN b.written_class <> b.class_name
                 THEN 'another class, ' || b.class_name || ', from the method handing it over or taking it'
                 ELSE 'its class from the method handing it over or taking it, here ' || b.class_name END
         || '. Remove the directive.' AS message,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphql_ast_applied_argument_entry w
                              WHERE w.graph_name = b.graph_name AND w.source_name = b.source_name
                                AND w.parent_line = b.source_line AND w.parent_column = b.source_column)
            THEN 'Remove the redundant @record' END AS fix_description,
       b.source_line AS start_line,
       b.source_column AS start_column,
       b.source_line AS end_line,
       b.source_column + 7 AS end_column,
       '' AS replacement
  FROM (SELECT da.graph_name, da.source_name, da.source_line, da.source_column, t.type_name,
               (SELECT MIN(st.type_name) FROM graphitron_table_shaped_type st
                 WHERE st.graph_name = t.graph_name AND st.type_name = t.type_name
                   AND t.kind = 'OBJECT') AS table_name,
               COALESCE((SELECT MIN(tb.class_name) FROM graphitron_type_backing tb
                          WHERE tb.graph_name = t.graph_name AND tb.type_name = t.type_name
                            AND tb.declared_via <> 'BOUND_TABLE'),
                        (SELECT MIN(bc.class_name) FROM graphitron_occurrence_input_type it
                           JOIN graphitron_occurrence_built_class bc
                             ON bc.graph_name = it.graph_name AND bc.coordinate = it.coordinate
                          WHERE it.graph_name = t.graph_name AND it.type_name = t.type_name)) AS class_name,
               (SELECT MIN(v.written_text) FROM graphql_ast_applied_argument_entry w
                  JOIN graphql_ast_value_entry v
                    ON v.graph_name = w.graph_name AND v.source_name = w.source_name
                   AND v.holder_line = w.source_line AND v.holder_column = w.source_column
                   AND v.object_field_name = 'className'
                 WHERE w.graph_name = da.graph_name AND w.source_name = da.source_name
                   AND w.parent_line = da.source_line AND w.parent_column = da.source_column) AS written_class
          FROM graphql_directive_application da
          JOIN graphitron_type t ON t.graph_name = da.graph_name AND t.coordinate = da.coordinate
         WHERE da.graph_name = ?1 AND da.directive_name = 'record') b
  JOIN graphql_ast_type_declaration_entry el
    ON el.graph_name = b.graph_name AND el.name = b.type_name AND el.source_name = b.source_name
   AND EXISTS (SELECT 1 FROM graphql_ast_entry e
                WHERE e.graph_name = b.graph_name AND e.source_name = b.source_name
                  AND e.source_line = b.source_line AND e.source_column = b.source_column
                  AND e.parent_line = el.source_line AND e.parent_column = el.source_column)
 WHERE (b.table_name IS NOT NULL OR b.class_name IS NOT NULL)
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = b.graph_name AND i.source_name = b.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                      AND x.source_line = el.source_line AND x.source_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = b.graph_name AND r.rule_id = 'redundant-record-directive')
