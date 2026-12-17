-- The argumentTableBound rule's claims on the occurrences at the depth ?3, carrying its priority ?2:
-- an argument under a field with no needs, a root field with no path, whose target has a table of its
-- own and is no interface, or is an interface carrying @discriminate, needs the target, starting on
-- the target's table and landing there unless it writes a path: a discriminated interface's arguments
-- land on its own table, the base, which its page is read off.
SELECT DISTINCT o.graph_name, o.coordinate, ft.target_type_name AS target_type, 'argumentTableBound' AS rule,
       tt.table_source_name AS start_source_name, tt.table_schema AS start_schema,
       tt.table_name AS start_table,
       CASE WHEN cl.element_coordinate IS NULL THEN tt.table_source_name END AS landing_source_name,
       CASE WHEN cl.element_coordinate IS NULL THEN tt.table_schema END AS landing_schema,
       CASE WHEN cl.element_coordinate IS NULL THEN tt.table_name END AS landing_table,
       CAST(?2 AS INTEGER) AS priority
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_field pf ON pf.graph_name = p.graph_name AND pf.coordinate = p.element_coordinate
  JOIN graphitron_field_target ft ON ft.graph_name = pf.graph_name AND ft.type_name = pf.type_name AND ft.field_name = pf.field_name
  JOIN graphitron_type gt ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name
  JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
  LEFT JOIN graphitron_join_path_claim cl ON cl.graph_name = o.graph_name AND cl.element_coordinate = o.element_coordinate AND (cl.claim_kind <> 'REFERENCE_FOR' OR cl.target_type = ft.target_type_name)
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'FIELD_ARGUMENT'
   AND (gt.kind <> 'INTERFACE'
        OR EXISTS (SELECT 1 FROM graphql_directive_application da
                    WHERE da.graph_name = ft.graph_name AND da.coordinate = ft.target_type_name
                      AND da.directive_name = 'discriminate'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table pn0
                     WHERE pn0.graph_name = p.graph_name AND pn0.coordinate = p.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st0
                 WHERE st0.graph_name = o.graph_name AND st0.coordinate = o.coordinate)
