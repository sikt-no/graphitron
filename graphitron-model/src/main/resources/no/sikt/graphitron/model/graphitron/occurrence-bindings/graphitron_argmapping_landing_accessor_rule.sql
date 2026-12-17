-- Where each @construct entry's path lands on the parent's object: the step at the path's last name,
-- its chain starting on the object's class and reaching the class its last member delivers,
-- referenced as the graph's classpath resolves that class, and declaring the type that member
-- declares.
SELECT s.graph_name,
       s.coordinate,
       s.directive_name,
       s.ordinal,
       s.owner,
       s.target_kind,
       s.target_name,
       s.call_coordinate,
       'ACCESSOR' AS kind,
       so.class_name AS start_class,
       r.slot_type AS declared_type,
       r.delivered_class AS target_class_name,
       c.source_name AS target_class_source_ref,
       c.class_name AS target_class_name_ref,
       s.position AS last_position
  FROM graphitron_argmapping_landing_accessor_step s
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = s.graph_name AND p.coordinate = s.coordinate AND p.directive_name = s.directive_name
   AND p.ordinal = s.ordinal AND p.owner = s.owner AND p.target_kind = s.target_kind
   AND p.target_name = s.target_name
  JOIN graphitron_occurrence_source_object so
    ON so.graph_name = s.graph_name AND so.coordinate = s.call_coordinate
  JOIN code_read_slot r
    ON r.source_name = s.slot_source_name AND r.class_name = s.slot_class_name
   AND r.method_name = s.slot_method_name AND r.descriptor = s.slot_descriptor
  LEFT JOIN code_classpath_class c
    ON c.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND c.class_name = r.delivered_class
 WHERE s.graph_name = ?1 AND s.position = p.path_segments - 1
