-- The argumentMember rule's claims on the occurrences at the depth ?3, carrying its priority ?2: an
-- argument under a field with no needs whose target is an interface or a union needs each member with
-- a table, starting on the interface's own table where it has one and on the member's otherwise, and
-- landing on the member's unless it writes a path. The arguments of an interface with a table carrying
-- @discriminate are argumentTableBound's, landing once on its own table.
SELECT DISTINCT o.graph_name, o.coordinate, pm.member_type_name AS target_type, 'argumentMember' AS rule,
       COALESCE(it.table_source_name, mt.table_source_name) AS start_source_name,
       COALESCE(it.table_schema, mt.table_schema) AS start_schema,
       COALESCE(it.table_name, mt.table_name) AS start_table,
       CASE WHEN cl.element_coordinate IS NULL THEN mt.table_source_name END AS landing_source_name,
       CASE WHEN cl.element_coordinate IS NULL THEN mt.table_schema END AS landing_schema,
       CASE WHEN cl.element_coordinate IS NULL THEN mt.table_name END AS landing_table,
       CAST(?2 AS INTEGER) AS priority
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_field pf ON pf.graph_name = p.graph_name AND pf.coordinate = p.element_coordinate
  JOIN graphitron_field_target ft ON ft.graph_name = pf.graph_name AND ft.type_name = pf.type_name AND ft.field_name = pf.field_name
  JOIN graphitron_type gt ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name
   AND gt.kind IN ('INTERFACE', 'UNION')
  JOIN graphitron_type_member pm ON pm.graph_name = ft.graph_name AND pm.container_name = ft.target_type_name
  JOIN graphitron_tabletype mt ON mt.graph_name = pm.graph_name AND mt.type_name = pm.member_type_name
  LEFT JOIN graphitron_tabletype it ON it.graph_name = ft.graph_name AND it.type_name = ft.target_type_name
  LEFT JOIN graphitron_join_path_claim cl ON cl.graph_name = o.graph_name AND cl.element_coordinate = o.element_coordinate AND (cl.claim_kind <> 'REFERENCE_FOR' OR cl.target_type = pm.member_type_name)
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'FIELD_ARGUMENT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type dt
                      JOIN graphql_directive_application da
                        ON da.graph_name = dt.graph_name AND da.coordinate = dt.type_name
                       AND da.directive_name = 'discriminate'
                    WHERE dt.graph_name = ft.graph_name AND dt.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table pn0
                     WHERE pn0.graph_name = p.graph_name AND pn0.coordinate = p.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st0
                 WHERE st0.graph_name = o.graph_name AND st0.coordinate = o.coordinate)
