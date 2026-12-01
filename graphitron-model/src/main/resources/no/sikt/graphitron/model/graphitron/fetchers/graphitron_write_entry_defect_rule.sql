-- A @service whose service owns its transaction, at the @service, on a field that is no root
-- mutation field: only a top-level mutation field has a transaction of its own for the service to
-- step out of. A field under a mutation's payload is not one.
SELECT se.graph_name, se.source_name, se.source_line, se.source_column,
       'SERVICE_TRANSACTION_OUTSIDE_MUTATION' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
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
-- from them and the errors field are what such a type holds.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_RESULT_HOLDS_ONLY_KEYS' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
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
       'REREAD_OF_DELETED_ROWS' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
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
-- A write the tables it is read on disagree about, at its @mutation: the table its return or the
-- fields re-reading its written rows bind and the one @mutation(table:) names are not one table, so
-- graphitron_producer_write states no table for it. A write read on no table at all is not this.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'WRITE_TABLES_DISAGREE' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_producer p
    ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'mutation' AND da.ordinal = 0
   AND p.kind IN ('INSERT', 'UPDATE', 'DELETE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_write w
                    WHERE w.graph_name = p.graph_name AND w.type_name = p.type_name
                      AND w.field_name = p.field_name)
   AND da.source_name IS NOT NULL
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
