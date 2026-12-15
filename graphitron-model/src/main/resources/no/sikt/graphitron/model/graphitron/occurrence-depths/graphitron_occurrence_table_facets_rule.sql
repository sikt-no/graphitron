-- The faceted connection producers at the root of Query or under a parent whose facets group the rows
-- of one table, read by a statement graphitron writes, stated once every depth's paths are: a SELECT
-- producer at the root of Query or under another type, whose path steps through no @routine at any position (no
-- graphitron_join_path_step_routine row, which the depth loop writes), whose element is a table-bound
-- object or interface (graphitron_tabletype) whose rows no participant is told apart from by its table
-- (graphitron_occurrence_participant recognized by TABLE). These are the root's and the batched
-- child's, each over a plain or a discriminated table; a union, an interface spanning several tables
-- and a routine-read connection draw no row. The facet defect rules of occurrence-depth-defects read
-- the set rather than spelling it.
SELECT pc.graph_name, pc.coordinate, pc.faceted
  FROM graphitron_occurrence_producer_connection pc
  JOIN graphitron_occurrence_producer p ON p.graph_name = pc.graph_name AND p.coordinate = pc.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = pc.graph_name AND o.coordinate = pc.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE pc.graph_name = ?1
   AND pc.faceted
   AND p.kind = 'SELECT'
   AND (p.start = 'CHILD'
        OR EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                      AND ro.operation = 'QUERY'))
   AND EXISTS (SELECT 1 FROM graphitron_tabletype tt
                WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = pc.graph_name AND x.coordinate = pc.coordinate
                      AND x.recognized_by = 'TABLE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                    WHERE sr.graph_name = pc.graph_name AND sr.coordinate = pc.coordinate)
