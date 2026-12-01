-- Whether each step this reading took for an occurrence at the depth ?3, joining by columns, reaches
-- one row of the table it arrives at. A step riding a foreign key, written or inferred, reaches as
-- sql_referential_constraint_reach states that key does the way the step rode it: forward where it
-- leaves on the key's own columns, backward otherwise. A step joining a table-valued function's
-- result to a table by name-matched columns rides no key: it reaches one row where it arrives at the
-- table, the matched columns being that table's whole primary key, and not where it arrives at the
-- function's result. That arm goes with sql_name_matched_key_column.
SELECT k.graph_name, k.coordinate, k.target_type, k.position, rr.to_one,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT graph_name, coordinate, target_type, position, constraint_source_name, constraint_schema,
               constraint_table, constraint_name
          FROM graphitron_join_path_step_key
         WHERE graph_name = ?1
        UNION ALL
        SELECT graph_name, coordinate, target_type, position, constraint_source_name, constraint_schema,
               constraint_table, constraint_name
          FROM graphitron_join_path_step_inferred_key
         WHERE graph_name = ?1) k
  JOIN graphitron_join_path_step s
    ON s.graph_name = k.graph_name AND s.coordinate = k.coordinate AND s.target_type = k.target_type
   AND s.position = k.position AND s.touched_at = ?2
  JOIN sql_referential_constraint_reach rr
    ON rr.source_name = k.constraint_source_name AND rr.table_schema = k.constraint_schema
   AND rr.table_name = k.constraint_table AND rr.constraint_name = k.constraint_name
   AND rr.direction = CASE WHEN EXISTS (
         SELECT 1 FROM graphitron_join_path_step_column c
           JOIN sql_constraint_column fc
             ON fc.source_name = k.constraint_source_name AND fc.table_schema = k.constraint_schema
            AND fc.table_name = k.constraint_table AND fc.constraint_name = k.constraint_name
            AND fc.column_name = c.from_column
          WHERE c.graph_name = k.graph_name AND c.coordinate = k.coordinate
            AND c.target_type = k.target_type AND c.position = k.position
            AND c.from_source_name = k.constraint_source_name AND c.from_schema = k.constraint_schema
            AND c.from_table = k.constraint_table)
       THEN 'FORWARD' ELSE 'BACKWARD' END
 WHERE k.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                WHERE c.graph_name = k.graph_name AND c.coordinate = k.coordinate
                  AND c.target_type = k.target_type AND c.position = k.position)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence d
                WHERE d.graph_name = k.graph_name AND d.coordinate = k.coordinate AND d.depth = ?3)
UNION ALL
SELECT c.graph_name, c.coordinate, c.target_type, c.position,
       EXISTS (SELECT 1 FROM sql_name_matched_key_column nm
                WHERE nm.source_name = c.from_source_name AND nm.table_schema = c.from_schema
                  AND nm.table_name = c.from_table AND nm.to_source_name = c.to_source_name
                  AND nm.to_schema = c.to_schema AND nm.to_table = c.to_table),
       CAST(?2 AS TIMESTAMP)
  FROM (SELECT DISTINCT graph_name, coordinate, target_type, position, from_source_name, from_schema,
               from_table, to_source_name, to_schema, to_table
          FROM graphitron_join_path_step_column
         WHERE graph_name = ?1) c
  JOIN graphitron_join_path_step s
    ON s.graph_name = c.graph_name AND s.coordinate = c.coordinate AND s.target_type = c.target_type
   AND s.position = c.position AND s.touched_at = ?2
 WHERE c.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_key k
                    WHERE k.graph_name = c.graph_name AND k.coordinate = c.coordinate
                      AND k.target_type = c.target_type AND k.position = c.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_inferred_key k
                    WHERE k.graph_name = c.graph_name AND k.coordinate = c.coordinate
                      AND k.target_type = c.target_type AND k.position = c.position)
   AND EXISTS (SELECT 1 FROM sql_name_matched_key_column nm
                WHERE (nm.source_name = c.from_source_name AND nm.table_schema = c.from_schema
                       AND nm.table_name = c.from_table AND nm.to_source_name = c.to_source_name
                       AND nm.to_schema = c.to_schema AND nm.to_table = c.to_table)
                   OR (nm.source_name = c.to_source_name AND nm.table_schema = c.to_schema
                       AND nm.table_name = c.to_table AND nm.to_source_name = c.from_source_name
                       AND nm.to_schema = c.from_schema AND nm.to_table = c.from_table))
   AND EXISTS (SELECT 1 FROM graphitron_occurrence d
                WHERE d.graph_name = c.graph_name AND d.coordinate = c.coordinate AND d.depth = ?3)
