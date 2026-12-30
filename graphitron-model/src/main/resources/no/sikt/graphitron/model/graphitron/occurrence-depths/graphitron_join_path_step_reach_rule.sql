-- Why each step of an occurrence at the depth ?2 reaches what it does, every step one reason. A step
-- calling a table-valued routine reaches the set the call returns. A step riding a foreign key,
-- written or inferred, reaches as sql_referential_constraint_reach states that key does the way the
-- step rode it: forward where it leaves on the key's own columns, backward otherwise. A step riding a
-- table's primary key matched by name out of a routine's result reaches one row, and one riding a
-- primary key the element names reaches one where the columns it joins on hold a primary or unique key
-- of the table it lands on, as a key joining its own table's rows to themselves does, and several
-- otherwise. Every other step is joined by a condition alone and reaches what the condition
-- lets through, which the catalog cannot judge, whether or not one of its overloads settled into a
-- graphitron_join_path_step_method row: a condition that settles on none is its own defect, and the
-- step is no less a condition's. A condition beside a key leaves the reason the key's. A step riding
-- a key whose reach cannot be read has no reason, and the reason's NOT NULL refuses it as the
-- generator's bug. Read once the depth's steps, their columns and their methods are merged.
SELECT s.graph_name, s.coordinate, s.target_type, s.position,
       CASE
         WHEN EXISTS (SELECT 1 FROM graphitron_join_path_step_routine r
                       WHERE r.graph_name = s.graph_name AND r.coordinate = s.coordinate
                         AND r.target_type = s.target_type AND r.position = s.position)
           THEN 'ROUTINE'
         WHEN rr.to_one THEN 'KEY_ONE'
         WHEN rr.to_one IS NOT NULL THEN 'KEY_MANY'
         WHEN EXISTS (SELECT 1 FROM graphitron_join_path_step_primary_key pk
                       WHERE pk.graph_name = s.graph_name AND pk.coordinate = s.coordinate
                         AND pk.target_type = s.target_type AND pk.position = s.position)
           THEN CASE WHEN EXISTS (
                      SELECT 1 FROM sql_constraint u
                       WHERE u.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
                         AND u.source_name = s.to_source_name AND u.table_schema = s.to_schema
                         AND u.table_name = s.to_table
                         AND NOT EXISTS (
                           SELECT 1 FROM sql_constraint_column uc
                            WHERE uc.source_name = u.source_name AND uc.table_schema = u.table_schema
                              AND uc.table_name = u.table_name AND uc.constraint_name = u.constraint_name
                              AND NOT EXISTS (
                                SELECT 1 FROM graphitron_join_path_step_column sc
                                 WHERE sc.graph_name = s.graph_name AND sc.coordinate = s.coordinate
                                   AND sc.target_type = s.target_type AND sc.position = s.position
                                   AND sc.to_column = uc.column_name)))
                    THEN 'KEY_ONE' ELSE 'KEY_MANY' END
         WHEN EXISTS (SELECT 1 FROM graphitron_join_path_step_matched_key mk
                       WHERE mk.graph_name = s.graph_name AND mk.coordinate = s.coordinate
                         AND mk.target_type = s.target_type AND mk.position = s.position)
           THEN 'KEY_ONE'
         WHEN NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_key sk
                           WHERE sk.graph_name = s.graph_name AND sk.coordinate = s.coordinate
                             AND sk.target_type = s.target_type AND sk.position = s.position)
           THEN 'CONDITION'
       END AS reach_reason
  FROM graphitron_join_path_step s
  LEFT JOIN graphitron_join_path_step_key k
    ON k.graph_name = s.graph_name AND k.coordinate = s.coordinate AND k.target_type = s.target_type
   AND k.position = s.position
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                WHERE c.graph_name = k.graph_name AND c.coordinate = k.coordinate
                  AND c.target_type = k.target_type AND c.position = k.position)
  LEFT JOIN sql_referential_constraint_reach rr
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
 WHERE s.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence d
                WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.depth = ?2)
