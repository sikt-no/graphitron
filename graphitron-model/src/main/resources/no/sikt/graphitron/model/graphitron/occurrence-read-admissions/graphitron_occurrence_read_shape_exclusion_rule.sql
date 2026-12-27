-- Why the store does not load a child read it decides on, by what the keyed page cannot read yet: a
-- condition taking the batch's keys by a key other than the parent table's primary key, a path ending
-- in a routine's rows, or no key read off the parent's value. Each row a reason that holds; the reads are the
-- stored graphitron_occurrence_read rows, written first.
-- CONDITION: a condition method taking the batch's keys by another key than the parent table's
-- primary key, the one the page holds them by.
SELECT r.graph_name, r.coordinate, 'CONDITION' AS exclusion
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  LEFT JOIN graphitron_occurrence_producer_lift kr
    ON kr.graph_name = p.graph_name AND kr.coordinate = p.coordinate
 WHERE r.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_condition_signature cs
                WHERE cs.graph_name = p.graph_name AND cs.coordinate = p.coordinate
                  AND cs.takes_parent_keys)
   AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                    WHERE pk.source_name = kr.key_source_name AND pk.table_schema = kr.key_schema
                      AND pk.table_name = kr.key_table AND pk.constraint_name = kr.key_constraint)
UNION ALL
-- ROUTINE_STEP: a path stepping through a table-valued routine whose rows the read answers as they
-- are, a type bound to no table, which the page selects no projection of. A path stepping on from the
-- routine to a table is joined like any other.
SELECT r.graph_name, r.coordinate, 'ROUTINE_STEP'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence o ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE r.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
                    WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name)
UNION ALL
-- KEY: no key read off the parent's value, off its columns or through a member, as the lift stores them.
SELECT r.graph_name, r.coordinate, 'KEY'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift_column lc
                    WHERE lc.graph_name = p.graph_name AND lc.coordinate = p.coordinate)
