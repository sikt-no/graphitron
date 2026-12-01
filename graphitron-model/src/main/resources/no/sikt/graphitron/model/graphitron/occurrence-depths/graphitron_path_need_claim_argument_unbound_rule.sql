-- The argumentUnbound rule's claims on the occurrences at the depth ?4, carrying its priority ?3: an
-- argument under a field with no needs whose target has no table and no member with one needs the
-- target, starting on its own one source table and landing there unless it writes a path.
SELECT DISTINCT o.graph_name, o.coordinate, ft.target_type_name AS target_type, 'argumentUnbound' AS rule,
       st.table_source_name AS start_source_name, st.table_schema AS start_schema,
       st.table_name AS start_table,
       CASE WHEN cl.element_coordinate IS NULL THEN st.table_source_name END AS landing_source_name,
       CASE WHEN cl.element_coordinate IS NULL THEN st.table_schema END AS landing_schema,
       CASE WHEN cl.element_coordinate IS NULL THEN st.table_name END AS landing_table,
       CAST(?3 AS INTEGER) AS priority,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_source_table st ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_field pf ON pf.graph_name = p.graph_name AND pf.coordinate = p.element_coordinate
  JOIN graphitron_field_target ft ON ft.graph_name = pf.graph_name AND ft.type_name = pf.type_name AND ft.field_name = pf.field_name
  LEFT JOIN graphitron_join_path_claim cl ON cl.graph_name = o.graph_name AND cl.element_coordinate = o.element_coordinate AND (cl.claim_kind <> 'REFERENCE_FOR' OR cl.target_type = ft.target_type_name)
 WHERE o.graph_name = ?1 AND o.depth = ?4 AND o.kind = 'FIELD_ARGUMENT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table pn0
                     WHERE pn0.graph_name = p.graph_name AND pn0.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
                     WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_member pm
                     JOIN graphitron_tabletype mt
                       ON mt.graph_name = pm.graph_name AND mt.type_name = pm.member_type_name
                    WHERE pm.graph_name = ft.graph_name AND pm.container_name = ft.target_type_name)
