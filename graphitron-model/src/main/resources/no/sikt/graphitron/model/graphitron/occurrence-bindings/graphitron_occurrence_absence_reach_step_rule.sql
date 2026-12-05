-- One step of the reach rule, from the nesting occurrences at the depth ?2 binds to the depth ?3
-- binds: the parent of each one reached at the depth above, where the parent is a nesting occurrence
-- too and is not already reached at that depth or nearer. The stage applies it a depth at a time from
-- the seeds graphitron_occurrence_absence_reach_start_rule states until a step reaches nothing new.
-- The chain of parents is a tree, so the reach ends at its root without a guard; a parent several
-- seeds share is reached once, at the depth nearest one. DISTINCT, two children reached at the depth
-- above sharing a parent.
SELECT DISTINCT o.graph_name, o.parent_coordinate AS coordinate, CAST(?3 AS INT) AS depth
  FROM graphitron_occurrence_absence_reach r
  JOIN graphitron_occurrence o ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
  JOIN graphitron_occurrence_nesting n ON n.graph_name = o.graph_name AND n.coordinate = o.parent_coordinate
 WHERE r.graph_name = ?1 AND r.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_absence_reach held
                    WHERE held.graph_name = o.graph_name AND held.coordinate = o.parent_coordinate
                      AND held.depth <= ?2)
