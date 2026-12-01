-- The head. On a field it names one of the field's arguments; on an argument or an input field it
-- names a field of what that opens into, or the call's own name, which the coordinate's own name
-- wins where an input field shares it.
-- The head. On a field it names one of the field's arguments; on an argument or an input field it
-- names a field of what that opens into, or the call's own name, which the coordinate's own name
-- wins where an input field shares it.
-- A written argMapping entry binding a parameter to a path, under each occurrence of the field,
-- argument or input field its directive is written on. A path names arguments and input fields, or,
-- after an @outbox's $result, the fields of what the call returns. Any other sigil binds something
-- else, and a path element's mapping binds a table.
WITH entry_call (graph_name, coordinate, directive_name, ordinal, owner, target_kind, target_name,
                 call_coordinate, call_name, call_kind, bound_to, segments, head, rest) AS (
  SELECT p.graph_name, p.coordinate, p.directive_name, p.ordinal, p.owner, p.target_kind, p.target_name,
         c.coordinate, c.name, c.kind, p.bound_to, p.path_segments, p.path_head, p.path_rest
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
SELECT e.graph_name,
       e.coordinate,
       e.directive_name,
       e.ordinal,
       e.owner,
       e.target_kind,
       e.target_name,
       e.call_coordinate,
       1 AS consumed,
       e.bound_to,
       e.segments,
       e.rest,
       o.coordinate AS step_coordinate,
       FALSE AS repeats_own_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM entry_call e
  JOIN graphitron_occurrence o
    ON o.graph_name = e.graph_name AND o.parent_coordinate = e.call_coordinate AND o.name = e.head
 WHERE e.graph_name = ?1 AND (LEFT(e.bound_to, 8) <> '$result.'
   AND ((e.call_kind = 'FIELD' AND o.kind = 'FIELD_ARGUMENT')
        OR (e.call_kind <> 'FIELD' AND o.kind = 'INPUT_FIELD' AND e.head <> e.call_name)))
UNION ALL
-- A $result path's head is a field of what the call returns: the field under the call, or, where the
-- type it returns is bound to a table and so starts chains of its own, that type's field.
SELECT e.graph_name,
       e.coordinate,
       e.directive_name,
       e.ordinal,
       e.owner,
       e.target_kind,
       e.target_name,
       e.call_coordinate,
       1 AS consumed,
       e.bound_to,
       e.segments,
       e.rest,
       o.coordinate AS step_coordinate,
       FALSE AS repeats_own_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM entry_call e
  JOIN graphitron_occurrence o
    ON o.graph_name = e.graph_name AND o.parent_coordinate = e.call_coordinate AND o.name = e.head
   AND o.kind = 'FIELD'
 WHERE e.graph_name = ?1 AND (e.call_kind = 'FIELD' AND LEFT(e.bound_to, 8) = '$result.')
UNION ALL
SELECT e.graph_name,
       e.coordinate,
       e.directive_name,
       e.ordinal,
       e.owner,
       e.target_kind,
       e.target_name,
       e.call_coordinate,
       1 AS consumed,
       e.bound_to,
       e.segments,
       e.rest,
       o.coordinate AS step_coordinate,
       FALSE AS repeats_own_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM entry_call e
  JOIN graphitron_field cf ON cf.graph_name = e.graph_name AND cf.coordinate = e.coordinate
  JOIN graphitron_field_target ct
    ON ct.graph_name = cf.graph_name AND ct.type_name = cf.type_name AND ct.field_name = cf.field_name
  JOIN graphitron_occurrence o
    ON o.graph_name = e.graph_name AND o.element_coordinate = ct.target_type_name || '.' || e.head
   AND o.parent_coordinate IS NULL AND o.kind = 'FIELD'
 WHERE e.graph_name = ?1 AND (e.call_kind = 'FIELD' AND LEFT(e.bound_to, 8) = '$result.')
UNION ALL
SELECT e.graph_name,
       e.coordinate,
       e.directive_name,
       e.ordinal,
       e.owner,
       e.target_kind,
       e.target_name,
       e.call_coordinate,
       1 AS consumed,
       e.bound_to,
       e.segments,
       e.rest,
       e.call_coordinate AS step_coordinate,
       TRUE AS repeats_own_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM entry_call e
 WHERE e.graph_name = ?1 AND (e.call_kind <> 'FIELD' AND e.head = e.call_name)
