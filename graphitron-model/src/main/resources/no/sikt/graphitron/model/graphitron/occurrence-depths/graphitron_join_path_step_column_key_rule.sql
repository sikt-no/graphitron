-- Column key rule: the rows the occurrence-depths stage writes into graphitron_join_path_step_column_key.
-- The primary or unique key whose columns are exactly a column step's columns on one of the two tables
-- it joins, for each step of an occurrence at the depth ?2: the target's where the step's columns
-- there are a key, else the source's; of a primary and a unique key on the same columns the primary
-- key, and of two unique keys the one first by name. A candidate is a step, its occurrence and a key
-- of one of its tables whose columns are the step's there; the outer block reads one, and the NOT
-- EXISTS a better candidate for the same step.
SELECT s.graph_name, s.coordinate, s.target_type, s.position,
       k.source_name AS key_source_name, k.table_schema AS key_schema, k.table_name AS key_table,
       k.constraint_name AS key_constraint,
       k.source_name AS key_source_ref, k.table_schema AS key_schema_ref, k.table_name AS key_table_ref,
       k.constraint_name AS key_constraint_ref
  FROM graphitron_join_path_step s
  JOIN graphitron_occurrence d
    ON d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.depth = ?2
  JOIN sql_constraint k
    ON k.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
   AND ((k.source_name = s.to_source_name AND k.table_schema = s.to_schema AND k.table_name = s.to_table)
        OR (k.source_name = s.from_source_name AND k.table_schema = s.from_schema
            AND k.table_name = s.from_table))
 WHERE s.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                WHERE sc.graph_name = s.graph_name AND sc.coordinate = s.coordinate
                  AND sc.target_type = s.target_type AND sc.position = s.position)
   -- Every column of the key is one the step joins on, on the key's side.
   AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                    WHERE kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                      AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                                       WHERE sc.graph_name = s.graph_name AND sc.coordinate = s.coordinate
                                         AND sc.target_type = s.target_type AND sc.position = s.position
                                         AND kc.column_name = CASE WHEN k.table_name = s.to_table
                                                                     AND k.table_schema = s.to_schema
                                                                   THEN sc.to_column ELSE sc.from_column END))
   -- And every column the step joins on, on the key's side, is one of the key's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                    WHERE sc.graph_name = s.graph_name AND sc.coordinate = s.coordinate
                      AND sc.target_type = s.target_type AND sc.position = s.position
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                       WHERE kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                                         AND kc.table_name = k.table_name
                                         AND kc.constraint_name = k.constraint_name
                                         AND kc.column_name = CASE WHEN k.table_name = s.to_table
                                                                     AND k.table_schema = s.to_schema
                                                                   THEN sc.to_column ELSE sc.from_column END))
   -- No candidate for the same step is better: on the target's side where this one is on the
   -- source's, a primary key where this one is unique, or first by name.
   AND NOT EXISTS (SELECT 1
                     FROM graphitron_join_path_step bs
                     JOIN graphitron_occurrence bd
                       ON bd.graph_name = bs.graph_name AND bd.coordinate = bs.coordinate AND bd.depth = ?2
                     JOIN sql_constraint bk
                       ON bk.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
                      AND ((bk.source_name = bs.to_source_name AND bk.table_schema = bs.to_schema
                            AND bk.table_name = bs.to_table)
                           OR (bk.source_name = bs.from_source_name AND bk.table_schema = bs.from_schema
                               AND bk.table_name = bs.from_table))
                    WHERE bs.graph_name = s.graph_name AND bs.coordinate = s.coordinate
                      AND bs.target_type = s.target_type AND bs.position = s.position
                      AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                                   WHERE sc.graph_name = bs.graph_name AND sc.coordinate = bs.coordinate
                                     AND sc.target_type = bs.target_type AND sc.position = bs.position)
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                       WHERE kc.source_name = bk.source_name AND kc.table_schema = bk.table_schema
                                         AND kc.table_name = bk.table_name
                                         AND kc.constraint_name = bk.constraint_name
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                                                          WHERE sc.graph_name = bs.graph_name
                                                            AND sc.coordinate = bs.coordinate
                                                            AND sc.target_type = bs.target_type
                                                            AND sc.position = bs.position
                                                            AND kc.column_name = CASE WHEN bk.table_name = bs.to_table
                                                                                        AND bk.table_schema = bs.to_schema
                                                                                      THEN sc.to_column ELSE sc.from_column END))
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                                       WHERE sc.graph_name = bs.graph_name AND sc.coordinate = bs.coordinate
                                         AND sc.target_type = bs.target_type AND sc.position = bs.position
                                         AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                                          WHERE kc.source_name = bk.source_name
                                                            AND kc.table_schema = bk.table_schema
                                                            AND kc.table_name = bk.table_name
                                                            AND kc.constraint_name = bk.constraint_name
                                                            AND kc.column_name = CASE WHEN bk.table_name = bs.to_table
                                                                                        AND bk.table_schema = bs.to_schema
                                                                                      THEN sc.to_column ELSE sc.from_column END))
                      AND (CASE WHEN bk.source_name = bs.to_source_name AND bk.table_schema = bs.to_schema
                                     AND bk.table_name = bs.to_table THEN 0 ELSE 1 END,
                           CASE WHEN bk.constraint_type = 'PRIMARY KEY' THEN 0 ELSE 1 END,
                           bk.constraint_name)
                          < (CASE WHEN k.source_name = s.to_source_name AND k.table_schema = s.to_schema
                                       AND k.table_name = s.to_table THEN 0 ELSE 1 END,
                             CASE WHEN k.constraint_type = 'PRIMARY KEY' THEN 0 ELSE 1 END,
                             k.constraint_name))
