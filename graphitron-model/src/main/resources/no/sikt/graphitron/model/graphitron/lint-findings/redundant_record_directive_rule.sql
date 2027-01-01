-- @record on an object type bound to a table, or on an object or input type a class stands for: graphitron
-- derives the class from the table, or from the method handing the type over or taking it, and never
-- reads the directive. One on a type nothing gives a class draws nothing. The message names the class derived. The fix deletes the bare directive.
SELECT da.graph_name,
       'redundant-record-directive' AS lint_rule,
       da.source_name,
       da.source_line,
       da.source_column,
       da.source_name || ':' || da.source_line || ':' || da.source_column AS place,
       'Type ''' || t.type_name || ''' carries @record, which is ignored: graphitron derives its class from '
         || CASE WHEN b.table_name IS NOT NULL THEN 'its @table'
                 ELSE 'the method handing it over or taking it, here ' || b.class_name END
         || '. Remove the directive.' AS message,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphql_ast_applied_argument_entry w
                              WHERE w.graph_name = da.graph_name AND w.source_name = da.source_name
                                AND w.parent_line = da.source_line AND w.parent_column = da.source_column)
            THEN 'Remove the redundant @record' END AS fix_description,
       da.source_line AS start_line,
       da.source_column AS start_column,
       da.source_line AS end_line,
       da.source_column + 7 AS end_column,
       '' AS replacement
  FROM graphql_directive_application da
  JOIN graphitron_type t ON t.graph_name = da.graph_name AND t.coordinate = da.coordinate
  JOIN (SELECT rt.graph_name, rt.type_name,
               (SELECT MIN(st.type_name) FROM graphitron_table_shaped_type st
                 WHERE st.graph_name = rt.graph_name AND st.type_name = rt.type_name
                   AND rt.kind = 'OBJECT') AS table_name,
               COALESCE((SELECT MIN(tb.class_name) FROM graphitron_type_backing tb
                          WHERE tb.graph_name = rt.graph_name AND tb.type_name = rt.type_name
                            AND tb.declared_via <> 'BOUND_TABLE'),
                        (SELECT MIN(bc.class_name) FROM graphitron_occurrence_input_type it
                           JOIN graphitron_occurrence_built_class bc
                             ON bc.graph_name = it.graph_name AND bc.coordinate = it.coordinate
                          WHERE it.graph_name = rt.graph_name AND it.type_name = rt.type_name)) AS class_name
          FROM graphitron_type rt
         WHERE rt.graph_name = ?1) b
    ON b.graph_name = t.graph_name AND b.type_name = t.type_name
  JOIN graphql_ast_type_declaration_entry el
    ON el.graph_name = da.graph_name AND el.name = t.type_name AND el.source_name = da.source_name
   AND EXISTS (SELECT 1 FROM graphql_ast_entry e
                WHERE e.graph_name = da.graph_name AND e.source_name = da.source_name
                  AND e.source_line = da.source_line AND e.source_column = da.source_column
                  AND e.parent_line = el.source_line AND e.parent_column = el.source_column)
 WHERE da.graph_name = ?1 AND da.directive_name = 'record'
   AND (b.table_name IS NOT NULL OR b.class_name IS NOT NULL)
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = da.graph_name AND i.source_name = da.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                      AND x.source_line = el.source_line AND x.source_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = da.graph_name AND r.rule_id = 'redundant-record-directive')
