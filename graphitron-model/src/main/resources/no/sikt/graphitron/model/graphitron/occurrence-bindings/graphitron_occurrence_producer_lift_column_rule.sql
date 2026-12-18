-- Lift column rule: where a COLUMNS lift's key is read and what it binds, per position in its key.
-- Where the query starts at the lift's first hop, each of the hop's column pairs: its departure read
-- off the parent's row, its arrival bound, at the position in the key the pair's key side fills, the
-- arrival for a target-origin key and the departure for a source-origin one. Where the query starts
-- at the key's own table, each key column, read off the parent and bound at that same column.
SELECT l.graph_name,
       l.coordinate,
       l.read,
       kc.position AS key_position,
       sc.from_source_name AS read_source_name,
       sc.from_schema AS read_schema,
       sc.from_table AS read_table,
       sc.from_column AS read_column,
       sc.to_source_name AS bound_source_name,
       sc.to_schema AS bound_schema,
       sc.to_table AS bound_table,
       sc.to_column AS bound_column
  FROM graphitron_occurrence_producer_lift l
  JOIN graphitron_join_path_step_column sc
    ON sc.graph_name = l.graph_name AND sc.coordinate = l.coordinate
   AND sc.target_type = l.path_target_type AND sc.position = l.start_position
  JOIN sql_constraint_column kc
    ON kc.source_name = l.key_source_name AND kc.table_schema = l.key_schema
   AND kc.table_name = l.key_table AND kc.constraint_name = l.key_constraint
   AND kc.column_name = CASE WHEN l.origin = 'TARGET' THEN sc.to_column ELSE sc.from_column END
 WHERE l.graph_name = ?1 AND l.read = 'COLUMNS'
UNION ALL
SELECT l.graph_name,
       l.coordinate,
       l.read,
       kc.position AS key_position,
       l.key_source_name, l.key_schema, l.key_table, kc.column_name,
       l.key_source_name, l.key_schema, l.key_table, kc.column_name
  FROM graphitron_occurrence_producer_lift l
  JOIN sql_constraint_column kc
    ON kc.source_name = l.key_source_name AND kc.table_schema = l.key_schema
   AND kc.table_name = l.key_table AND kc.constraint_name = l.key_constraint
 WHERE l.graph_name = ?1 AND l.read = 'COLUMNS' AND l.start_position IS NULL
