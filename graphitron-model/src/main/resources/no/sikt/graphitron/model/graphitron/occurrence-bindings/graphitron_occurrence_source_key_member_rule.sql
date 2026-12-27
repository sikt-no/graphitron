-- Source key member rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_source_key
-- for a child producer taking its keys through a member of its source's class. The one candidate
-- hands over the key's records, keyed on their table's primary key, by whose key the candidate
-- states. A key table with no primary key gives a row with no constraint, which
-- KEY_TABLE_WITHOUT_PRIMARY_KEY refuses at the field; no reader takes a key off it.
-- The query starts at the first hop where the hop's columns on the key's side, the arrival for the
-- target's key and the departure for the source's, are exactly that key; else at the key's own
-- table. A service starts no query, so it states no lift, its start and path NULL; nor does a
-- producer with several needs, a union or an interface over several tables, no one path reaching
-- them all.
SELECT p.graph_name,
       p.coordinate,
       'ACCESSOR' AS read,
       CASE WHEN s.delivery = 'MANY' THEN 'MANY' ELSE 'ONE' END AS arity,
       c.table_source_name AS key_source_name,
       c.table_schema AS key_schema,
       c.table_name AS key_table,
       k.constraint_name AS key_constraint,
       c.key_of,
       -- The need the query walks: the one its start hop is on, else the producer's one need.
       CASE WHEN p.kind <> 'SERVICE'
            THEN COALESCE(ck.target_type,
                          (SELECT CASE WHEN COUNT(*) = 1 THEN MIN(n.target_type) END
                             FROM graphitron_path_need n
                            WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate)) END
         AS path_target_type,
       CASE WHEN p.kind = 'SERVICE' THEN NULL
            WHEN (SELECT COUNT(*) FROM graphitron_path_need n
                  WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate) > 1 THEN NULL
            WHEN ck.position IS NULL THEN 'KEY_TABLE' ELSE 'FIRST_HOP' END
         AS start
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_source_key_candidate c
    ON c.graph_name = p.graph_name AND c.coordinate = p.coordinate
  JOIN code_read_slot s
    ON s.source_name = c.slot_source_name AND s.class_name = c.slot_class_name
   AND s.method_name = c.slot_method_name AND s.descriptor = c.slot_descriptor
  LEFT JOIN sql_constraint k
    ON k.source_name = c.table_source_name AND k.table_schema = c.table_schema
   AND k.table_name = c.table_name AND k.constraint_type = 'PRIMARY KEY'
  LEFT JOIN graphitron_join_path_step_column_key ck
    ON ck.graph_name = p.graph_name AND ck.coordinate = p.coordinate AND p.kind <> 'SERVICE'
   AND ck.side = CASE WHEN c.key_of = 'TARGET' THEN 'TO' ELSE 'FROM' END
   AND ck.key_source_name = c.table_source_name AND ck.key_schema = c.table_schema
   AND ck.key_table = c.table_name AND ck.key_constraint = k.constraint_name
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_first_hop fh
                WHERE fh.graph_name = ck.graph_name AND fh.coordinate = ck.coordinate
                  AND fh.target_type = ck.target_type AND fh.position = ck.position)
 WHERE p.graph_name = ?1 AND p.start = 'CHILD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key_candidate c2
                    WHERE c2.graph_name = c.graph_name AND c2.coordinate = c.coordinate
                      AND (c2.slot_source_name <> c.slot_source_name
                           OR c2.slot_class_name <> c.slot_class_name
                           OR c2.slot_method_name <> c.slot_method_name
                           OR c2.slot_descriptor <> c.slot_descriptor))
