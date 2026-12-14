-- An insert or an update that writes a text column of a declared length, into a payload whose errors
-- field no @error type with a VALIDATION handler sits on: graphitron checks a written string against
-- its column's length before the statement only when the violation has somewhere to go, so here an
-- over-long value reaches the database, where a DATABASE handler may or may not catch it. A write
-- with no errors field is checked and its violations are the field's own errors, so it draws no
-- finding; a delete writes no column. The columns are the ones an input field under the write's
-- arguments binds on the written table; an update's row key columns identify the row rather than
-- being written, so they do not count. One finding per write, at its field's definition, naming the
-- table; the columns are a set, which a message is no place for.
SELECT DISTINCT b.graph_name,
       'dml-write-length-unrouted' AS lint_rule,
       b.source_name,
       b.source_line,
       b.source_column,
       b.source_name || ':' || b.source_line || ':' || b.source_column AS place,
       b.field_coordinate || ' writes length-bounded columns of ''' || b.table_name
         || ''' but no @error type on its payload''s errors field declares {handler: VALIDATION}, so an'
         || ' over-long value reaches the database. Add {handler: VALIDATION} to one @error type there'
         || ' to have it rejected before the statement. (Graphitron 9''s'
         || ' <recordValidation><schemaErrorType> named that type.)' AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       b.source_line AS start_line,
       b.source_column AS start_column,
       b.source_line AS end_line,
       b.source_column AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM (SELECT w.graph_name, f.coordinate AS field_coordinate, el.source_name, el.source_line,
               el.source_column, w.table_name
          FROM graphitron_occurrence_producer_write w
          JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
          JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
          JOIN graphitron_producer_outcome po
            ON po.graph_name = f.graph_name AND po.type_name = f.type_name AND po.field_name = f.field_name
          JOIN graphitron_errors_field ef
            ON ef.graph_name = po.graph_name AND ef.type_name = po.outcome_type_name
           AND ef.field_name = po.errors_field_name
          JOIN graphitron_occurrence a ON a.graph_name = w.graph_name AND a.field_coordinate = w.coordinate
                                      AND a.coordinate <> w.coordinate
          JOIN graphitron_occurrence_column oc ON oc.graph_name = a.graph_name AND oc.coordinate = a.coordinate
                                              AND oc.table_source_name = w.table_source_name
                                              AND oc.table_schema = w.table_schema
                                              AND oc.table_name = w.table_name
          JOIN sql_column c ON c.source_name = oc.table_source_name AND c.table_schema = oc.table_schema
                           AND c.table_name = oc.table_name AND c.column_name = oc.column_name
         WHERE w.graph_name = ?1 AND w.kind IN ('INSERT', 'UPDATE')
           AND c.declared_length IS NOT NULL AND c.binding_type = 'java.lang.String'
           AND NOT (w.kind = 'UPDATE'
                    AND EXISTS (SELECT 1 FROM sql_row_key rk
                                  JOIN sql_constraint_column kc
                                    ON kc.source_name = rk.source_name AND kc.table_schema = rk.table_schema
                                   AND kc.table_name = rk.table_name AND kc.constraint_name = rk.constraint_name
                                 WHERE rk.source_name = c.source_name AND rk.table_schema = c.table_schema
                                   AND rk.table_name = c.table_name AND kc.column_name = c.column_name))
           AND NOT EXISTS (SELECT 1 FROM graphql_directive_application da
                             JOIN graphitron_ast_error_handler_entry eh
                               ON eh.graph_name = da.graph_name AND eh.source_name = da.source_name
                              AND eh.application_line = da.source_line
                              AND eh.application_column = da.source_column
                              AND eh.handler = 'VALIDATION'
                            WHERE da.graph_name = ef.graph_name AND da.coordinate = ef.container_name
                              AND da.directive_name = 'error')
           AND NOT EXISTS (SELECT 1 FROM graphitron_type_member m
                             JOIN graphql_directive_application da
                               ON da.graph_name = m.graph_name AND da.coordinate = m.member_type_name
                              AND da.directive_name = 'error'
                             JOIN graphitron_ast_error_handler_entry eh
                               ON eh.graph_name = da.graph_name AND eh.source_name = da.source_name
                              AND eh.application_line = da.source_line
                              AND eh.application_column = da.source_column
                              AND eh.handler = 'VALIDATION'
                            WHERE m.graph_name = ef.graph_name AND m.container_name = ef.container_name)
           AND EXISTS (SELECT 1 FROM store_graph_source_input i
                        WHERE i.graph_name = el.graph_name AND i.source_name = el.source_name)
           AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                            WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                              AND x.source_line = el.source_line AND x.source_column = el.source_column)
           AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                            WHERE r.graph_name = w.graph_name AND r.rule_id = 'dml-write-length-unrouted')) b
