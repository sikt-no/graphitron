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
