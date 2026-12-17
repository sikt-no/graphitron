-- How each need of an occurrence at the depth ?2 that starts on an object is met, with the origin
-- the path is derived with, and the class it reaches referenced as the graph's classpath resolves it.
-- By its member: the field's bound name reaches exactly one member on the start class, which the
-- path calls, reaching the class the member delivers. Only for a field read by its own name: no
-- @construct field, whose object passes through by graphitron_accessor_path_construct_rule, and no
-- occurrence a construct's mapping binds, graphitron_occurrence_construct_bound. A producer that takes its keys through its one candidate member reads them there; its
-- member is the lift's, not a path's.
SELECT n.graph_name,
       n.coordinate,
       n.target_type,
       'ACCESSOR' AS kind,
       r.delivered_class AS target_class_name,
       (SELECT rc.source_name FROM code_classpath_class rc
         WHERE rc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
           AND rc.class_name = r.delivered_class) AS target_class_source_ref,
       (SELECT rc.class_name FROM code_classpath_class rc
         WHERE rc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
           AND rc.class_name = r.delivered_class) AS target_class_name_ref,
       'INFERRED' AS origin
  FROM graphitron_path_need_object n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN code_classpath_class sc
    ON sc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND sc.class_name = n.start_class
  JOIN code_read_slot_name sn
    ON sn.source_name = sc.source_name AND sn.class_name = sc.class_name AND sn.slot_name = f.bound_name
   AND sn.reach = 1
  JOIN code_read_slot r
    ON r.source_name = sn.source_name AND r.class_name = sn.class_name AND r.slot_name = sn.slot_name
 WHERE n.graph_name = ?1 AND o.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                    WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.element_coordinate
                      AND bc.kind = 'CONSTRUCT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_construct_bound cb
                    WHERE cb.graph_name = o.graph_name AND cb.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift_candidate c
                    WHERE c.graph_name = n.graph_name AND c.coordinate = n.coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift_candidate c2
                                       WHERE c2.graph_name = c.graph_name AND c2.coordinate = c.coordinate
                                         AND (c2.slot_source_name <> c.slot_source_name
                                              OR c2.slot_class_name <> c.slot_class_name
                                              OR c2.slot_method_name <> c.slot_method_name
                                              OR c2.slot_descriptor <> c.slot_descriptor)))
UNION ALL
-- Passing through: the bound name reaches no member on the start class, and the start class backs
-- the type the need reaches, so the object is the value, reaching its start.
SELECT n.graph_name,
       n.coordinate,
       n.target_type,
       'ACCESSOR',
       n.start_class,
       sc.source_name,
       sc.class_name,
       'EMPTY'
  FROM graphitron_path_need_object n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  LEFT JOIN code_classpath_class sc
    ON sc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND sc.class_name = n.start_class
 WHERE n.graph_name = ?1 AND o.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                    WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.element_coordinate
                      AND bc.kind = 'CONSTRUCT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_construct_bound cb
                    WHERE cb.graph_name = o.graph_name AND cb.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM code_read_slot_name sn
                    WHERE sn.source_name = sc.source_name AND sn.class_name = sc.class_name
                      AND sn.slot_name = f.bound_name)
   AND EXISTS (SELECT 1 FROM graphitron_type_backing tb
                WHERE tb.graph_name = n.graph_name AND tb.type_name = n.target_type
                  AND tb.class_name = n.start_class)
