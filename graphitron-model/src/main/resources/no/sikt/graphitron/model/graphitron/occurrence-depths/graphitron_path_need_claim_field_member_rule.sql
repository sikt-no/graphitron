-- The fieldMember rule's claims on the occurrences at the depth ?3, carrying its priority ?2: a field
-- whose target is an interface or a union needs each member with a table, starting on its source
-- table and landing on the member's. An interface with a table carrying @discriminate is
-- fieldTableBound's, landing once on its own table.
SELECT DISTINCT o.graph_name, o.coordinate, pm.member_type_name AS target_type, 'fieldMember' AS rule,
       st.table_source_name AS start_source_name, st.table_schema AS start_schema,
       st.table_name AS start_table,
       mt.table_source_name AS landing_source_name, mt.table_schema AS landing_schema,
       mt.table_name AS landing_table,
       CAST(?2 AS INTEGER) AS priority
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_source_table st ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type gt ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name
   AND gt.kind IN ('INTERFACE', 'UNION')
  JOIN graphitron_type_member pm ON pm.graph_name = ft.graph_name AND pm.container_name = ft.target_type_name
  JOIN graphitron_tabletype mt ON mt.graph_name = pm.graph_name AND mt.type_name = pm.member_type_name
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type dt
                      JOIN graphql_directive_application da
                        ON da.graph_name = dt.graph_name AND da.coordinate = dt.type_name
                       AND da.directive_name = 'discriminate'
                    WHERE dt.graph_name = ft.graph_name AND dt.type_name = ft.target_type_name)
