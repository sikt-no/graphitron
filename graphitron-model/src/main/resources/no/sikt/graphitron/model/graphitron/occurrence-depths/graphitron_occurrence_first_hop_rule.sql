-- First hop rule: the rows the occurrence-depths stage writes into graphitron_occurrence_first_hop.
-- For each occurrence at the depth ?2 with exactly one need, the first step of that need's path where
-- it joins on columns and carries no condition, and how many steps the path takes.
SELECT n.graph_name, n.coordinate, n.target_type, s.position,
       (SELECT COUNT(*) FROM graphitron_join_path_step a
         WHERE a.graph_name = n.graph_name AND a.coordinate = n.coordinate
           AND a.target_type = n.target_type) AS hops
  FROM graphitron_path_need n
  JOIN graphitron_occurrence d
    ON d.graph_name = n.graph_name AND d.coordinate = n.coordinate AND d.depth = ?2
  JOIN graphitron_join_path_step s
    ON s.graph_name = n.graph_name AND s.coordinate = n.coordinate AND s.target_type = n.target_type
   AND s.position = 0
 WHERE n.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need n2
                    WHERE n2.graph_name = n.graph_name AND n2.coordinate = n.coordinate
                      AND n2.target_type <> n.target_type)
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                WHERE c.graph_name = s.graph_name AND c.coordinate = s.coordinate
                  AND c.target_type = s.target_type AND c.position = s.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method m
                    WHERE m.graph_name = s.graph_name AND m.coordinate = s.coordinate
                      AND m.target_type = s.target_type AND m.position = s.position)
