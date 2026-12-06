-- A field whose union or interface lists an @error type, or whose type is one, but which is no errors
-- field, at its declaration, by the first rule it breaks: every member @error, a list, and a list
-- that may be null.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_type_member pm
                          WHERE pm.graph_name = f.graph_name AND pm.container_name = f.named_type
                            AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application de
                                             WHERE de.graph_name = pm.graph_name
                                               AND de.coordinate = pm.member_type_name
                                               AND de.directive_name = 'error'))
              THEN 'ERRORS_FIELD_MIXED_MEMBERS'
            WHEN NOT f.is_list THEN 'ERRORS_FIELD_NOT_A_LIST'
            ELSE 'ERRORS_FIELD_NON_NULL' END AS code,
       CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_field f
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE f.graph_name = ?1 AND ((EXISTS (SELECT 1 FROM graphitron_type_member pm
                 JOIN graphitron_directive_application de
                   ON de.graph_name = pm.graph_name AND de.coordinate = pm.member_type_name
                  AND de.directive_name = 'error'
                WHERE pm.graph_name = f.graph_name AND pm.container_name = f.named_type)
        OR EXISTS (SELECT 1 FROM graphitron_directive_application de
                    WHERE de.graph_name = f.graph_name AND de.coordinate = f.named_type
                      AND de.directive_name = 'error'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field e
                    WHERE e.graph_name = f.graph_name AND e.type_name = f.type_name
                      AND e.field_name = f.field_name))
UNION ALL
-- A type with two errors fields, at the first: an outcome has one place for its errors.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'MULTIPLE_ERRORS_FIELDS' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_errors_field e
  JOIN graphitron_field f
    ON f.graph_name = e.graph_name AND f.type_name = e.type_name AND f.field_name = e.field_name
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = e.graph_name AND d.type_name = e.type_name AND d.name = e.field_name
 WHERE e.graph_name = ?1 AND (f.ordinal = (SELECT MIN(f2.ordinal)
                      FROM graphitron_errors_field e2
                      JOIN graphitron_field f2
                        ON f2.graph_name = e2.graph_name AND f2.type_name = e2.type_name
                       AND f2.field_name = e2.field_name
                     WHERE e2.graph_name = e.graph_name AND e2.type_name = e.type_name
                    HAVING COUNT(*) > 1))
UNION ALL
-- A field of an outcome other than its errors field that may not be null, at its declaration: on
-- failure the value is absent, and graphql-java would drop the errors with it. A non-null list is
-- not one, answering an empty list when nothing was produced.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'OUTCOME_FIELD_NON_NULL' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM (SELECT DISTINCT graph_name, outcome_type_name, errors_field_name
          FROM graphitron_producer_outcome WHERE graph_name = ?1) o
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.type_name = o.outcome_type_name
   AND f.field_name <> o.errors_field_name
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE o.graph_name = ?1 AND (f.non_null AND NOT f.is_list)
UNION ALL
-- A checked exception a @service method declares, the method its code reference resolves to, that no
-- handler of its field's outcome covers, at the field: one extending neither RuntimeException nor Error, and neither an IOException nor an
-- InterruptedException, which redact rather than surface. A GENERIC handler covers its class and
-- what extends it, a DATABASE handler every SQLException; a field with no outcome covers none.
-- Judged where the graph resolves the exception's class, its ancestry read off
-- code_throwable_supertype, the platform's included. The detail is the first such exception.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'CHECKED_EXCEPTION_UNHANDLED' AS code, MIN(me.exception_class) AS detail, 'fetchers' AS stage
  FROM graphitron_producer ps
  JOIN graphitron_code_reference cr
    ON cr.graph_name = ps.graph_name AND cr.type_name = ps.type_name
   AND cr.field_name = ps.field_name AND cr.directive_name = 'service'
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = cr.graph_name AND rs.coordinate = cr.coordinate
   AND rs.directive_name = cr.directive_name AND rs.ordinal = cr.ordinal AND rs.owner = cr.owner
  JOIN graphitron_field f
    ON f.graph_name = ps.graph_name AND f.type_name = ps.type_name AND f.field_name = ps.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN code_method_exception me
    ON me.source_name = rs.source_name AND me.class_name = rs.class_name
   AND me.method_name = rs.method_name AND me.descriptor = rs.descriptor
  JOIN code_classpath_class k ON k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND k.class_name = me.exception_class
 WHERE ps.graph_name = ?1 AND (ps.kind = 'SERVICE' AND NOT (me.exception_class = 'java.lang.RuntimeException'
                  OR EXISTS (SELECT 1 FROM code_throwable_supertype st
                              WHERE st.source_name = k.source_name AND st.class_name = me.exception_class
                                AND st.supertype_name = 'java.lang.RuntimeException'))
   AND NOT (me.exception_class = 'java.lang.Error'
                  OR EXISTS (SELECT 1 FROM code_throwable_supertype st
                              WHERE st.source_name = k.source_name AND st.class_name = me.exception_class
                                AND st.supertype_name = 'java.lang.Error'))
   AND NOT (me.exception_class = 'java.io.IOException'
                  OR EXISTS (SELECT 1 FROM code_throwable_supertype st
                              WHERE st.source_name = k.source_name AND st.class_name = me.exception_class
                                AND st.supertype_name = 'java.io.IOException'))
   AND NOT (me.exception_class = 'java.lang.InterruptedException'
                  OR EXISTS (SELECT 1 FROM code_throwable_supertype st
                              WHERE st.source_name = k.source_name AND st.class_name = me.exception_class
                                AND st.supertype_name = 'java.lang.InterruptedException'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_outcome po
                     JOIN graphitron_errors_field ef
                       ON ef.graph_name = po.graph_name AND ef.type_name = po.outcome_type_name
                      AND ef.field_name = po.errors_field_name
                     LEFT JOIN graphitron_type_member tm
                       ON tm.graph_name = ef.graph_name AND tm.container_name = ef.container_name
                     JOIN graphql_directive_application da
                       ON da.graph_name = ef.graph_name
                      AND da.coordinate = COALESCE(tm.member_type_name, ef.container_name)
                      AND da.directive_name = 'error'
                     JOIN graphitron_ast_error_handler_entry h
                       ON h.graph_name = da.graph_name AND h.source_name = da.source_name
                      AND h.application_line = da.source_line AND h.application_column = da.source_column
                     LEFT JOIN graphitron_ast_error_generic_handler_entry g
                       ON g.graph_name = h.graph_name AND g.source_name = h.source_name
                      AND g.source_line = h.source_line AND g.source_column = h.source_column
                    WHERE po.graph_name = ps.graph_name AND po.type_name = ps.type_name
                      AND po.field_name = ps.field_name
                      AND (h.handler = 'GENERIC' AND (me.exception_class = g.class_name
                  OR EXISTS (SELECT 1 FROM code_throwable_supertype st
                              WHERE st.source_name = k.source_name AND st.class_name = me.exception_class
                                AND st.supertype_name = g.class_name))
                           OR h.handler = 'DATABASE' AND (me.exception_class = 'java.sql.SQLException'
                  OR EXISTS (SELECT 1 FROM code_throwable_supertype st
                              WHERE st.source_name = k.source_name AND st.class_name = me.exception_class
                                AND st.supertype_name = 'java.sql.SQLException')))))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
