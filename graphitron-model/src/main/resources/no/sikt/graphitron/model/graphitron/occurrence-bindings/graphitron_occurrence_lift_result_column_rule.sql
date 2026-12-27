-- Lift result column rule: where a lift of origin TARGET reads each value of its key off the records
-- its occurrence returned and where it binds it, per position in the key of the table the re-read
-- starts at. A re-read of a service's or a write's records reads each primary key column off the
-- records and binds it at that same column of their table. A routine write's re-read binds each
-- column its first step pairs on that step's arrival, at the position the arrival's primary key gives
-- it, and reads the routine result's column the step pairs with it.
SELECT l.graph_name, l.coordinate, l.origin, kc.position AS key_position,
       r.table_source_name AS bound_source_name, r.table_schema AS bound_schema, r.table_name AS bound_table,
       kc.column_name AS bound_column,
       r.table_source_name AS read_source_name, r.table_schema AS read_schema, r.table_name AS read_table,
       kc.column_name AS read_column
  FROM graphitron_occurrence_lift l
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = l.graph_name AND r.coordinate = l.coordinate
  JOIN sql_constraint k
    ON k.source_name = r.table_source_name AND k.table_schema = r.table_schema
   AND k.table_name = r.table_name AND k.constraint_type = 'PRIMARY KEY'
  JOIN sql_constraint_column kc
    ON kc.source_name = k.source_name AND kc.table_schema = k.table_schema
   AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
 WHERE l.graph_name = ?1 AND l.origin = 'TARGET' AND l.start = 'KEY_TABLE'
UNION ALL
SELECT l.graph_name, l.coordinate, l.origin, kc.position,
       sc.to_source_name, sc.to_schema, sc.to_table, sc.to_column,
       sc.from_source_name, sc.from_schema, sc.from_table, sc.from_column
  FROM graphitron_occurrence_lift l
  JOIN graphitron_join_path_step_column sc
    ON sc.graph_name = l.graph_name AND sc.coordinate = l.coordinate
   AND sc.target_type = l.path_target_type AND sc.position = l.start_position
  JOIN sql_constraint k
    ON k.source_name = sc.to_source_name AND k.table_schema = sc.to_schema
   AND k.table_name = sc.to_table AND k.constraint_type = 'PRIMARY KEY'
  JOIN sql_constraint_column kc
    ON kc.source_name = k.source_name AND kc.table_schema = k.table_schema
   AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
   AND kc.column_name = sc.to_column
 WHERE l.graph_name = ?1 AND l.origin = 'TARGET' AND l.start = 'FIRST_HOP'
