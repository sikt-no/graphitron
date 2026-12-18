-- Why the store does not load a read it decides on, by what the read is: a lookup or a routine's rows,
-- wherever they are read; under an object, participants each on a table of their own, or a list or one
-- record rather than a connection. Each row a reason that holds, a read under two excluded twice; the
-- reads are the stored graphitron_occurrence_read rows, written first.
-- LOOKUP: a lookup, or a read by lookup keys.
SELECT r.graph_name, r.coordinate, 'LOOKUP' AS exclusion
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate
 WHERE r.graph_name = ?1
   AND (p.kind = 'LOOKUP'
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
-- NOT_A_CONNECTION: a list or one record.
SELECT r.graph_name, r.coordinate, 'NOT_A_CONNECTION'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_connection cn
                    WHERE cn.graph_name = p.graph_name AND cn.coordinate = p.coordinate)
