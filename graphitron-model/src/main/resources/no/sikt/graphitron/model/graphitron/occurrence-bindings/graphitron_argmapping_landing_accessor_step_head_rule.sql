-- The first member a @construct entry's path calls on the parent's object, under each occurrence of
-- the construct field whose parent is a service's object: the one member the path's head names on
-- the object's class, as the graph's classpath resolves the class, reached by exactly one member.
SELECT e.graph_name,
       e.coordinate,
       e.directive_name,
       e.ordinal,
       e.owner,
       e.target_kind,
       e.target_name,
       e.call_coordinate,
       0 AS position,
       r.source_name AS slot_source_name,
       r.class_name AS slot_class_name,
       r.method_name AS slot_method_name,
       r.descriptor AS slot_descriptor
  FROM graphitron_argmapping_entry_call e
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = e.graph_name AND p.coordinate = e.coordinate AND p.directive_name = e.directive_name
   AND p.ordinal = e.ordinal AND p.owner = e.owner AND p.target_kind = e.target_kind
   AND p.target_name = e.target_name
  JOIN graphitron_occurrence_source_object so
    ON so.graph_name = e.graph_name AND so.coordinate = e.call_coordinate
  JOIN code_read_slot_name n
    ON n.source_name = so.class_source_ref AND n.class_name = so.class_name_ref AND n.slot_name = p.path_head
   AND n.reach = 1
  JOIN code_read_slot r
    ON r.source_name = n.source_name AND r.class_name = n.class_name AND r.slot_name = n.slot_name
 WHERE e.graph_name = ?1 AND (e.directive_name = 'construct' AND p.context = 'ROW' AND p.path_segments >= 1)
