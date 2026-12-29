-- Lift result rule: the lifts of origin TARGET, the re-read of the records an occurrence's own call or
-- write returned, by their keys, onto its field's table-bound type. A service's records lift where
-- the field's type is bound to their table, at a root or under an object, and so do an insert's or
-- an update's, the written table's rows it hands back: their keys are bound at that table, and the
-- re-read walks no path. A root routine write's records lift along the field's path when the path
-- lands on the records' table and every step joins by column pairs: its rows are its function's, so
-- the query starts at the path's first hop, whose arrival is keyed by the routine's columns matched to
-- it, and every later step is a hop after it. Either lands as the field's type. A root service
-- handing back records of an interface binding no table, whose participants are on tables of their
-- own, lifts each participant's records from that participant's table, by its primary key, landing as
-- the participant its table tells apart: one lift per participant table. An interface binding a table
-- is lifted onto it by the first arm, for every participant, whether a discriminator tells them apart
-- or the one member on its table is every row, so the two arms never both lift one field.
SELECT p.graph_name, p.coordinate, ft.target_type_name AS landing_type, 'TARGET' AS origin,
       FALSE AS walks_path, 'KEY_TABLE' AS start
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
SELECT p.graph_name, p.coordinate, ft.target_type_name, 'TARGET', TRUE, 'FIRST_HOP'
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
UNION ALL
SELECT p.graph_name, p.coordinate, pt.participant_type, 'TARGET', FALSE, 'KEY_TABLE'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence_participant pt
    ON pt.graph_name = p.graph_name AND pt.coordinate = p.coordinate AND pt.recognized_by = 'TABLE'
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'ROOT'
   AND r.shape IN ('SINGLE_RECORD', 'RECORD_LIST')
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
                    WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name)
