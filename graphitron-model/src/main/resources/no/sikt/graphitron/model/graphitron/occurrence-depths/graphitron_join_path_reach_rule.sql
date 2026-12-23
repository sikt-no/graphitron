-- How many rows each join path of an occurrence at the depth ?2 reaches per row it leaves, off its
-- steps' reasons: several by a key where one step rides a key reaching several, else unjudged where
-- one joins by a condition alone or calls a routine, else one, an empty path included; and whether a
-- step filters by a condition, a method beside a key or a condition alone, settled or not. Read once
-- the depth's paths and their steps' reasons are merged.
SELECT p.graph_name, p.coordinate, p.target_type,
       CASE
         WHEN EXISTS (SELECT 1 FROM graphitron_join_path_step_reach r
                       WHERE r.graph_name = p.graph_name AND r.coordinate = p.coordinate
                         AND r.target_type = p.target_type AND r.reach_reason = 'KEY_MANY')
           THEN 'SEVERAL_BY_KEY'
         WHEN EXISTS (SELECT 1 FROM graphitron_join_path_step_reach r
                       WHERE r.graph_name = p.graph_name AND r.coordinate = p.coordinate
                         AND r.target_type = p.target_type AND r.reach_reason IN ('CONDITION', 'ROUTINE'))
           THEN 'UNJUDGED'
         ELSE 'ONE'
       END AS reach,
       EXISTS (SELECT 1 FROM graphitron_join_path_step_method m
                WHERE m.graph_name = p.graph_name AND m.coordinate = p.coordinate
                  AND m.target_type = p.target_type)
         OR EXISTS (SELECT 1 FROM graphitron_join_path_step_reach r
                     WHERE r.graph_name = p.graph_name AND r.coordinate = p.coordinate
                       AND r.target_type = p.target_type AND r.reach_reason = 'CONDITION') AS filtered
  FROM graphitron_join_path p
 WHERE p.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence d
                WHERE d.graph_name = p.graph_name AND d.coordinate = p.coordinate AND d.depth = ?2)
