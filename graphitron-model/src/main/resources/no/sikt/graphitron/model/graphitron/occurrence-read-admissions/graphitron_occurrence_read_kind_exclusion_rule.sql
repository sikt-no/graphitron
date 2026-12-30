-- Why the store does not load a read it decides on, by what the read is: a routine's rows, wherever
-- they are read; under an object, a connection over participants each on a table of their own, or a
-- @pivot's row. A read by lookup keys is loaded like any other. Each row a reason that holds, a read
-- under two excluded twice; the reads are the stored graphitron_occurrence_read rows, written first.
-- ROUTINE: a routine's rows, deferred as a polymorphic return.
SELECT r.graph_name, r.coordinate, 'ROUTINE' AS exclusion
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate
 WHERE r.graph_name = ?1 AND p.kind NOT IN ('SELECT', 'LOOKUP')
UNION ALL
-- PIVOT: a @pivot's row, one record per parent aggregated over the rows its path reaches, which no page
-- the store loads reads; the walk's batched pivot reads it.
SELECT r.graph_name, r.coordinate, 'PIVOT'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_pivot pv ON pv.graph_name = r.graph_name AND pv.coordinate = r.coordinate
 WHERE r.graph_name = ?1
