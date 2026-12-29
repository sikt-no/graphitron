-- Why the store does not load a read it decides on, by what the read is: a read by lookup keys or a
-- routine's rows, wherever they are read; under an object, participants each on a table of their own,
-- one nullable record off a row graphitron selected, or a @pivot's row. Each row a reason that holds, a read under two excluded twice; the
-- reads are the stored graphitron_occurrence_read rows, written first.
-- LOOKUP: a read by lookup keys, or a lookup taking no keys off its parent's value.
SELECT r.graph_name, r.coordinate, 'LOOKUP' AS exclusion
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate
 WHERE r.graph_name = ?1
   AND (p.kind = 'LOOKUP'
          AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key kr
                           WHERE kr.graph_name = p.graph_name AND kr.coordinate = p.coordinate)
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                    WHERE lk.graph_name = p.graph_name AND lk.coordinate = p.coordinate))
UNION ALL
-- ROUTINE: a routine's rows, deferred as a polymorphic return.
SELECT r.graph_name, r.coordinate, 'ROUTINE'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate
 WHERE r.graph_name = ?1 AND p.kind NOT IN ('SELECT', 'LOOKUP')
UNION ALL
-- TABLE_PARTICIPANTS: participants each on a table of their own, which no page reads off one table.
SELECT r.graph_name, r.coordinate, 'TABLE_PARTICIPANTS'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
 WHERE r.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                      AND x.recognized_by = 'DISCRIMINATOR')
UNION ALL
-- SINGLE_RECORD: a nullable child producing one record off a row graphitron selected, other than a row of
-- participants a discriminator tells apart, which the store loads with the inline single child rather
-- than ahead of it, since the store answers a single child absent exactly when its read finds no row and
-- the walk also for a reached row holding nothing, and a split field answers as its inline form. A
-- non-null field is never answered absent, and a row of participants a discriminator tells apart is absent
-- only where its read finds none, so the two rules answer both alike and the store loads them. Off records
-- handed over, or an object, there is no inline read to join.
SELECT r.graph_name, r.coordinate, 'SINGLE_RECORD'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence_producer_result res
    ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate AND res.shape = 'SINGLE_RECORD'
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate AND st.basis = 'SELECTED'
  JOIN graphitron_occurrence o ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND NOT f.non_null
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                      AND x.recognized_by = 'DISCRIMINATOR')
UNION ALL
-- PIVOT: a @pivot's row, one record per parent aggregated over the rows its path reaches, which no page
-- the store loads reads; the walk's batched pivot reads it.
SELECT r.graph_name, r.coordinate, 'PIVOT'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_pivot pv ON pv.graph_name = r.graph_name AND pv.coordinate = r.coordinate
 WHERE r.graph_name = ?1
