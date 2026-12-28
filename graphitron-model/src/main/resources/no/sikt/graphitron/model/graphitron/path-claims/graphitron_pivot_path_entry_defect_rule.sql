-- Pivot defect rule: the rows the path-claims stage writes into graphitron_entry_defect for a pivot's
-- path. For example a @pivot over a @reference of two elements gives one PIVOT_PATH_UNSUPPORTED row at
-- the second.
-- A field with a @service is left alone: the service produces its value and the @pivot reads nothing.
-- A pivot whose path is not one step along a foreign key, at the element that makes it so: the second
-- element of a longer path, or an only or first one that joins by a condition or calls a @routine.
-- Whether the one step a path writes resolves is the path's own defect. The detail says which.
SELECT p.graph_name, pe.source_name, pe.element_line AS source_line, pe.element_column AS source_column,
       'PIVOT_PATH_UNSUPPORTED' AS code,
       CASE WHEN pe.place = 1 THEN 'a second step'
            WHEN re.graph_name IS NOT NULL THEN 'a @routine'
            ELSE 'a condition' END AS detail, 'path-claims' AS stage
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_join_path_claim c
    ON c.graph_name = d.graph_name AND c.element_coordinate = d.coordinate AND c.claim_kind = 'FIELD'
  JOIN graphitron_ast_path_entry pe
    ON pe.graph_name = c.graph_name AND pe.source_name = c.source_name
   AND pe.anchor_line = c.source_line AND pe.anchor_column = c.source_column
  LEFT JOIN graphitron_ast_routine_entry re
    ON re.graph_name = pe.graph_name AND re.source_name = pe.source_name
   AND re.source_line = pe.element_line AND re.source_column = pe.element_column
 WHERE p.graph_name = ?1
   AND (pe.place = 1
        OR (pe.place = 0
            AND (re.graph_name IS NOT NULL
                 OR EXISTS (SELECT 1 FROM graphql_ast_entry ae
                              JOIN graphitron_ast_code_reference_entry ce
                                ON ce.graph_name = ae.graph_name AND ce.source_name = ae.source_name
                               AND ce.source_line = ae.source_line AND ce.source_column = ae.source_column
                             WHERE ae.graph_name = pe.graph_name AND ae.source_name = pe.source_name
                               AND ae.parent_line = pe.element_line
                               AND ae.parent_column = pe.element_column))))
   AND NOT EXISTS (SELECT 1 FROM graphql_field_element fe
                     JOIN graphql_root_operation ro
                       ON ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
                    WHERE fe.graph_name = d.graph_name AND fe.coordinate = d.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
