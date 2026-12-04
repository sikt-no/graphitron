-- Column key rule: the rows the occurrence-depths stage writes into graphitron_join_path_step_column_key.
-- For each step of an occurrence at the depth ?2 that joins on columns, and each of its two sides, the
-- primary or unique key of that side's table whose columns are exactly the step's columns on that side;
-- of a primary and a unique key on the same columns the primary key, and of two unique keys the one
-- first by name. The side is named by sd and its columns read through it, never decided by comparing
-- the key's table with the step's, so a step from a table to itself states both of its sides. The
-- outer block reads a candidate, the two NOT EXISTS hold its columns equal to the step's on that side,
-- and the last NOT EXISTS a better key of the same table with the same columns.
SELECT s.graph_name, s.coordinate, s.target_type, s.position, sd.side,
       k.source_name AS key_source_name, k.table_schema AS key_schema, k.table_name AS key_table,
       k.constraint_name AS key_constraint,
       k.source_name AS key_source_ref, k.table_schema AS key_schema_ref, k.table_name AS key_table_ref,
       k.constraint_name AS key_constraint_ref
  FROM graphitron_join_path_step s
  JOIN graphitron_occurrence d
    ON d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.depth = ?2
 CROSS JOIN (VALUES ('FROM'), ('TO')) AS sd (side)
  JOIN sql_constraint k
    ON k.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
   AND k.source_name = CASE WHEN sd.side = 'TO' THEN s.to_source_name ELSE s.from_source_name END
   AND k.table_schema = CASE WHEN sd.side = 'TO' THEN s.to_schema ELSE s.from_schema END
   AND k.table_name = CASE WHEN sd.side = 'TO' THEN s.to_table ELSE s.from_table END
 WHERE s.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                WHERE sc.graph_name = s.graph_name AND sc.coordinate = s.coordinate
                  AND sc.target_type = s.target_type AND sc.position = s.position)
   -- Every column of the key is one the step joins on, on this side.
   AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                    WHERE kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                      AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                                       WHERE sc.graph_name = s.graph_name AND sc.coordinate = s.coordinate
                                         AND sc.target_type = s.target_type AND sc.position = s.position
                                         AND kc.column_name = CASE WHEN sd.side = 'TO'
                                                                   THEN sc.to_column ELSE sc.from_column END))
   -- And every column the step joins on, on this side, is one of the key's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                    WHERE sc.graph_name = s.graph_name AND sc.coordinate = s.coordinate
                      AND sc.target_type = s.target_type AND sc.position = s.position
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                       WHERE kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                                         AND kc.table_name = k.table_name
                                         AND kc.constraint_name = k.constraint_name
                                         AND kc.column_name = CASE WHEN sd.side = 'TO'
                                                                   THEN sc.to_column ELSE sc.from_column END))
   -- No other key of the same table has the same columns and comes first: a primary key where this
   -- one is unique, or first by name.
   AND NOT EXISTS (SELECT 1 FROM sql_constraint bk
                    WHERE bk.source_name = k.source_name AND bk.table_schema = k.table_schema
                      AND bk.table_name = k.table_name AND bk.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
                      AND (CASE WHEN bk.constraint_type = 'PRIMARY KEY' THEN 0 ELSE 1 END, bk.constraint_name)
                          < (CASE WHEN k.constraint_type = 'PRIMARY KEY' THEN 0 ELSE 1 END, k.constraint_name)
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column bc
                                       WHERE bc.source_name = bk.source_name AND bc.table_schema = bk.table_schema
                                         AND bc.table_name = bk.table_name
                                         AND bc.constraint_name = bk.constraint_name
                                         AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                                          WHERE kc.source_name = k.source_name
                                                            AND kc.table_schema = k.table_schema
                                                            AND kc.table_name = k.table_name
                                                            AND kc.constraint_name = k.constraint_name
                                                            AND kc.column_name = bc.column_name))
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                       WHERE kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                                         AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
                                         AND NOT EXISTS (SELECT 1 FROM sql_constraint_column bc
                                                          WHERE bc.source_name = bk.source_name
                                                            AND bc.table_schema = bk.table_schema
                                                            AND bc.table_name = bk.table_name
                                                            AND bc.constraint_name = bk.constraint_name
                                                            AND bc.column_name = kc.column_name)))
