-- Routine write payload defect rule: the rows the fetchers stage writes into graphitron_entry_defect
-- for the object a mutation root's @routine returns, where it re-reads no row or re-reads one along a
-- path of its own. For example Mutation.rentFilm returning RentPayload { errors: [RentError] } gives one
-- WRITE_RETURN_UNSUPPORTED row at the mutation field.
--
-- An object holding nothing but errors and IDs, at the write's field: the write commits and answers
-- with a re-read of the rows it wrote, and nothing here re-reads them, an ID naming no member encoding
-- the id of a row that is. The detail is the returned type.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_RETURN_UNSUPPORTED' AS code, f.named_type AS detail, 'fetchers' AS stage
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = t.graph_name AND b.type_name = t.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field df
                    WHERE df.graph_name = t.graph_name AND df.type_name = t.type_name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field e
                                       WHERE e.graph_name = df.graph_name AND e.type_name = df.type_name
                                         AND e.field_name = df.field_name)
                      AND (df.named_type <> 'ID'
                           OR EXISTS (SELECT 1 FROM graphitron_directive_application d
                                       WHERE d.graph_name = df.graph_name AND d.coordinate = df.coordinate
                                         AND d.directive_name IN ('field', 'nodeId'))))
UNION ALL
-- A @reference on the payload's field re-reading the written rows, at the first of them: the write
-- captures the keys of the table the field returns off the function's result, matched by name, and a
-- re-read along a path the author writes is not generated yet. The detail is the type the field returns.
SELECT DISTINCT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'ROUTINE_WRITE_RE_READ_PATH_UNSUPPORTED', ft.target_type_name, 'fetchers'
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field df ON df.graph_name = t.graph_name AND df.type_name = t.type_name
  JOIN graphitron_field_target ft
    ON ft.graph_name = df.graph_name AND ft.type_name = df.type_name AND ft.field_name = df.field_name
  JOIN graphitron_table_shaped_type tb
    ON tb.graph_name = ft.graph_name AND tb.type_name = ft.target_type_name
  JOIN graphql_directive_application dc
    ON dc.graph_name = df.graph_name AND dc.coordinate = df.coordinate
   AND dc.directive_name = 'reference' AND dc.ordinal = 0
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = t.graph_name AND b.type_name = t.type_name)
