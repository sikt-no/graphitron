-- Source key column rule: where a source key's value is read, per position in its key, whichever way
-- its values are read, one row per source key and position whatever lifts start from it. A key of the
-- target read off the parent's row or record, COLUMNS, whose lift starts at its first hop, is read off
-- that hop's departure, the column the hop pairs with the key's column on its arrival: the source
-- holds the foreign key. Every other is read off the key's own column: off the parent's row or record
-- for a key of the source, which a lift starting at the hop's departure binds as it is; off each
-- record a member returns for an ACCESSOR source key, those records being the key's table's; and for
-- a call's source key, which starts no lift.
SELECT k.graph_name,
       k.coordinate,
       k.read,
       kc.position AS key_position,
       sc.from_source_name AS read_source_name,
       sc.from_schema AS read_schema,
       sc.from_table AS read_table,
       sc.from_column AS read_column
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
   AND kc.column_name = sc.to_column
 WHERE k.graph_name = ?1 AND k.read = 'COLUMNS' AND k.key_of = 'TARGET'
UNION ALL
SELECT k.graph_name,
       k.coordinate,
       k.read,
       kc.position AS key_position,
       k.key_source_name, k.key_schema, k.key_table, kc.column_name
  FROM graphitron_occurrence_source_key k
  JOIN sql_constraint_column kc
    ON kc.source_name = k.key_source_name AND kc.table_schema = k.key_schema
   AND kc.table_name = k.key_table AND kc.constraint_name = k.key_constraint
 WHERE k.graph_name = ?1
   AND NOT (k.read = 'COLUMNS' AND k.key_of = 'TARGET'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_lift l
                         WHERE l.graph_name = k.graph_name AND l.coordinate = k.coordinate
                           AND l.origin = 'SOURCE' AND l.start = 'FIRST_HOP'))
