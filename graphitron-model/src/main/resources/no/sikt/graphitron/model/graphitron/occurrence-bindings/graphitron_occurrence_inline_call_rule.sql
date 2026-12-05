-- An inline call: a field of a projection reading a row nested in it from a table-bound object type,
-- its own nesting excepted, and the type it calls into.
SELECT p.graph_name,
       p.coordinate,
       ft.target_type_name AS callee_type_name
  FROM graphitron_occurrence_projection p
  JOIN graphitron_occurrence_reader r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
  JOIN graphitron_type gt
    ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name AND gt.kind = 'OBJECT'
 WHERE p.graph_name = ?1 AND r.reads = 'NESTED'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_nesting ns
                    WHERE ns.graph_name = p.graph_name AND ns.coordinate = p.coordinate)
