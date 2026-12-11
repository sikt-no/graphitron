-- Result shape defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect.
-- A query root's @routine read returning no object type, at the field. Where its path ends on the
-- routine, no step leaving its result, the routine's result rows bind the returned type, and only an
-- object type has fields to read their columns into. An interface or a union is refused whatever the
-- path, a step leaving the result included, and as a connection's node as much as returned bare: a
-- read of several types' rows off a routine is not generated. The detail is the type returned, a
-- connection's node where the field returns one.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_RETURN_NOT_OBJECT' AS code, ft.target_type_name AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_routine pr ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.start = 'ROOT'
   AND ((NOT EXISTS (SELECT 1 FROM graphitron_type t
                      WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT')
         AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                          WHERE s.graph_name = f.graph_name AND s.coordinate = f.coordinate))
        OR EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
                      AND t.kind IN ('INTERFACE', 'UNION')))
UNION ALL
-- A list over one value, at the field: a service whose method hands back one value, or a write
-- returning an object, which it hands back once however many rows it writes, under a field
-- declaring a list. A list of what the producer delivers once has nothing to list.
SELECT ps.graph_name, el.source_name, el.source_line, el.source_column,
       'LIST_OVER_ONE_VALUE', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_producer_service ps
  JOIN graphitron_field f
    ON f.graph_name = ps.graph_name AND f.type_name = ps.type_name AND f.field_name = ps.field_name
  JOIN code_method m
    ON m.source_name = ps.method_source_name AND m.class_name = ps.method_class_name
   AND m.method_name = ps.method_name AND m.descriptor = ps.method_descriptor
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE ps.graph_name = ?1 AND f.is_list AND m.result_delivery IS NOT NULL AND m.result_delivery <> 'MANY'
UNION ALL
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'LIST_OVER_ONE_VALUE', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type tt
    ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name AND tt.kind = 'OBJECT'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE') AND f.is_list
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype b
                    WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name)
UNION ALL
-- An outcome in a list, at the field: a producer catching into an outcome hands back one, its
-- value or its errors, and a list of them would need one catch per element.
SELECT po.graph_name, el.source_name, el.source_line, el.source_column,
       'OUTCOME_IN_A_LIST', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_producer_outcome po
  JOIN graphitron_field f
    ON f.graph_name = po.graph_name AND f.type_name = po.type_name AND f.field_name = po.field_name
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE po.graph_name = ?1 AND f.is_list
UNION ALL
-- A @service handing back a list of table records under a list of payloads whose field taking them
-- is a list too, at the service's field: each record fills one payload, so a payload's field has one
-- record to hold and no list of them. A service handing back the payloads themselves fills each one's
-- list from its own member, a field taking node ids reads them where they are, and an outcome in a
-- list is OUTCOME_IN_A_LIST's. The detail is the payload's field.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'SERVICE_PAYLOAD_IN_A_LIST', df.field_name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate AND r.shape = 'RECORD_LIST'
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence child
    ON child.graph_name = o.graph_name AND child.parent_coordinate = o.coordinate AND child.kind = 'FIELD'
  JOIN graphitron_occurrence_producer_lift l
    ON l.graph_name = child.graph_name AND l.coordinate = child.coordinate
  JOIN graphitron_field df ON df.graph_name = child.graph_name AND df.coordinate = child.element_coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND f.is_list AND df.is_list
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
                    WHERE tt.graph_name = f.graph_name AND tt.type_name = f.named_type)
   -- The payload's field re-reads the records themselves, its type bound to their table and taking
   -- no step; a field following a path off each record is a field of the record, not the payload's,
   -- whatever table the path reaches, the record's own included.
   AND EXISTS (SELECT 1 FROM graphitron_tabletype dt
                WHERE dt.graph_name = df.graph_name AND dt.type_name = df.named_type
                  AND dt.table_source_name = r.table_source_name AND dt.table_schema = r.table_schema
                  AND dt.table_name = r.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = child.graph_name AND s.coordinate = child.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                    WHERE n.graph_name = child.graph_name AND n.coordinate = child.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_outcome po
                    WHERE po.graph_name = f.graph_name AND po.type_name = f.type_name
                      AND po.field_name = f.field_name)
UNION ALL
-- The same, where the service hands back a list of the class its payloads' data field is read off
-- rather than table records: each element fills one payload's data field, which is a list and so has
-- one element to hold. The payload passes its object through to that field, as its OBJECT data field
-- states, and the field's type is backed by the class the method hands back. The detail is the
-- payload's field.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'SERVICE_PAYLOAD_IN_A_LIST', d.field_name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_call_method cm ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
  JOIN graphitron_payload_data_field d
    ON d.graph_name = f.graph_name AND d.type_name = f.named_type AND d.kind = 'OBJECT'
  JOIN graphitron_field df
    ON df.graph_name = d.graph_name AND df.type_name = d.type_name AND df.field_name = d.field_name
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND f.is_list AND df.is_list AND m.result_delivery = 'MANY'
   AND EXISTS (SELECT 1 FROM graphitron_type_backing b
                WHERE b.graph_name = df.graph_name AND b.type_name = df.named_type
                  AND b.class_name = m.result_element_class)
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_outcome po
                    WHERE po.graph_name = f.graph_name AND po.type_name = f.type_name
                      AND po.field_name = f.field_name)
UNION ALL
-- A field returning errors or an @error type on a type whose fields are read from a row of a
-- statement graphitron runs, at its declaration: an error is an exception a producer caught, and such
-- a row holds none. A row is a source of the rules reading one, a table-bound type's own and a plain
-- type's copied from its parent or reached by its parent's path. A record a producer hands back and a
-- write payload's re-read are not, and neither is a row under a producer catching into this type,
-- which is that outcome's value.
SELECT ft.graph_name, d.source_name, d.source_line, d.source_column,
       'ERRORS_IN_A_ROW', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_field_target ft
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = ft.graph_name AND d.type_name = ft.type_name AND d.name = ft.field_name
 WHERE ft.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_errors_field e
                 WHERE e.graph_name = ft.graph_name AND e.type_name = ft.type_name
                   AND e.field_name = ft.field_name)
        OR EXISTS (SELECT 1 FROM graphitron_directive_application de
                    WHERE de.graph_name = ft.graph_name AND de.coordinate = ft.target_type_name
                      AND de.directive_name = 'error'))
   AND EXISTS (SELECT 1 FROM graphitron_field f
                 JOIN graphitron_occurrence o
                   ON o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate
                  AND o.kind = 'FIELD'
                 JOIN graphitron_occurrence_source s
                   ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate
                  AND s.kind = 'TABLE' AND s.rule IN ('declaringTable', 'nestedCopy', 'nestedPath')
                WHERE f.graph_name = ft.graph_name AND f.type_name = ft.type_name
                  AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                                    JOIN graphitron_field pf
                                      ON pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
                                    JOIN graphitron_producer_outcome pc
                                      ON pc.graph_name = pf.graph_name AND pc.type_name = pf.type_name
                                     AND pc.field_name = pf.field_name
                                   WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
                                     AND pc.outcome_type_name = f.type_name))
UNION ALL
-- A child connection whose rows are lifted off a result graphitron was handed rather than selected,
-- at the field: the target's own rows read through a member of a @service's object, or re-read by the
-- keys a @service, a write or a routine handed over. Graphitron does not own the query that found
-- them, so it has no query to page them per parent in. A child connection reached by a path off a
-- handed record is keyed on the record, the source, and is a query graphitron owns and pages.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'CONNECTION_UNDER_HANDED_RESULT', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate AND r.shape = 'CONNECTION'
  JOIN graphitron_occurrence_producer_lift l
    ON l.graph_name = p.graph_name AND l.coordinate = p.coordinate AND l.origin = 'TARGET'
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE p.graph_name = ?1 AND p.start = 'CHILD'
   AND (l.read = 'ACCESSOR'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                    WHERE st.graph_name = p.graph_name AND st.coordinate = p.coordinate
                      AND st.basis = 'HANDED')
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                    WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                      AND pp.kind = 'ROUTINE'))
