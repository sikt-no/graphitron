-- The entries under their calls are graphitron_argmapping_entry_call's rows, each read with its
-- pair, for the path, and its call's occurrence, for the call's name and kind.
--
-- The head. On a field it names one of the field's arguments; on an argument or an input field it
-- names a field of what that opens into, or the call's own name, which the coordinate's own name
-- wins where an input field shares it. A @construct's path is looked up in its field's parent, not
-- among the field's arguments, and takes no step here.
SELECT e.graph_name,
       e.coordinate,
       e.directive_name,
       e.ordinal,
       e.owner,
       e.target_kind,
       e.target_name,
       e.call_coordinate,
       1 AS consumed,
       p.bound_to,
       p.path_segments AS segments,
       p.path_rest AS rest,
       o.coordinate AS step_coordinate,
       FALSE AS repeats_own_name
  FROM graphitron_argmapping_entry_call e
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = e.graph_name AND p.coordinate = e.coordinate AND p.directive_name = e.directive_name
   AND p.ordinal = e.ordinal AND p.owner = e.owner AND p.target_kind = e.target_kind
   AND p.target_name = e.target_name
  JOIN graphitron_occurrence c ON c.graph_name = e.graph_name AND c.coordinate = e.call_coordinate
  JOIN graphitron_occurrence o
    ON o.graph_name = e.graph_name AND o.parent_coordinate = e.call_coordinate AND o.name = p.path_head
 WHERE e.graph_name = ?1 AND (LEFT(p.bound_to, 8) <> '$result.' AND e.directive_name <> 'construct'
   AND ((c.kind = 'FIELD' AND o.kind = 'FIELD_ARGUMENT')
        OR (c.kind <> 'FIELD' AND o.kind = 'INPUT_FIELD' AND p.path_head <> c.name)))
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
       p.bound_to,
       p.path_segments AS segments,
       p.path_rest AS rest,
       o.coordinate AS step_coordinate,
       FALSE AS repeats_own_name
  FROM graphitron_argmapping_entry_call e
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = e.graph_name AND p.coordinate = e.coordinate AND p.directive_name = e.directive_name
   AND p.ordinal = e.ordinal AND p.owner = e.owner AND p.target_kind = e.target_kind
   AND p.target_name = e.target_name
  JOIN graphitron_occurrence c ON c.graph_name = e.graph_name AND c.coordinate = e.call_coordinate
  JOIN graphitron_occurrence o
    ON o.graph_name = e.graph_name AND o.parent_coordinate = e.call_coordinate AND o.name = p.path_head
   AND o.kind = 'FIELD'
 WHERE e.graph_name = ?1 AND (c.kind = 'FIELD' AND LEFT(p.bound_to, 8) = '$result.')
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
       p.bound_to,
       p.path_segments AS segments,
       p.path_rest AS rest,
       o.coordinate AS step_coordinate,
       FALSE AS repeats_own_name
  FROM graphitron_argmapping_entry_call e
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = e.graph_name AND p.coordinate = e.coordinate AND p.directive_name = e.directive_name
   AND p.ordinal = e.ordinal AND p.owner = e.owner AND p.target_kind = e.target_kind
   AND p.target_name = e.target_name
  JOIN graphitron_occurrence c ON c.graph_name = e.graph_name AND c.coordinate = e.call_coordinate
  JOIN graphitron_field cf ON cf.graph_name = e.graph_name AND cf.coordinate = e.coordinate
  JOIN graphitron_field_target ct
    ON ct.graph_name = cf.graph_name AND ct.type_name = cf.type_name AND ct.field_name = cf.field_name
  JOIN graphitron_occurrence o
    ON o.graph_name = e.graph_name AND o.element_coordinate = ct.target_type_name || '.' || p.path_head
   AND o.parent_coordinate IS NULL AND o.kind = 'FIELD'
 WHERE e.graph_name = ?1 AND (c.kind = 'FIELD' AND LEFT(p.bound_to, 8) = '$result.')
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
       p.bound_to,
       p.path_segments AS segments,
       p.path_rest AS rest,
       e.call_coordinate AS step_coordinate,
       TRUE AS repeats_own_name
  FROM graphitron_argmapping_entry_call e
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = e.graph_name AND p.coordinate = e.coordinate AND p.directive_name = e.directive_name
   AND p.ordinal = e.ordinal AND p.owner = e.owner AND p.target_kind = e.target_kind
   AND p.target_name = e.target_name
  JOIN graphitron_occurrence c ON c.graph_name = e.graph_name AND c.coordinate = e.call_coordinate
 WHERE e.graph_name = ?1 AND (c.kind <> 'FIELD' AND p.path_head = c.name)
