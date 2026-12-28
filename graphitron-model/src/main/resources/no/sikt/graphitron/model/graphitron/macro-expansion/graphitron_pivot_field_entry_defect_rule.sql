-- Pivot defect rule: the rows the macro-expansion stage writes into graphitron_entry_defect for what a
-- @pivot's field says alone. For example a @pivot field returning String gives one
-- PIVOT_PROJECTION_NOT_OBJECT row at the field.
-- A field with a @service is left alone: the service produces its value and the @pivot reads nothing.
-- A pivot returning a scalar, an enum, an interface or a union, at the field: a projection is an object
-- type whose fields are its slots. The detail is the type.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'PIVOT_PROJECTION_NOT_OBJECT' AS code, f.named_type AS detail, 'macro-expansion' AS stage
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND t.kind IN ('SCALAR', 'ENUM', 'INTERFACE', 'UNION')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
UNION ALL
-- A pivot whose field writes no path, at the @pivot: nothing says which table holds the rows to
-- aggregate. A field inherits the path the same-named field of an interface its type implements
-- writes. A root field owes none, being PIVOT_AT_ROOT, and an empty path is REFERENCE_PATH_EMPTY. The
-- detail is the field.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       'PIVOT_WITHOUT_PATH', d.coordinate, 'macro-expansion'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application r
                    WHERE r.graph_name = d.graph_name AND r.coordinate = d.coordinate
                      AND r.directive_name IN ('reference', 'routine'))
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
   AND NOT EXISTS (SELECT 1 FROM graphql_implements_interface ii
                     JOIN graphitron_field f2
                       ON f2.graph_name = ii.graph_name AND f2.type_name = ii.interface_name
                      AND f2.field_name = f.field_name
                     JOIN graphql_directive_application r
                       ON r.graph_name = f2.graph_name AND r.coordinate = f2.coordinate
                      AND r.directive_name = 'reference'
                    WHERE ii.graph_name = f.graph_name AND ii.type_name = f.type_name)
UNION ALL
-- A @pivot(vocabulary:) naming no enum of the schema, at the @pivot: the enum's values are the slots'
-- names and their @field(name:) the tokens, so nothing else says what a slot filters on. The detail is
-- the name as written.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       'PIVOT_VOCABULARY_NOT_ENUM', p.vocabulary_ref, 'macro-expansion'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
 WHERE p.graph_name = ?1 AND p.vocabulary_ref IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = p.graph_name AND t.type_name = p.vocabulary_ref AND t.kind = 'ENUM')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
UNION ALL
-- An argument written on a pivot's field, on an interface's too, at the argument: a pivot aggregates
-- every row its parent's key matches, and no filter, ordering or page of it reads one. A field
-- with a @routine is left alone too: the call may take the argument, and the pivot is refused already.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ARGUMENT_UNBOUND', CAST(NULL AS VARCHAR), 'macro-expansion'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_argument a
    ON a.graph_name = f.graph_name AND a.type_name = f.type_name AND a.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = a.graph_name AND el.coordinate = a.coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name IN ('service', 'routine'))
