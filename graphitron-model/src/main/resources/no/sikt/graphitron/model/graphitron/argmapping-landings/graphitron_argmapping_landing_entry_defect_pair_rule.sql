-- The argMapping entries whose path the argMapping landings stage refuses: the stage raises the
-- string's defect once per code from these rows, each row's detail a part of that defect's, at the
-- entry's position.
--
-- An argument path that does not land under some occurrence of its call. A @construct's entries are
-- the other slice of this refusal, judged by occurrence-bindings, where their landings are written. Where it stopped at an
-- input field of an input-object type that opens into nothing, the first-visit guard left it
-- unexpanded, its type being already on its chain, so the path goes on through a cycle, which is not
-- supported yet; otherwise a name in it names nothing. The detail is the path as written.
SELECT DISTINCT c.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence r
                           JOIN graphitron_field d
                             ON d.graph_name = r.graph_name AND d.coordinate = r.element_coordinate
                           JOIN graphitron_type t
                             ON t.graph_name = d.graph_name AND t.type_name = d.named_type
                            AND t.kind = 'INPUT_OBJECT'
                          WHERE r.graph_name = f.graph_name AND r.coordinate = f.step_coordinate
                            AND r.kind = 'INPUT_FIELD'
                            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ch
                                             WHERE ch.graph_name = r.graph_name
                                               AND ch.parent_coordinate = r.coordinate))
            THEN 'ARGMAPPING_PATH_PAST_CYCLE' ELSE 'ARGMAPPING_PATH_UNRESOLVED' END AS code,
       'argmapping-landings' AS stage,
       p.bound_to AS detail
  -- Each written entry under each occurrence of its call, read with its pair for the path as written
  -- and where it was written.
  FROM graphitron_argmapping_entry_call c
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = c.graph_name AND p.coordinate = c.coordinate AND p.directive_name = c.directive_name
   AND p.ordinal = c.ordinal AND p.owner = c.owner AND p.target_kind = c.target_kind
   AND p.target_name = c.target_name
  LEFT JOIN graphitron_argmapping_step f
    ON f.graph_name = c.graph_name AND f.coordinate = c.coordinate
   AND f.directive_name = c.directive_name AND f.ordinal = c.ordinal AND f.owner = c.owner
   AND f.target_kind = c.target_kind AND f.target_name = c.target_name AND f.call_coordinate = c.call_coordinate
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_step d
                    WHERE d.graph_name = f.graph_name AND d.coordinate = f.coordinate
                      AND d.directive_name = f.directive_name AND d.ordinal = f.ordinal
                      AND d.owner = f.owner AND d.target_kind = f.target_kind AND d.target_name = f.target_name
                      AND d.call_coordinate = f.call_coordinate AND d.consumed > f.consumed)
 WHERE c.graph_name = ?1 AND (c.directive_name <> 'construct' AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    WHERE l.graph_name = c.graph_name AND l.coordinate = c.coordinate
                      AND l.directive_name = c.directive_name AND l.ordinal = c.ordinal
                      AND l.owner = c.owner AND l.target_kind = c.target_kind AND l.target_name = c.target_name
                      AND l.call_coordinate = c.call_coordinate))
