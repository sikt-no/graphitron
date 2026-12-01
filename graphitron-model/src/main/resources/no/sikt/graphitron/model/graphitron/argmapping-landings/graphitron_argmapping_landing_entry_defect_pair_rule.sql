-- The entries under the argMapping landings stage's path defects, which ArgMappingPairDefects
-- writes under the strings that stage's rule view raises from the same statement.
-- The entries under the argMapping landings stage's path defects, which ArgMappingPairDefects
-- writes under the strings that stage's rule view raises from the same statement.
WITH
-- A written argMapping entry binding a parameter to an argument path, under each occurrence of the
-- field, argument or input field its directive is written on: the entries
-- graphitron_argmapping_step_head_rule takes, less the path's parts, which no arm here reads.
entry_call (graph_name, coordinate, directive_name, ordinal, owner, target_kind, target_name,
            call_coordinate, bound_to, source_name, source_line, source_column, position) AS (
  SELECT p.graph_name, p.coordinate, p.directive_name, p.ordinal, p.owner, p.target_kind,
         p.target_name, c.coordinate, p.bound_to, p.source_name, p.source_line, p.source_column,
         p.position
    FROM graphitron_argmapping_pair p
    JOIN graphitron_argmapping_site s
      ON s.graph_name = p.graph_name AND s.coordinate = p.coordinate
     AND s.directive_name = p.directive_name AND s.ordinal = p.ordinal AND s.owner = p.owner
    JOIN graphitron_occurrence c
      ON c.graph_name = s.graph_name AND c.element_coordinate = s.coordinate
   WHERE p.graph_name = ?1 AND ((LEFT(p.bound_to, 1) <> '$'
          OR (s.directive_name = 'outbox' AND LEFT(p.bound_to, 8) = '$result.'))
     AND s.directive_name IN ('service', 'routine', 'condition', 'outbox')
     AND s.kind = 'ROOT')
)
-- An argument path that does not land under some occurrence of its call. Where it stopped at an
-- input field of an input-object type that opens into nothing, the first-visit guard left it
-- unexpanded, its type being already on its chain, so the path goes on through a cycle, which is not
-- supported yet; otherwise a name in it names nothing. The detail is the path as written.
SELECT DISTINCT c.graph_name,
       c.source_name,
       c.source_line,
       c.source_column,
       c.position,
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
       CAST(?2 AS VARCHAR) AS stage,
       c.bound_to AS detail
  FROM entry_call c
  LEFT JOIN graphitron_argmapping_step f
    ON f.graph_name = c.graph_name AND f.coordinate = c.coordinate
   AND f.directive_name = c.directive_name AND f.ordinal = c.ordinal AND f.owner = c.owner
   AND f.target_kind = c.target_kind AND f.target_name = c.target_name AND f.call_coordinate = c.call_coordinate
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_step d
                    WHERE d.graph_name = f.graph_name AND d.coordinate = f.coordinate
                      AND d.directive_name = f.directive_name AND d.ordinal = f.ordinal
                      AND d.owner = f.owner AND d.target_kind = f.target_kind AND d.target_name = f.target_name
                      AND d.call_coordinate = f.call_coordinate AND d.consumed > f.consumed)
 WHERE c.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = c.source_name AND pd.source_line = c.source_line AND pd.source_column = c.source_column AND pd.code = CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence r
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
            THEN 'ARGMAPPING_PATH_PAST_CYCLE' ELSE 'ARGMAPPING_PATH_UNRESOLVED' END AND pd.stage = ?2) AND (NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    WHERE l.graph_name = c.graph_name AND l.coordinate = c.coordinate
                      AND l.directive_name = c.directive_name AND l.ordinal = c.ordinal
                      AND l.owner = c.owner AND l.target_kind = c.target_kind AND l.target_name = c.target_name
                      AND l.call_coordinate = c.call_coordinate))
