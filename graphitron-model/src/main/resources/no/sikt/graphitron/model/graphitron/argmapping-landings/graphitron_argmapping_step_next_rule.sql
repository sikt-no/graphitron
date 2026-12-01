-- Every later segment names an input field of what the step before reached: one step down from the
-- stored steps, with what the writer needs to take only this reading's at one count.
-- Every later segment names an input field of what the step before reached: one step down from the
-- stored steps, with what the writer needs to take only this reading's at one count.
SELECT s.graph_name,
       s.coordinate,
       s.directive_name,
       s.ordinal,
       s.owner,
       s.target_kind,
       s.target_name,
       s.call_coordinate,
       s.consumed + 1 AS consumed,
       s.bound_to,
       s.segments,
       CASE WHEN POSITION('.' IN s.rest) = 0 THEN ''
            ELSE SUBSTRING(s.rest, POSITION('.' IN s.rest) + 1) END AS rest,
       o.coordinate AS step_coordinate,
       s.repeats_own_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_argmapping_step s
  JOIN graphitron_occurrence o
    ON o.graph_name = s.graph_name AND o.parent_coordinate = s.step_coordinate
   AND o.name = REGEXP_REPLACE(s.rest, '\..*$', '') AND o.kind = 'INPUT_FIELD'
 WHERE s.graph_name = ?1 AND s.consumed = ?3 AND s.touched_at = ?2 AND (s.consumed < s.segments)
UNION ALL
-- After a $result head, each name is a field of what the field before returns, found as the head is.
SELECT s.graph_name,
       s.coordinate,
       s.directive_name,
       s.ordinal,
       s.owner,
       s.target_kind,
       s.target_name,
       s.call_coordinate,
       s.consumed + 1 AS consumed,
       s.bound_to,
       s.segments,
       CASE WHEN POSITION('.' IN s.rest) = 0 THEN ''
            ELSE SUBSTRING(s.rest, POSITION('.' IN s.rest) + 1) END AS rest,
       o.coordinate AS step_coordinate,
       s.repeats_own_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_argmapping_step s
  JOIN graphitron_occurrence o
    ON o.graph_name = s.graph_name AND o.parent_coordinate = s.step_coordinate
   AND o.name = REGEXP_REPLACE(s.rest, '\..*$', '') AND o.kind = 'FIELD'
 WHERE s.graph_name = ?1 AND s.consumed = ?3 AND s.touched_at = ?2 AND (s.consumed < s.segments AND LEFT(s.bound_to, 8) = '$result.')
UNION ALL
SELECT s.graph_name,
       s.coordinate,
       s.directive_name,
       s.ordinal,
       s.owner,
       s.target_kind,
       s.target_name,
       s.call_coordinate,
       s.consumed + 1 AS consumed,
       s.bound_to,
       s.segments,
       CASE WHEN POSITION('.' IN s.rest) = 0 THEN ''
            ELSE SUBSTRING(s.rest, POSITION('.' IN s.rest) + 1) END AS rest,
       o.coordinate AS step_coordinate,
       s.repeats_own_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_argmapping_step s
  JOIN graphitron_occurrence so ON so.graph_name = s.graph_name AND so.coordinate = s.step_coordinate
  JOIN graphitron_field sf ON sf.graph_name = so.graph_name AND sf.coordinate = so.element_coordinate
  JOIN graphitron_field_target st
    ON st.graph_name = sf.graph_name AND st.type_name = sf.type_name AND st.field_name = sf.field_name
  JOIN graphitron_occurrence o
    ON o.graph_name = s.graph_name
   AND o.element_coordinate = st.target_type_name || '.' || REGEXP_REPLACE(s.rest, '\..*$', '')
   AND o.parent_coordinate IS NULL AND o.kind = 'FIELD'
 WHERE s.graph_name = ?1 AND s.consumed = ?3 AND s.touched_at = ?2 AND (s.consumed < s.segments AND LEFT(s.bound_to, 8) = '$result.')
