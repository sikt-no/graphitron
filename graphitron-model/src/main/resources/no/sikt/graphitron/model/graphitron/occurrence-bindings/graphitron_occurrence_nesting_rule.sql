-- A single object with no table and no producer of its own, whose need is met by an empty path: a
-- list, a table-bound object, a producer's result, an @externalField's object or anything read down
-- a path is no nesting field.
SELECT o.graph_name,
       o.coordinate,
       p.target_type,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type gt ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name
  JOIN graphitron_path p
    ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate AND p.target_type = ft.target_type_name
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD' AND f.list_depth = 0 AND gt.kind = 'OBJECT'
   AND p.kind = 'JOIN' AND p.origin = 'EMPTY'
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
                     WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer op
                     WHERE op.graph_name = o.graph_name AND op.coordinate = o.coordinate)
   -- An @externalField's value is the object its expression hands over, not its parent's row.
   AND NOT EXISTS (SELECT 1 FROM graphitron_code_reference xr
                     WHERE xr.graph_name = o.graph_name AND xr.coordinate = o.element_coordinate
                       AND xr.directive_name = 'externalField' AND xr.method_descriptor IS NOT NULL))
