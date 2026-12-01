-- The fieldUnbound rule's claims on the occurrences at the depth ?4, carrying its priority ?3: a field
-- whose target has no table and no member with one needs its target, starting and landing on its
-- source table, or landing on no table where its declaration writes a path.
SELECT DISTINCT o.graph_name, o.coordinate, ft.target_type_name AS target_type, 'fieldUnbound' AS rule,
       st.table_source_name AS start_source_name, st.table_schema AS start_schema,
       st.table_name AS start_table,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_join_path_claim wpc
                 WHERE wpc.graph_name = o.graph_name AND wpc.element_coordinate = o.element_coordinate
                   AND wpc.claim_kind = 'FIELD' AND wpc.last_place >= wpc.first_place) THEN NULL ELSE st.table_source_name END AS landing_source_name,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_join_path_claim wpc
                 WHERE wpc.graph_name = o.graph_name AND wpc.element_coordinate = o.element_coordinate
                   AND wpc.claim_kind = 'FIELD' AND wpc.last_place >= wpc.first_place) THEN NULL ELSE st.table_schema END AS landing_schema,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_join_path_claim wpc
                 WHERE wpc.graph_name = o.graph_name AND wpc.element_coordinate = o.element_coordinate
                   AND wpc.claim_kind = 'FIELD' AND wpc.last_place >= wpc.first_place) THEN NULL ELSE st.table_name END AS landing_table,
       CAST(?3 AS INTEGER) AS priority,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_source_table st ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE o.graph_name = ?1 AND o.depth = ?4 AND o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
                     WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_member pm
                     JOIN graphitron_tabletype mt
                       ON mt.graph_name = pm.graph_name AND mt.type_name = pm.member_type_name
                    WHERE pm.graph_name = ft.graph_name AND pm.container_name = ft.target_type_name)
