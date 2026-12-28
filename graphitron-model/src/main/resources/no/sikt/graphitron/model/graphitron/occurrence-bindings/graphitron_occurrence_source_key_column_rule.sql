-- Source key column rule: where a source key's value is read, per position in its key, whichever way
-- its values are read, and, for each lift the occurrence starts from it, the type the lift lands as
-- and where it binds that value: a row per lift and position, the read column the same on every
-- lift's row, since the lifts of one occurrence start from its one source key. Where the lift starts at its first hop, each of the hop's column pairs: its arrival bound,
-- at the position in the key the pair's key side fills, the arrival for a key of the target and the
-- departure for a key of the source; read off the parent's row or record, its departure, for a
-- COLUMNS source key, and off each record a member returns, the pair's key side, for an ACCESSOR
-- source key, those records being the key's table's. Where the lift starts at the key's own table,
-- or there is no lift, a call's source key, each key column, read and bound at that same column, a
-- call binding nothing.
SELECT k.graph_name,
       k.coordinate,
       k.read,
       kc.position AS key_position,
       CASE WHEN k.read = 'ACCESSOR' AND k.key_of = 'TARGET' THEN sc.to_source_name ELSE sc.from_source_name END
         AS read_source_name,
       CASE WHEN k.read = 'ACCESSOR' AND k.key_of = 'TARGET' THEN sc.to_schema ELSE sc.from_schema END
         AS read_schema,
       CASE WHEN k.read = 'ACCESSOR' AND k.key_of = 'TARGET' THEN sc.to_table ELSE sc.from_table END
         AS read_table,
       CASE WHEN k.read = 'ACCESSOR' AND k.key_of = 'TARGET' THEN sc.to_column ELSE sc.from_column END
         AS read_column,
       l.landing_type,
       sc.to_source_name AS bound_source_name,
       sc.to_schema AS bound_schema,
       sc.to_table AS bound_table,
       sc.to_column AS bound_column
  FROM graphitron_occurrence_source_key k
  JOIN graphitron_occurrence_lift l
    ON l.graph_name = k.graph_name AND l.coordinate = k.coordinate AND l.origin = 'SOURCE'
   AND l.start = 'FIRST_HOP'
  JOIN graphitron_join_path_step_column sc
    ON sc.graph_name = l.graph_name AND sc.coordinate = l.coordinate
   AND sc.target_type = l.path_target_type AND sc.position = l.start_position
  JOIN sql_constraint_column kc
    ON kc.source_name = k.key_source_name AND kc.table_schema = k.key_schema
   AND kc.table_name = k.key_table AND kc.constraint_name = k.key_constraint
   AND kc.column_name = CASE WHEN k.key_of = 'TARGET' THEN sc.to_column ELSE sc.from_column END
 WHERE k.graph_name = ?1
UNION ALL
SELECT k.graph_name,
       k.coordinate,
       k.read,
       kc.position AS key_position,
       k.key_source_name, k.key_schema, k.key_table, kc.column_name,
       l.landing_type,
       CASE WHEN l.coordinate IS NOT NULL THEN k.key_source_name END,
       CASE WHEN l.coordinate IS NOT NULL THEN k.key_schema END,
       CASE WHEN l.coordinate IS NOT NULL THEN k.key_table END,
       CASE WHEN l.coordinate IS NOT NULL THEN kc.column_name END
  FROM graphitron_occurrence_source_key k
  JOIN sql_constraint_column kc
    ON kc.source_name = k.key_source_name AND kc.table_schema = k.key_schema
   AND kc.table_name = k.key_table AND kc.constraint_name = k.key_constraint
  LEFT JOIN graphitron_occurrence_lift l
    ON l.graph_name = k.graph_name AND l.coordinate = k.coordinate AND l.origin = 'SOURCE'
 WHERE k.graph_name = ?1 AND (l.coordinate IS NULL OR l.start = 'KEY_TABLE')
