-- An argMapping entry binding a parameter to an argument path, under one occurrence of its call.
-- One pair of a written argMapping, named: the mapping's site and the parameter the pair binds, the
-- first written of two naming one parameter kept. The entry's position rides along for a defect.
SELECT s.graph_name,
       s.coordinate,
       s.directive_name,
       s.ordinal,
       s.owner,
       e.target_kind,
       e.target_name,
       e.bound_to,
       e.source_name,
       e.source_line,
       e.source_column,
       e.position, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_argmapping_pair_entry e
  JOIN graphitron_argmapping_site s
    ON s.graph_name = e.graph_name AND s.source_name = e.source_name
   AND s.source_line = e.source_line AND s.source_column = e.source_column
 -- No entry of the same mapping names the parameter earlier.
 WHERE e.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry b
                    WHERE b.graph_name = e.graph_name AND b.source_name = e.source_name
                      AND b.source_line = e.source_line AND b.source_column = e.source_column
                      AND b.target_kind = e.target_kind AND b.target_name = e.target_name
                      AND b.position < e.position))
