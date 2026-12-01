-- The needs of the occurrences at the depth ?3 that start on a table, from the claims that take
-- effect, written ahead of their table side: graphitron_path_need_table_rule's claims, each target
-- type referenced where the graph declares it.
SELECT DISTINCT c.graph_name, c.coordinate, c.target_type, 'TABLE' AS start_kind,
       t.graph_name AS target_graph_ref, t.type_name AS target_type_ref,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_path_need_claim c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  LEFT JOIN graphitron_type t ON t.graph_name = c.graph_name AND t.type_name = c.target_type
 WHERE c.graph_name = ?1 AND o.depth = ?3
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_claim b
                    WHERE b.graph_name = c.graph_name AND b.coordinate = c.coordinate
                      AND b.priority < c.priority)
