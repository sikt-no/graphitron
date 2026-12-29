-- Why the store does not load a read it decides on, by what the read is: a read by lookup keys or a
-- routine's rows, wherever they are read; under an object, a connection over participants each on a
-- table of their own, or a @pivot's row. Each row a reason that holds, a read under two excluded twice; the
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
-- TABLE_PARTICIPANTS: a connection over participants each on a table of their own, whose page across
-- the participants' tables is not loaded yet; a list or a single record over them is.
SELECT r.graph_name, r.coordinate, 'TABLE_PARTICIPANTS'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence_producer_result res
    ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate AND res.shape = 'CONNECTION'
 WHERE r.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate)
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
