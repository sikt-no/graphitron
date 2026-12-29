-- Pivot defect rule: the rows the path-claims stage writes into graphitron_entry_defect for what a
-- @pivot's field says that no pivot can be, its type and slots aside. For example a @pivot over a
-- @reference of two elements gives one PIVOT_PATH_UNSUPPORTED row at the second.
-- A field another claim contends at is the CLAIMS_CONFLICT alone: which of the two the author keeps
-- decides whether anything below is a mistake. A @routine contends below the root too, as a step of
-- the field's path.
SELECT x.graph_name, x.source_name, x.source_line, x.source_column, x.code, x.detail,
       'path-claims' AS stage
  FROM (
-- A pivot returning a scalar, an enum, an interface or a union, at the field: a projection is an object
-- type whose fields are its slots. The detail is the type.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'PIVOT_PROJECTION_NOT_OBJECT' AS code, f.named_type AS detail, d.coordinate AS pivot_coordinate
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND t.kind IN ('SCALAR', 'ENUM', 'INTERFACE', 'UNION')
UNION ALL
-- A pivot whose field writes no path, at the @pivot: nothing says which table holds the rows to
-- aggregate. A field inherits the path the same-named field of an interface its type implements
-- writes. A root field owes none, being PIVOT_AT_ROOT, and an empty path is REFERENCE_PATH_EMPTY. The
-- detail is the field.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       'PIVOT_WITHOUT_PATH', d.coordinate, d.coordinate
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application r
                    WHERE r.graph_name = d.graph_name AND r.coordinate = d.coordinate
                      AND r.directive_name = 'reference')
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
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
       'PIVOT_VOCABULARY_NOT_ENUM', p.vocabulary_ref, d.coordinate
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
 WHERE p.graph_name = ?1 AND p.vocabulary_ref IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = p.graph_name AND t.type_name = p.vocabulary_ref AND t.kind = 'ENUM')
UNION ALL
-- An argument written on a pivot's field, on an interface's too, at the argument: a pivot aggregates
-- every row its parent's key matches, and no filter, ordering or page of it reads one.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ARGUMENT_UNBOUND', CAST(NULL AS VARCHAR), d.coordinate
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_argument a
    ON a.graph_name = f.graph_name AND a.type_name = f.type_name AND a.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = a.graph_name AND el.coordinate = a.coordinate
 WHERE p.graph_name = ?1
UNION ALL
-- A @condition on a pivot's field, at the @condition: a pivot takes no predicate, so the rows it was
-- written to leave out would be aggregated. A root field is PIVOT_AT_ROOT. The detail is the field.
SELECT p.graph_name, cd.source_name, cd.source_line, cd.source_column,
       'PIVOT_CONDITION_UNSUPPORTED', d.coordinate, d.coordinate
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphql_directive_application cd
    ON cd.graph_name = d.graph_name AND cd.coordinate = d.coordinate AND cd.directive_name = 'condition'
 WHERE p.graph_name = ?1 AND cd.source_name IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
UNION ALL
-- A pivot whose path is not one step along a foreign key, at the element that makes it so: the second
-- element of a longer path, or an only or first one that joins by a condition.
-- Whether the one step a path writes resolves is the path's own defect. The detail says which.
SELECT p.graph_name, pe.source_name, pe.element_line AS source_line, pe.element_column AS source_column,
       'PIVOT_PATH_UNSUPPORTED' AS code,
       CASE WHEN pe.place = 1 THEN 'a second step'
            ELSE 'a condition' END AS detail, d.coordinate
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_join_path_claim c
    ON c.graph_name = d.graph_name AND c.element_coordinate = d.coordinate AND c.claim_kind = 'FIELD'
  JOIN graphitron_ast_path_entry pe
    ON pe.graph_name = c.graph_name AND pe.source_name = c.source_name
   AND pe.anchor_line = c.source_line AND pe.anchor_column = c.source_column
 WHERE p.graph_name = ?1
   AND (pe.place = 1
        OR (pe.place = 0
            AND EXISTS (SELECT 1 FROM graphql_ast_entry ae
                        JOIN graphitron_ast_code_reference_entry ce
                          ON ce.graph_name = ae.graph_name AND ce.source_name = ae.source_name
                         AND ce.source_line = ae.source_line AND ce.source_column = ae.source_column
                       WHERE ae.graph_name = pe.graph_name AND ae.source_name = pe.source_name
                         AND ae.parent_line = pe.element_line
                         AND ae.parent_column = pe.element_column)))
   AND NOT EXISTS (SELECT 1 FROM graphql_field_element fe
                     JOIN graphql_root_operation ro
                       ON ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
                    WHERE fe.graph_name = d.graph_name AND fe.coordinate = d.coordinate)
UNION ALL
-- A @pivot on a root field, of any operation, at the @pivot: a pivot folds an aggregate of the rows
-- its path reaches into its parent's row, and a root field has no parent row to fold it into. The
-- detail is the field.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       'PIVOT_AT_ROOT', d.coordinate, d.coordinate
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphql_field_element fe ON fe.graph_name = d.graph_name AND fe.coordinate = d.coordinate
  JOIN graphql_root_operation ro ON ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
 WHERE p.graph_name = ?1
UNION ALL
-- A pivot declared a list or a connection, at the field: it answers one object for each row of its
-- parent, a value to each slot, and no list of them. The detail is the field.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'LIST_OVER_ONE_VALUE', d.coordinate, d.coordinate
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  LEFT JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND (f.is_list OR ft.wrapper_type_name IS NOT NULL)
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
) x
 WHERE NOT EXISTS (SELECT 1 FROM graphitron_claim_contender o
                    WHERE o.graph_name = x.graph_name AND o.coordinate = x.pivot_coordinate
                      AND o.kind <> 'PIVOT')
