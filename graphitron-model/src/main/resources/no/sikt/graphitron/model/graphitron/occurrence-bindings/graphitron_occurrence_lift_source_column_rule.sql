-- Lift source column rule: where a lift of origin SOURCE binds each value of its source key, per lift
-- and position in the key, the value read off the source key's column at that position. A lift
-- starting at its first hop binds each value at that hop's arrival, the column the hop pairs with the
-- key's column on the key's side: the arrival for a key of the target, the departure for a key of the
-- source. A lift starting at the key's own table binds each value at the key's own column there.
SELECT l.graph_name,
       l.coordinate,
       l.landing_type,
       l.origin,
       c.key_position,
       sc.to_source_name AS bound_source_name,
       sc.to_schema AS bound_schema,
       sc.to_table AS bound_table,
       sc.to_column AS bound_column,
       c.read_source_name,
       c.read_schema,
       c.read_table,
       c.read_column
  FROM graphitron_occurrence_lift l
  JOIN graphitron_occurrence_source_key k ON k.graph_name = l.graph_name AND k.coordinate = l.coordinate
  JOIN graphitron_occurrence_source_key_column c
    ON c.graph_name = k.graph_name AND c.coordinate = k.coordinate
  JOIN sql_constraint_column kc
    ON kc.source_name = k.key_source_name AND kc.table_schema = k.key_schema
   AND kc.table_name = k.key_table AND kc.constraint_name = k.key_constraint
   AND kc.position = c.key_position
  JOIN graphitron_join_path_step_column sc
    ON sc.graph_name = l.graph_name AND sc.coordinate = l.coordinate
   AND sc.target_type = l.path_target_type AND sc.position = l.start_position
   AND kc.column_name = CASE WHEN k.key_of = 'TARGET' THEN sc.to_column ELSE sc.from_column END
 WHERE l.graph_name = ?1 AND l.origin = 'SOURCE' AND l.start = 'FIRST_HOP'
UNION ALL
SELECT l.graph_name,
       l.coordinate,
       l.landing_type,
       l.origin,
       c.key_position,
       k.key_source_name,
       k.key_schema,
       k.key_table,
       kc.column_name,
       c.read_source_name,
       c.read_schema,
       c.read_table,
       c.read_column
  FROM graphitron_occurrence_lift l
  JOIN graphitron_occurrence_source_key k ON k.graph_name = l.graph_name AND k.coordinate = l.coordinate
  JOIN graphitron_occurrence_source_key_column c
    ON c.graph_name = k.graph_name AND c.coordinate = k.coordinate
  JOIN sql_constraint_column kc
    ON kc.source_name = k.key_source_name AND kc.table_schema = k.key_schema
   AND kc.table_name = k.key_table AND kc.constraint_name = k.key_constraint
   AND kc.position = c.key_position
 WHERE l.graph_name = ?1 AND l.origin = 'SOURCE' AND l.start = 'KEY_TABLE'
