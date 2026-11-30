-- Two needs of one row input that reach where its own @condition is applied from one table the
-- field's rows are on, by different steps: in how many there are, or at some position in the table
-- a step reaches, the column pairs it joins on, the condition method or the routine it joins by.
-- The read calls the method once over one need's steps, so it would choose between two paths the
-- author wrote; refused at the row input's @condition, the detail naming the row table and two of
-- the types whose paths differ.
WITH diverging (graph_name, coordinate, table_schema, table_name, one_type, other_type) AS (
  SELECT n1.graph_name, n1.coordinate, n1.table_schema, n1.table_name, n1.target_type, n2.target_type
    FROM graphitron_occurrence_filter_condition n1
    JOIN graphitron_occurrence_filter_condition n2
      ON n2.graph_name = n1.graph_name AND n2.coordinate = n1.coordinate AND n2.bound = n1.bound
     AND n2.table_source_name = n1.table_source_name AND n2.table_schema = n1.table_schema
     AND n2.table_name = n1.table_name AND n2.target_type > n1.target_type
   WHERE n1.graph_name = ?1
     AND ((SELECT COUNT(*) FROM graphitron_join_path_step s1
            WHERE s1.graph_name = n1.graph_name AND s1.coordinate = n1.coordinate
              AND s1.target_type = n1.target_type)
          <> (SELECT COUNT(*) FROM graphitron_join_path_step s2
               WHERE s2.graph_name = n2.graph_name AND s2.coordinate = n2.coordinate
                 AND s2.target_type = n2.target_type)
       OR EXISTS (SELECT 1 FROM graphitron_join_path_step s1
                   WHERE s1.graph_name = n1.graph_name AND s1.coordinate = n1.coordinate
                     AND s1.target_type = n1.target_type
                     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s2
                                      WHERE s2.graph_name = n2.graph_name AND s2.coordinate = n2.coordinate
                                        AND s2.target_type = n2.target_type AND s2.position = s1.position
                                        AND s2.to_source_name = s1.to_source_name
                                        AND s2.to_schema = s1.to_schema AND s2.to_table = s1.to_table))
       OR EXISTS (SELECT 1 FROM graphitron_join_path_step_column k1
                   WHERE k1.graph_name = n1.graph_name AND k1.coordinate = n1.coordinate
                     AND k1.target_type = n1.target_type
                     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column k2
                                      WHERE k2.graph_name = n2.graph_name AND k2.coordinate = n2.coordinate
                                        AND k2.target_type = n2.target_type AND k2.position = k1.position
                                        AND k2.ordinal = k1.ordinal AND k2.from_column = k1.from_column
                                        AND k2.to_column = k1.to_column))
       OR EXISTS (SELECT 1 FROM graphitron_join_path_step_column k2
                   WHERE k2.graph_name = n2.graph_name AND k2.coordinate = n2.coordinate
                     AND k2.target_type = n2.target_type
                     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column k1
                                      WHERE k1.graph_name = n1.graph_name AND k1.coordinate = n1.coordinate
                                        AND k1.target_type = n1.target_type AND k1.position = k2.position
                                        AND k1.ordinal = k2.ordinal AND k1.from_column = k2.from_column
                                        AND k1.to_column = k2.to_column))
       OR EXISTS (SELECT 1 FROM graphitron_join_path_step_method m1
                   WHERE m1.graph_name = n1.graph_name AND m1.coordinate = n1.coordinate
                     AND m1.target_type = n1.target_type
                     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method m2
                                      WHERE m2.graph_name = n2.graph_name AND m2.coordinate = n2.coordinate
                                        AND m2.target_type = n2.target_type AND m2.position = m1.position
                                        AND m2.method_class_name = m1.method_class_name
                                        AND m2.method_name = m1.method_name
                                        AND m2.method_descriptor = m1.method_descriptor))
       OR EXISTS (SELECT 1 FROM graphitron_join_path_step_method m2
                   WHERE m2.graph_name = n2.graph_name AND m2.coordinate = n2.coordinate
                     AND m2.target_type = n2.target_type
                     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method m1
                                      WHERE m1.graph_name = n1.graph_name AND m1.coordinate = n1.coordinate
                                        AND m1.target_type = n1.target_type AND m1.position = m2.position
                                        AND m1.method_class_name = m2.method_class_name
                                        AND m1.method_name = m2.method_name
                                        AND m1.method_descriptor = m2.method_descriptor))
       OR EXISTS (SELECT 1 FROM graphitron_join_path_step_routine r1
                   WHERE r1.graph_name = n1.graph_name AND r1.coordinate = n1.coordinate
                     AND r1.target_type = n1.target_type
                     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine r2
                                      WHERE r2.graph_name = n2.graph_name AND r2.coordinate = n2.coordinate
                                        AND r2.target_type = n2.target_type AND r2.position = r1.position
                                        AND r2.routine_source_name = r1.routine_source_name
                                        AND r2.table_schema = r1.table_schema
                                        AND r2.routine_name = r1.routine_name))
       OR EXISTS (SELECT 1 FROM graphitron_join_path_step_routine r2
                   WHERE r2.graph_name = n2.graph_name AND r2.coordinate = n2.coordinate
                     AND r2.target_type = n2.target_type
                     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine r1
                                      WHERE r1.graph_name = n1.graph_name AND r1.coordinate = n1.coordinate
                                        AND r1.target_type = n1.target_type AND r1.position = r2.position
                                        AND r1.routine_source_name = r2.routine_source_name
                                        AND r1.table_schema = r2.table_schema
                                        AND r1.routine_name = r2.routine_name)))
)
SELECT da.graph_name,
       da.source_name,
       da.source_line,
       da.source_column,
       'FILTER_CONDITION_PATHS_DIVERGE' AS code,
       MIN(d.table_schema || '.' || d.table_name || ': ' || d.one_type || ', ' || d.other_type) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM diverging d
  JOIN graphitron_occurrence o ON o.graph_name = d.graph_name AND o.coordinate = d.coordinate
  JOIN graphitron_directive_application da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'condition' AND da.source_name IS NOT NULL
 WHERE d.graph_name = ?1
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
