-- Column key rule: the rows the occurrence-depths stage writes into graphitron_join_path_step_column_key.
-- The primary or unique key whose columns are exactly a column step's columns on one of the two tables
-- it joins, for each step this reading took for an occurrence at the depth ?3: the target's where the
-- step's columns there are a key, else the source's; of a primary and a unique key on the same
-- columns the primary key, and of two unique keys the one first by name.
WITH candidate AS (
  SELECT s.graph_name, s.coordinate, s.target_type, s.position,
         k.source_name AS key_source_name, k.table_schema AS key_schema, k.table_name AS key_table,
         k.constraint_name AS key_constraint,
         CASE WHEN k.source_name = s.to_source_name AND k.table_schema = s.to_schema
                   AND k.table_name = s.to_table THEN 0 ELSE 1 END AS key_side,
         CASE WHEN k.constraint_type = 'PRIMARY KEY' THEN 0 ELSE 1 END AS key_rank
    FROM graphitron_join_path_step s
    JOIN graphitron_occurrence d
      ON d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.depth = ?3
    JOIN sql_constraint k
      ON k.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
     AND ((k.source_name = s.to_source_name AND k.table_schema = s.to_schema AND k.table_name = s.to_table)
          OR (k.source_name = s.from_source_name AND k.table_schema = s.from_schema
              AND k.table_name = s.from_table))
   WHERE s.graph_name = ?1 AND s.touched_at = ?2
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
)
SELECT c.graph_name, c.coordinate, c.target_type, c.position,
       c.key_source_name, c.key_schema, c.key_table, c.key_constraint,
       CAST(?2 AS TIMESTAMP) AS touched_at,
       c.key_source_name AS key_source_ref, c.key_schema AS key_schema_ref, c.key_table AS key_table_ref,
       c.key_constraint AS key_constraint_ref
  FROM candidate c
 WHERE NOT EXISTS (SELECT 1 FROM candidate b
                    WHERE b.graph_name = c.graph_name AND b.coordinate = c.coordinate
                      AND b.target_type = c.target_type AND b.position = c.position
                      AND (b.key_side < c.key_side
                           OR (b.key_side = c.key_side AND b.key_rank < c.key_rank)
                           OR (b.key_side = c.key_side AND b.key_rank = c.key_rank AND b.key_constraint < c.key_constraint)))
