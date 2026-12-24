-- The member a @construct entry's path calls at the position ?2: the one member answering that
-- position's lookup, where exactly one does. A lookup several members answer has no call, and the
-- path stops there.
SELECT l.graph_name,
       l.coordinate,
       l.directive_name,
       l.ordinal,
       l.owner,
       l.target_kind,
       l.target_name,
       l.call_coordinate,
       l.position,
       m.source_name AS slot_source_name,
       m.class_name AS slot_class_name,
       m.method_name AS slot_method_name,
       m.descriptor AS slot_descriptor
  FROM graphitron_argmapping_landing_accessor_lookup l
  JOIN code_read_slot m
    ON m.source_name = l.class_source_name AND m.class_name = l.class_name AND m.slot_name = l.slot_name
 WHERE l.graph_name = ?1 AND (l.position = ?2 AND l.reach = 1)
