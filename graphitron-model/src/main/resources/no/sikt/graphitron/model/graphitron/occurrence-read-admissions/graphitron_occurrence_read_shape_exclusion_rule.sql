-- Why the store does not load a child read it decides on, by what the keyed page cannot read yet: facets,
-- an @orderBy argument, a condition taking the batch's keys by a key other than the parent table's
-- primary key, a path through a routine, or no key read off the parent's columns. Each row a reason that
-- holds; the reads are the stored graphitron_occurrence_read rows, written first.
-- FACETED: a connection filling facets, not yet counted per parent.
SELECT r.graph_name, r.coordinate, 'FACETED' AS exclusion
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence_producer_connection cn
    ON cn.graph_name = p.graph_name AND cn.coordinate = p.coordinate AND cn.faceted
 WHERE r.graph_name = ?1
UNION ALL
-- ORDER_BY: a connection the client orders through an @orderBy argument.
SELECT r.graph_name, r.coordinate, 'ORDER_BY'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
 WHERE r.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_choice ch
                WHERE ch.graph_name = p.graph_name AND ch.coordinate = p.coordinate
                  AND ch.kind = 'ENUM_VALUE')
UNION ALL
-- CONDITION: a condition method taking the batch's keys by another key than the parent table's
-- primary key, the one the page holds them by.
SELECT r.graph_name, r.coordinate, 'CONDITION'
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
-- ROUTINE_STEP: a path stepping through a table-valued routine, whose rows the page does not join to.
SELECT r.graph_name, r.coordinate, 'ROUTINE_STEP'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
 WHERE r.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate)
UNION ALL
-- KEY: no key read off the parent's columns, as the lift stores them.
SELECT r.graph_name, r.coordinate, 'KEY'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift_column lc
                    WHERE lc.graph_name = p.graph_name AND lc.coordinate = p.coordinate)
