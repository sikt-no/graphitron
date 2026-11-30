-- A written argMapping path that projects out of a node id and resolves to no one key column, where
-- the pair is written: several key columns and none named, a name matching none, or several node
-- bindings, an interface's or a union's id, refused for now. Each key column it could have meant is
-- a row, so a reader lists them rather than parsing a detail. Written under the defect the stage ?3
-- raised and marked in this reading, with the stage that raised it.
SELECT DISTINCT pr.graph_name,
       pr.source_name,
       pr.source_line,
       pr.source_column,
       'ARGMAPPING_KEY_COLUMN_UNRESOLVED' AS code,
       CAST(?3 AS VARCHAR) AS stage,
       l.landing_coordinate,
       n.bound,
       n.position,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_argmapping_landing l
  JOIN graphitron_argmapping_pair pr
    ON pr.graph_name = l.graph_name AND pr.coordinate = l.coordinate
   AND pr.directive_name = l.directive_name AND pr.ordinal = l.ordinal AND pr.owner = l.owner
   AND pr.target_name = l.target_name AND pr.target_kind = l.target_kind
  JOIN graphitron_occurrence_node_id n ON n.graph_name = l.graph_name AND n.coordinate = l.landing_coordinate
  JOIN graphitron_entry_defect d
    ON d.graph_name = pr.graph_name AND d.source_name = pr.source_name AND d.source_line = pr.source_line
   AND d.source_column = pr.source_column AND d.code = 'ARGMAPPING_KEY_COLUMN_UNRESOLVED'
   AND d.stage = ?3 AND d.touched_at = ?2
 WHERE pr.graph_name = ?1 AND d.graph_name = ?1 AND (l.receives = 'COLUMN'
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing_key_column kc
                    WHERE kc.graph_name = l.graph_name AND kc.coordinate = l.coordinate
                      AND kc.directive_name = l.directive_name AND kc.ordinal = l.ordinal
                      AND kc.owner = l.owner AND kc.target_name = l.target_name AND kc.target_kind = l.target_kind
                      AND kc.call_coordinate = l.call_coordinate))
