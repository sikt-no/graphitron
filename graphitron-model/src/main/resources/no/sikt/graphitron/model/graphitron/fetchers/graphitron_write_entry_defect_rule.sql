-- A @service whose service owns its transaction, at the @service, on a field that is no root
-- mutation field: only a top-level mutation field has a transaction of its own for the service to
-- step out of. A field under a mutation's payload is not one.
SELECT se.graph_name, se.source_name, se.source_line, se.source_column,
       'SERVICE_TRANSACTION_OUTSIDE_MUTATION' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_ast_service_entry se
  -- The application's parent entry is the field definition it was written on.
  JOIN graphql_ast_entry e
    ON e.graph_name = se.graph_name AND e.source_name = se.source_name
   AND e.source_line = se.source_line AND e.source_column = se.source_column
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.parent_line AND d.source_column = e.parent_column
 WHERE se.graph_name = ?1 AND (se.transaction_control = 'SERVICE'
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = d.graph_name AND ro.operation = 'MUTATION'
                      AND ro.type_name = d.type_name))
UNION ALL
-- A field reading a member off what a write hands back, at the field: an insert, update, delete or
-- @routine write hands back its keys and not an object of a class, so a field under the object type
-- it returns reads nothing there. A field re-reading the written rows by those keys, an id encoded
-- from them and the errors field are what such a type holds. Once per field, however many writes
-- return its type.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_RESULT_HOLDS_ONLY_KEYS' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field_target ft
    ON ft.graph_name = p.graph_name AND ft.type_name = p.type_name AND ft.field_name = p.field_name
  JOIN graphitron_reader rd
    ON rd.graph_name = ft.graph_name AND rd.type_name = ft.target_type_name AND rd.reads = 'ACCESSOR'
  JOIN graphitron_field f
    ON f.graph_name = rd.graph_name AND f.type_name = rd.type_name AND f.field_name = rd.field_name
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND (p.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE')
   AND f.named_type <> 'ID'
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype b
                    WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                    WHERE rc.graph_name = ft.graph_name AND rc.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field e
                    WHERE e.graph_name = f.graph_name AND e.type_name = f.type_name
                      AND e.field_name = f.field_name))
UNION ALL
-- A re-read of what a delete removed, at the delete's own field returning a @table type: the rows are
-- gone once the delete runs; what it hands back is their keys. A field under the type re-reading them
-- is occurrence-producers'.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'REREAD_OF_DELETED_ROWS' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_producer p
  JOIN graphitron_field_target ft
    ON ft.graph_name = p.graph_name AND ft.type_name = p.type_name AND ft.field_name = p.field_name
  JOIN graphitron_tabletype b
    ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND (p.kind = 'DELETE')
UNION ALL
-- A payload a delete returns that a field of another kind returns too, at the delete's field, the
-- detail the payload: a delete's payload holds the ids of rows that are gone and its errors, rendered
-- for deletes alone, while an insert, an update, a service or a read hands the same type something
-- else to read. Two deletes sharing a payload read it alike.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'PAYLOAD_SHARED_ACROSS_KINDS' AS code, ft.target_type_name AS detail, 'fetchers' AS stage
  FROM graphitron_producer p
  JOIN graphitron_field_target ft
    ON ft.graph_name = p.graph_name AND ft.type_name = p.type_name AND ft.field_name = p.field_name
  JOIN graphitron_type tt
    ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name AND tt.kind = 'OBJECT'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND (p.kind = 'DELETE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype b
                    WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name)
   AND EXISTS (SELECT 1 FROM graphitron_field of
                WHERE of.graph_name = ft.graph_name AND of.named_type = ft.target_type_name
                  AND NOT EXISTS (SELECT 1 FROM graphitron_producer op
                                   WHERE op.graph_name = of.graph_name AND op.type_name = of.type_name
                                     AND op.field_name = of.field_name AND op.kind = 'DELETE')))
UNION ALL
-- A write the tables it is read on disagree about, at its @mutation: the table its return or the
-- fields re-reading its written rows bind and the one @mutation(table:) names are not one table, so
-- graphitron_producer_write states no table for it. A write read on no table at all is not this.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'WRITE_TABLES_DISAGREE' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_producer p
    ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'mutation'
   AND p.kind IN ('INSERT', 'UPDATE', 'DELETE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_write w
                    WHERE w.graph_name = p.graph_name AND w.type_name = p.type_name
                      AND w.field_name = p.field_name)
   AND (EXISTS (SELECT 1 FROM graphitron_ast_mutation_entry m
                  JOIN graphitron_spelled_table sp
                    ON sp.graph_name = m.graph_name AND sp.spelling = m.table_ref
                   AND sp.candidates = 1
                 WHERE m.graph_name = da.graph_name AND m.source_name = da.source_name
                   AND m.source_line = da.source_line AND m.source_column = da.source_column)
        OR (p.kind IN ('INSERT', 'UPDATE')
            AND (EXISTS (SELECT 1 FROM graphitron_tabletype b
                          WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name)
                 OR EXISTS (SELECT 1 FROM graphitron_producer rr
                              JOIN graphitron_field_target rt
                                ON rt.graph_name = rr.graph_name AND rt.type_name = rr.type_name
                               AND rt.field_name = rr.field_name
                              JOIN graphitron_tabletype b
                                ON b.graph_name = rt.graph_name AND b.type_name = rt.target_type_name
                             WHERE rr.graph_name = ft.graph_name AND rr.type_name = ft.target_type_name
                               AND rr.kind = 'LOOKUP')))))
UNION ALL
-- More than one @error type of an errors field handling VALIDATION, at the errors field, a service's,
-- a routine's or a @mutation write's alike: a payload has one place a validation failure fans out into, and two types would compete for it. The
-- detail is how many members handle it.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'ERRORS_FIELD_VALIDATION_TWICE', CAST(COUNT(DISTINCT mb.member_name) AS VARCHAR), 'fetchers'
  FROM graphitron_errors_field e
  JOIN (SELECT m.graph_name, m.container_name, m.member_type_name AS member_name
          FROM graphitron_type_member m
        UNION
        SELECT ef.graph_name, ef.container_name, ef.container_name
          FROM graphitron_errors_field ef) mb
    ON mb.graph_name = e.graph_name AND mb.container_name = e.container_name
  JOIN graphql_directive_application ea
    ON ea.graph_name = mb.graph_name AND ea.coordinate = mb.member_name AND ea.directive_name = 'error'
  JOIN graphitron_ast_error_handler_entry h
    ON h.graph_name = ea.graph_name AND h.source_name = ea.source_name
   AND h.application_line = ea.source_line AND h.application_column = ea.source_column
   AND h.handler = 'VALIDATION'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = e.graph_name AND el.coordinate = e.type_name || '.' || e.field_name
 WHERE e.graph_name = ?1
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
HAVING COUNT(DISTINCT mb.member_name) > 1
UNION ALL
-- Two handlers of an errors field matching the same failures, at the errors field, whoever's it is: two
-- GENERIC handlers naming one class with one matches, or two DATABASE handlers with one sqlState or code,
-- or neither, and one matches, a matches left out differing from any written. Failures are mapped to the
-- first handler that matches them, so the second would never be reached. One @error type's handlers
-- count too. The detail is the colliding handler kind.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'ERRORS_FIELD_HANDLERS_REPEATED', h1.handler, 'fetchers'
  FROM graphitron_errors_field e
  JOIN (SELECT m.graph_name, m.container_name, m.member_type_name AS member_name
          FROM graphitron_type_member m
        UNION
        SELECT ef.graph_name, ef.container_name, ef.container_name
          FROM graphitron_errors_field ef) mb
    ON mb.graph_name = e.graph_name AND mb.container_name = e.container_name
  JOIN graphql_directive_application ea
    ON ea.graph_name = mb.graph_name AND ea.coordinate = mb.member_name AND ea.directive_name = 'error'
  JOIN graphitron_ast_error_handler_entry h1
    ON h1.graph_name = ea.graph_name AND h1.source_name = ea.source_name
   AND h1.application_line = ea.source_line AND h1.application_column = ea.source_column
  LEFT JOIN graphitron_ast_error_generic_handler_entry g1
    ON g1.graph_name = h1.graph_name AND g1.source_name = h1.source_name
   AND g1.source_line = h1.source_line AND g1.source_column = h1.source_column
  LEFT JOIN graphitron_ast_error_database_handler_entry d1
    ON d1.graph_name = h1.graph_name AND d1.source_name = h1.source_name
   AND d1.source_line = h1.source_line AND d1.source_column = h1.source_column
  JOIN graphql_ast_element_entry el
    ON el.graph_name = e.graph_name AND el.coordinate = e.type_name || '.' || e.field_name
 WHERE e.graph_name = ?1
   AND h1.handler IN ('GENERIC', 'DATABASE')
   AND EXISTS (
     SELECT 1
       FROM (SELECT m.graph_name, m.container_name, m.member_type_name AS member_name
               FROM graphitron_type_member m
             UNION
             SELECT ef.graph_name, ef.container_name, ef.container_name
               FROM graphitron_errors_field ef) mb2
       JOIN graphql_directive_application ea2
         ON ea2.graph_name = mb2.graph_name AND ea2.coordinate = mb2.member_name AND ea2.directive_name = 'error'
       JOIN graphitron_ast_error_handler_entry h2
         ON h2.graph_name = ea2.graph_name AND h2.source_name = ea2.source_name
        AND h2.application_line = ea2.source_line AND h2.application_column = ea2.source_column
       LEFT JOIN graphitron_ast_error_generic_handler_entry g2
         ON g2.graph_name = h2.graph_name AND g2.source_name = h2.source_name
        AND g2.source_line = h2.source_line AND g2.source_column = h2.source_column
       LEFT JOIN graphitron_ast_error_database_handler_entry d2
         ON d2.graph_name = h2.graph_name AND d2.source_name = h2.source_name
        AND d2.source_line = h2.source_line AND d2.source_column = h2.source_column
      WHERE mb2.graph_name = e.graph_name AND mb2.container_name = e.container_name
        AND h2.handler = h1.handler
        AND (h2.source_name, h2.source_line, h2.source_column)
            <> (h1.source_name, h1.source_line, h1.source_column)
        AND g2.class_name IS NOT DISTINCT FROM g1.class_name
        AND COALESCE(d2.sql_state, '') = COALESCE(d1.sql_state, '')
        AND COALESCE(d2.code, '') = COALESCE(d1.code, '')
        AND COALESCE(g2.matches, d2.matches) IS NOT DISTINCT FROM COALESCE(g1.matches, d1.matches))
