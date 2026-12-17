-- The accessor path of each @construct field occurrence at the depth ?2 under an object: its object
-- passes through whatever members the start class has, since what it reads off the object its
-- mapping names, origin EMPTY, reaching its start.
SELECT n.graph_name,
       n.coordinate,
       n.target_type,
       'ACCESSOR' AS kind,
       n.start_class AS target_class_name,
       sc.source_name AS target_class_source_ref,
       sc.class_name AS target_class_name_ref,
       'EMPTY' AS origin
  FROM graphitron_path_need_object n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  LEFT JOIN code_classpath_class sc
    ON sc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND sc.class_name = n.start_class
 WHERE n.graph_name = ?1 AND o.depth = ?2
   AND EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.element_coordinate
                  AND bc.kind = 'CONSTRUCT')
