-- @asConnection on a field that must be given the ids of the very rows it returns: a @nodeId argument, or
-- an input field of one, of a node over the field's own table, which no call may leave out. The ids bound
-- the rows, so the pages are of the input alone. At the field, once however many such ids it takes,
-- naming the first by coordinate. An id that reaches the table through a path is of another row, one a
-- call may leave out (graphitron_occurrence_optional) pages the whole table where it does, and one under
-- an override (graphitron_occurrence_overridden) bounds what the author's condition says.
SELECT el.graph_name,
       'asconnection-same-table-pk-in' AS lint_rule,
       el.source_name,
       el.source_line,
       el.source_column,
       el.source_name || ':' || el.source_line || ':' || el.source_column AS place,
       'field ''' || f.field_name || ''': @nodeId(typeName: ''' || n.node_type_name || ''') on ''' || n.name
         || ''' (required) resolves to ''' || n.table_name
         || ''', the field''s own backing table. A required same-table @nodeId leaf bounds the result to'
         || ' the input id list, so every page of @asConnection would equal the input set. The connection'
         || ' still ships (WHERE pk IN ...) but adds no value over a plain list. To silence this warning,'
         || ' make ''' || n.name || ''' nullable (the filter is applied when ids are supplied, omitted'
         || ' otherwise), drop @asConnection from ''' || f.field_name
         || ''', or use a filter argument that resolves to a different table via FK.' AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       CAST(NULL AS INT) AS start_line,
       CAST(NULL AS INT) AS start_column,
       CAST(NULL AS INT) AS end_line,
       CAST(NULL AS INT) AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM graphql_directive_application da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN (SELECT io.graph_name, fo.element_coordinate, io.name, nt.node_type_name, nt.table_source_name,
               nt.table_schema, nt.table_name,
               ROW_NUMBER() OVER (PARTITION BY io.graph_name, fo.element_coordinate, nt.table_source_name,
                                               nt.table_schema, nt.table_name
                                      ORDER BY io.depth, io.coordinate, nt.node_type_name) AS nth
          FROM graphitron_occurrence_node_id_type_over_table nt
          JOIN graphitron_occurrence io
            ON io.graph_name = nt.graph_name AND io.coordinate = nt.coordinate AND io.kind <> 'FIELD'
          JOIN graphitron_occurrence fo ON fo.graph_name = io.graph_name AND fo.coordinate = io.field_coordinate
         WHERE nt.graph_name = ?1
           AND EXISTS (SELECT 1 FROM graphitron_path p
                        WHERE p.graph_name = io.graph_name AND p.coordinate = io.coordinate
                          AND p.origin = 'EMPTY')
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_optional op
                            WHERE op.graph_name = io.graph_name AND op.coordinate = io.coordinate)
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                            WHERE ov.graph_name = io.graph_name AND ov.coordinate = io.coordinate)) n
    ON n.graph_name = f.graph_name AND n.element_coordinate = f.coordinate AND n.nth = 1
   AND n.table_source_name = tt.table_source_name AND n.table_schema = tt.table_schema
   AND n.table_name = tt.table_name
 WHERE da.graph_name = ?1 AND da.directive_name = 'asConnection'
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = el.graph_name AND i.source_name = el.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                      AND x.source_line = el.source_line AND x.source_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = el.graph_name AND r.rule_id = 'asconnection-same-table-pk-in')
