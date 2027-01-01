-- The getter an occurrence is read by, among its candidates: the one graphitron_field_getter states the
-- field is read by on the class. Of several that fit, GETTER_AMBIGUOUS, and of several of which none
-- does, MEMBER_UNRESOLVED, none is.
SELECT k.graph_name,
       k.coordinate,
       k.call,
       k.call_kind,
       k.method_source_name,
       k.method_class_name,
       k.method_name,
       k.method_descriptor
  FROM graphitron_occurrence_call_candidate k
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.coordinate = k.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_getter fg
    ON fg.graph_name = f.graph_name AND fg.type_name = f.type_name AND fg.field_name = f.field_name
   AND fg.method_class_name = k.method_class_name AND fg.method_name = k.method_name
   AND fg.method_descriptor = k.method_descriptor AND fg.taken
 WHERE k.graph_name = ?1 AND k.call_kind = 'GETTER'
