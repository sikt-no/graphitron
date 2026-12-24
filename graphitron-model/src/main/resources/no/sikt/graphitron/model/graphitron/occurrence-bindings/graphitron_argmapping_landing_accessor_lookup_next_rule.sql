-- Each later name: the path's next name, looked up on the class the member called at the position ?2
-- delivers, as the graph's classpath resolves that class, with how many of its members the name
-- reaches. Looked up from the stored calls at ?2, which the stage has pruned and merged, so they are
-- this reading's alone. The name at position k after the head is the k-th of the path's rest, read off
-- the pair's text as graphitron_argmapping_step reads it.
SELECT s.graph_name,
       s.coordinate,
       s.directive_name,
       s.ordinal,
       s.owner,
       s.target_kind,
       s.target_name,
       s.call_coordinate,
       s.position + 1 AS position,
       n.source_name AS class_source_name,
       n.class_name,
       n.slot_name,
       n.reach
  FROM graphitron_argmapping_landing_accessor_step s
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = s.graph_name AND p.coordinate = s.coordinate AND p.directive_name = s.directive_name
   AND p.ordinal = s.ordinal AND p.owner = s.owner AND p.target_kind = s.target_kind
   AND p.target_name = s.target_name
  JOIN code_read_slot r
    ON r.source_name = s.slot_source_name AND r.class_name = s.slot_class_name
   AND r.method_name = s.slot_method_name AND r.descriptor = s.slot_descriptor
  JOIN code_classpath_class c
    ON c.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND c.class_name = r.delivered_class
  JOIN code_read_slot_name n
    ON n.source_name = c.source_name AND n.class_name = c.class_name
   AND n.slot_name = REGEXP_SUBSTR(p.path_rest, '[^.]+', 1, s.position + 1)
 WHERE s.graph_name = ?1 AND s.position = ?2 AND (s.position + 1 < p.path_segments)
