-- Reach start rule: the seeds of graphitron_occurrence_absence_reach at depth 0, each nesting
-- occurrence holding a field with absence columns. DISTINCT, a nesting occurrence holding several
-- such fields or one with several columns.
SELECT DISTINCT ac.graph_name, ac.nesting_coordinate AS coordinate, CAST(0 AS INT) AS depth
  FROM graphitron_occurrence_absence_column ac
 WHERE ac.graph_name = ?1
