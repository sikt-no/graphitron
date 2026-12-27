-- Records a producer hands back that are lifted: re-read by their keys from one anchor table onto the
-- field's table-bound type, stated once every depth's paths are. A service's records lift where the
-- field's type is bound to their table, the anchor that table, and so does an insert's or an update's,
-- the written table's rows it hands back; a root routine write's along the
-- field's path when the path lands on the records' table and every step joins by column pairs, the
-- anchor the table its first step leaves the routine's result for. A polymorphic service's lift is
-- per participant, a plain join of stored facts its reader states.
SELECT p.graph_name, p.coordinate, r.shape, r.table_source_name AS anchor_source_name,
       r.table_schema AS anchor_schema, r.table_name AS anchor_table
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_tabletype tt
    ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
   AND tt.table_source_name = r.table_source_name AND tt.table_schema = r.table_schema
   AND tt.table_name = r.table_name
 WHERE p.graph_name = ?1 AND p.kind IN ('SERVICE', 'INSERT', 'UPDATE') AND r.shape IN ('SINGLE_RECORD', 'RECORD_LIST')
UNION ALL
SELECT p.graph_name, p.coordinate, r.shape, s.to_source_name, s.to_schema, s.to_table
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_join_path jp
    ON jp.graph_name = p.graph_name AND jp.coordinate = p.coordinate
   AND jp.target_type = ft.target_type_name AND jp.target_source_name = r.table_source_name
   AND jp.target_schema = r.table_schema AND jp.target_table = r.table_name
  JOIN graphitron_join_path_step s
    ON s.graph_name = jp.graph_name AND s.coordinate = jp.coordinate
   AND s.target_type = jp.target_type AND s.position = 0
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT'
   AND r.shape IN ('SINGLE_RECORD', 'RECORD_LIST')
   -- Every step joins by column pairs; a @routine step or a condition method alone the lift cannot take.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step a
                    WHERE a.graph_name = s.graph_name AND a.coordinate = s.coordinate
                      AND a.target_type = s.target_type
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                                       WHERE c.graph_name = a.graph_name AND c.coordinate = a.coordinate
                                         AND c.target_type = a.target_type AND c.position = a.position))
