-- Member path defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect, at the path element, for a condition on the path of a field whose own
-- rows a member of its parent's object hands over. Those rows are found by their primary key and the
-- path is never walked, so nothing would call the condition and the rows it excludes would be
-- answered. An object of a class is no table's row, so there is no table to call it with either.
--
-- Judged at any element of the path, a condition being lost wherever it stands. A path with no
-- condition says how the rows relate and narrows none of them, so it is left alone. Once per element
-- and field, the detail the field, which for an inherited path is not the one the element is written
-- on.
--
-- The path the field writes itself.
SELECT DISTINCT k.graph_name, e.source_name, e.element_line AS source_line,
       e.element_column AS source_column, 'PATH_CONDITION_UNDER_OBJECT' AS code,
       o.element_coordinate AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_source_key k
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.coordinate = k.coordinate
  JOIN graphitron_join_path_claim_element e
    ON e.graph_name = o.graph_name AND e.claim_coordinate = o.element_coordinate
 WHERE k.graph_name = ?1 AND k.read = 'ACCESSOR' AND k.key_of = 'TARGET'
   AND EXISTS (SELECT 1 FROM graphql_ast_entry ae
                 JOIN graphitron_ast_code_reference_entry c
                   ON c.graph_name = ae.graph_name AND c.source_name = ae.source_name
                  AND c.source_line = ae.source_line AND c.source_column = ae.source_column
                WHERE ae.graph_name = e.graph_name AND ae.source_name = e.source_name
                  AND ae.parent_line = e.element_line AND ae.parent_column = e.element_column
                  AND c.method IS NOT NULL)
UNION ALL
-- The path it inherits from the same-named field of an interface its type implements, where it writes
-- none; not an interface's that another one the type implements extends and overrides.
SELECT DISTINCT k.graph_name, e.source_name, e.element_line, e.element_column,
       'PATH_CONDITION_UNDER_OBJECT', o.element_coordinate, 'occurrence-depth-defects'
  FROM graphitron_occurrence_source_key k
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.coordinate = k.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_implements_interface ii
    ON ii.graph_name = f.graph_name AND ii.type_name = f.type_name
  JOIN graphitron_field inf
    ON inf.graph_name = ii.graph_name AND inf.type_name = ii.interface_name
   AND inf.field_name = f.field_name
  JOIN graphitron_join_path_claim_element e
    ON e.graph_name = inf.graph_name AND e.claim_coordinate = inf.coordinate
 WHERE k.graph_name = ?1 AND k.read = 'ACCESSOR' AND k.key_of = 'TARGET'
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim own
                    WHERE own.graph_name = f.graph_name AND own.element_coordinate = f.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphql_implements_interface near
                     JOIN graphql_implements_interface up
                       ON up.graph_name = near.graph_name AND up.type_name = near.interface_name
                      AND up.interface_name = inf.type_name
                     JOIN graphitron_field nf
                       ON nf.graph_name = near.graph_name AND nf.type_name = near.interface_name
                      AND nf.field_name = f.field_name
                     JOIN graphitron_join_path_claim nc
                       ON nc.graph_name = nf.graph_name AND nc.element_coordinate = nf.coordinate
                    WHERE near.graph_name = f.graph_name AND near.type_name = f.type_name)
   AND EXISTS (SELECT 1 FROM graphql_ast_entry ae
                 JOIN graphitron_ast_code_reference_entry c
                   ON c.graph_name = ae.graph_name AND c.source_name = ae.source_name
                  AND c.source_line = ae.source_line AND c.source_column = ae.source_column
                WHERE ae.graph_name = e.graph_name AND ae.source_name = e.source_name
                  AND ae.parent_line = e.element_line AND ae.parent_column = e.element_column
                  AND c.method IS NOT NULL)
