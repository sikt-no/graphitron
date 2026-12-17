-- The fieldTableBound rule's claims on the occurrences at the depth ?3, carrying its priority ?2: a
-- field whose target has a table of its own and is no interface, or is an interface carrying
-- @discriminate, needs its target, starting on its source table and landing on the target's: a
-- discriminated interface's page is read off its own table, the base, whether its participants sit on
-- the base or on tables of their own.
SELECT DISTINCT o.graph_name, o.coordinate, ft.target_type_name AS target_type, 'fieldTableBound' AS rule,
       st.table_source_name AS start_source_name, st.table_schema AS start_schema,
       st.table_name AS start_table,
       tt.table_source_name AS landing_source_name, tt.table_schema AS landing_schema,
       tt.table_name AS landing_table,
       CAST(?2 AS INTEGER) AS priority
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_source_table st ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type gt ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name
  JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'FIELD'
   AND (gt.kind <> 'INTERFACE'
        OR EXISTS (SELECT 1 FROM graphql_directive_application da
                    WHERE da.graph_name = ft.graph_name AND da.coordinate = ft.target_type_name
                      AND da.directive_name = 'discriminate'))
