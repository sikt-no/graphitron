-- Routine return defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect, a field calling a @routine whose return its result rows cannot bind or
-- whose return graphitron does not generate off them yet.
-- A query root's @routine read returning a scalar or an enum, at the field, where its path ends on
-- the routine, no step leaving its result: the routine's result rows bind the returned type, and only
-- an object type has fields to read their columns into. An interface or a union is the deferral
-- below. The detail is the type returned.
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
   AND NOT EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type
                      AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = f.graph_name AND s.coordinate = f.coordinate)
UNION ALL
-- The same under a parent, at the field, whatever its path: a step leaving the result arrives at a
-- table's rows, which bind no scalar either. Read off the written @routine, a path taking no step for
-- such a target. The detail is the type returned, once per field however many places it is reached at.
SELECT DISTINCT da.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_RETURN_NOT_OBJECT', ft.target_type_name, 'occurrence-depth-defects'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type t
    ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name AND t.kind IN ('SCALAR', 'ENUM')
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'routine'
   -- A name no table-valued function answers is the path element's to refuse.
   AND EXISTS (SELECT 1 FROM graphitron_path_element_routine e
                WHERE e.graph_name = da.graph_name AND e.source_name = da.source_name
                  AND e.source_line = da.source_line AND e.source_column = da.source_column)
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
UNION ALL
-- A root @routine returning an interface or a union, bare or as a connection's node, at the field:
-- several types' rows off a routine's result are not generated yet. A query root's read is deferred
-- whatever the path, a step leaving the result included, an interface a @table binds included; a
-- mutation root's routine write for every interface or union but one a @table binds, whose rows the
-- write re-reads off that one table. The detail is the type returned, a connection's node where the
-- field returns one.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'POLYMORPHIC_RETURN_UNSUPPORTED', ft.target_type_name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_routine pr ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.start = 'ROOT'
   AND EXISTS (SELECT 1 FROM graphitron_type t
                WHERE t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
                  AND t.kind IN ('INTERFACE', 'UNION'))
   AND (ro.operation = 'QUERY'
        OR NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                        WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name))
UNION ALL
-- The same under a parent, at the field: a field of a type no root operation names, written with a
-- @routine, returning an interface or a union, bare or as a connection's node, whatever its path. A
-- child routine is a step of its field's path rather than a producer, and its path takes no step for
-- a target several types' rows would be, so the rule reads the written @routine. An interface a
-- @table binds, told apart by a discriminator on that one table, is a table's rows and is not this.
-- The detail is the type returned, once per field however many places it is reached at.
SELECT DISTINCT da.graph_name, el.source_name, el.source_line, el.source_column,
       'POLYMORPHIC_RETURN_UNSUPPORTED', ft.target_type_name, 'occurrence-depth-defects'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type t
    ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name AND t.kind IN ('INTERFACE', 'UNION')
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'routine'
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name)
UNION ALL
-- The payload of a mutation's @routine that is a row its parent selected and an object of a class as
-- well, at the type's declarations: a row beside an object read by accessor is a mix the fetchers stage
-- lets through, and the write's payload is a third thing its fields would be fetched from. Reached as a
-- row alone beside the payload, or as an object of a jOOQ record, it is the fetchers stage's.
SELECT DISTINCT d.graph_name, d.source_name, d.source_line, d.source_column,
       'RESULT_SHAPES_CONFLICT', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field_target ft
    ON ft.graph_name = p.graph_name AND ft.type_name = p.type_name AND ft.field_name = p.field_name
  JOIN graphitron_result r
    ON r.graph_name = ft.graph_name AND r.type_name = ft.target_type_name AND r.shape = 'ROW'
  JOIN graphitron_result_class rc ON rc.graph_name = ft.graph_name AND rc.type_name = ft.target_type_name
  JOIN graphql_ast_type_declaration_entry d ON d.graph_name = ft.graph_name AND d.name = ft.target_type_name
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_result_class jc
                     JOIN code_classpath_class k
                       ON k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                      AND k.class_name = jc.class_name
                    WHERE jc.graph_name = ft.graph_name AND jc.type_name = ft.target_type_name
                      AND k.is_jooq_record = TRUE)
UNION ALL
-- A type with no @table a @routine's rows are read as, which has them from more than one place, at the
-- type's declarations: its fields are read off one routine's result, and there is no one to read them
-- off where another routine's rows, another table's or an object of a class are the same type, even a
-- class graphitron reads by accessor. So is a payload of a read at the query root, whose data field
-- re-reads what the routine answered, where a field below the root returns it as a row. A type a jOOQ
-- record backs is the fetchers stage's.
SELECT DISTINCT d.graph_name, d.source_name, d.source_line, d.source_column,
       'RESULT_SHAPES_CONFLICT', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_routine_result rr
  JOIN graphitron_type t ON t.graph_name = rr.graph_name AND t.type_name = rr.target_type_name AND t.kind = 'OBJECT'
  JOIN graphql_ast_type_declaration_entry d ON d.graph_name = rr.graph_name AND d.name = rr.target_type_name
 WHERE rr.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = rr.graph_name AND b.type_name = rr.target_type_name)
   -- The field reads the routine's rows as the type: a payload at the query root holds none.
   AND NOT (EXISTS (SELECT 1 FROM graphitron_payload_data_field pd
                     WHERE pd.graph_name = rr.graph_name AND pd.type_name = rr.target_type_name
                       AND pd.kind = 'RECORDS')
            AND EXISTS (SELECT 1 FROM graphql_root_operation ro
                         WHERE ro.graph_name = rr.graph_name AND ro.type_name = rr.type_name))
   AND (EXISTS (SELECT 1 FROM graphitron_payload_data_field pd
                 WHERE pd.graph_name = rr.graph_name AND pd.type_name = rr.target_type_name
                   AND pd.kind = 'RECORDS')
        OR EXISTS (SELECT 1 FROM graphitron_routine_result o
                    WHERE o.graph_name = rr.graph_name AND o.target_type_name = rr.target_type_name
                      AND NOT (o.table_source_name = rr.table_source_name AND o.table_schema = rr.table_schema
                               AND o.table_name = rr.table_name))
        OR EXISTS (SELECT 1 FROM graphitron_result_table rt
                    WHERE rt.graph_name = rr.graph_name AND rt.type_name = rr.target_type_name
                      AND NOT (rt.table_source_name = rr.table_source_name AND rt.table_schema = rr.table_schema
                               AND rt.table_name = rr.table_name))
        OR EXISTS (SELECT 1 FROM graphitron_result_class rc
                    WHERE rc.graph_name = rr.graph_name AND rc.type_name = rr.target_type_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                     JOIN code_classpath_class k
                       ON k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                      AND k.class_name = rc.class_name
                    WHERE rc.graph_name = rr.graph_name AND rc.type_name = rr.target_type_name
                      AND k.is_jooq_record = TRUE)
