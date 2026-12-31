-- Lift source rule: the lifts of origin SOURCE, the queries a child producer starts from its source
-- key as graphitron_occurrence_source_key states it, one per need the producer walks, landing as that
-- need's type, so a union or an interface over participants on tables of their own lifts once per
-- participant's need, every lift from the one source key. A producer with no need lifts once, walking
-- none and landing as its field's type. A service hands its source key to its call and starts no
-- query, so it lifts nothing here; the re-read of what a call or a write returned is
-- graphitron_occurrence_lift_result_rule's.
--
-- Where a lift starts is one decision, made per need: at the need's first hop where that hop's
-- columns on the key's side, the arrival for a key of the target and the departure for a key of the
-- source, are exactly the source key, so the key's own table adds nothing; else at the key's own
-- table, every step of the path a hop after it. Decided by the columns, never the constraint's name,
-- so a hop from a table to itself is read the right way round. Off records handed over, a key of the
-- source read off their columns starts at its own table whatever the hop: the handed rows are found
-- by their key first, so a handed key whose row is gone misses as a row the path reaches nothing from
-- does. So does a key of the source a member of an object hands over, its records handed too.
SELECT k.graph_name,
       k.coordinate,
       COALESCE(n.target_type, ft.target_type_name) AS landing_type,
       'SOURCE' AS origin,
       n.target_type IS NOT NULL AS walks_path,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_first_hop fh
                           JOIN graphitron_join_path_step_column_key ck
                             ON ck.graph_name = fh.graph_name AND ck.coordinate = fh.coordinate
                            AND ck.target_type = fh.target_type AND ck.position = fh.position
                          WHERE fh.graph_name = n.graph_name AND fh.coordinate = n.coordinate
                            AND fh.target_type = n.target_type
                            AND ck.side = CASE WHEN k.key_of = 'TARGET' THEN 'TO' ELSE 'FROM' END
                            AND ck.key_source_name = k.key_source_name AND ck.key_schema = k.key_schema
                            AND ck.key_table = k.key_table AND ck.key_constraint = k.key_constraint)
                 AND NOT (k.read = 'ACCESSOR' AND k.key_of = 'SOURCE')
                 AND NOT (k.read = 'COLUMNS' AND k.key_of = 'SOURCE'
                          AND (EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                                        WHERE st.graph_name = k.graph_name AND st.coordinate = k.coordinate
                                          AND st.basis = 'HANDED')
                               OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                                           WHERE pp.graph_name = o.graph_name
                                             AND pp.coordinate = o.parent_coordinate
                                             AND pp.kind = 'ROUTINE')))
            THEN 'FIRST_HOP' ELSE 'KEY_TABLE' END AS start
  FROM graphitron_occurrence_source_key k
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = k.graph_name AND p.coordinate = k.coordinate AND p.kind <> 'SERVICE'
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.coordinate = k.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  LEFT JOIN graphitron_path_need n ON n.graph_name = k.graph_name AND n.coordinate = k.coordinate
  JOIN graphitron_type lt
    ON lt.graph_name = k.graph_name AND lt.type_name = COALESCE(n.target_type, ft.target_type_name)
 WHERE k.graph_name = ?1
