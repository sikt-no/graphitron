-- The first step of each join path of an occurrence at the depth ?2 that rides a key reaching several
-- rows and carries no condition method of its own, so nothing the author wrote says which of the rows
-- is meant. Read once the depth's paths' reaches are merged.
SELECT p.graph_name, p.coordinate, p.target_type, p.reach, MIN(r.position) AS position
  FROM graphitron_join_path_reach p
  JOIN graphitron_join_path_step_reach r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate AND r.target_type = p.target_type
   AND r.reach_reason = 'KEY_MANY'
 WHERE p.graph_name = ?1 AND p.reach = 'SEVERAL_BY_KEY'
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method m
                    WHERE m.graph_name = r.graph_name AND m.coordinate = r.coordinate
                      AND m.target_type = r.target_type AND m.position = r.position)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence d
                WHERE d.graph_name = p.graph_name AND d.coordinate = p.coordinate AND d.depth = ?2)
 GROUP BY p.graph_name, p.coordinate, p.target_type, p.reach
