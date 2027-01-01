-- The member each accessor path at the depth ?2 calls: the one its field's bound name reaches on the
-- start class, for a field read by its own name and not a producer's lift, as the path's own rule
-- finds it. A path that passes through calls nothing and has no step, and neither has one a getter
-- taking the field's arguments meets, whose call is graphitron_occurrence_call's.
SELECT n.graph_name,
       n.coordinate,
       n.target_type,
       0 AS position,
       r.source_name AS slot_source_name,
       r.class_name AS slot_class_name,
       r.method_name AS slot_method_name,
       r.descriptor AS slot_descriptor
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
   -- A getter taking the field's arguments is called, with no member of the field's name read.
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_getter fg
                     JOIN graphitron_occurrence_reader rd
                       ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
                    WHERE fg.graph_name = f.graph_name AND fg.type_name = f.type_name
                      AND fg.field_name = f.field_name AND fg.method_class_name = n.start_class AND fg.taken)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                    WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.element_coordinate
                      AND bc.kind = 'CONSTRUCT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_construct_bound cb
                    WHERE cb.graph_name = o.graph_name AND cb.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key_candidate c
                    WHERE c.graph_name = n.graph_name AND c.coordinate = n.coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key_candidate c2
                                       WHERE c2.graph_name = c.graph_name AND c2.coordinate = c.coordinate
                                         AND (c2.slot_source_name <> c.slot_source_name
                                              OR c2.slot_class_name <> c.slot_class_name
                                              OR c2.slot_method_name <> c.slot_method_name
                                              OR c2.slot_descriptor <> c.slot_descriptor)))
