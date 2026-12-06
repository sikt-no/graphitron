-- The class the claim that took effect names for each occurrence at the depth ?2, by the rule the
-- source written ahead of it records, referenced as the graph resolves its name: the copy on the first
-- entry of the graph's classpath declaring it.
SELECT DISTINCT c.graph_name, c.coordinate, c.kind, c.class_name,
       oc.source_name AS class_source_ref, oc.class_name AS class_name_ref
  FROM graphitron_occurrence_source_claim_object c
  JOIN graphitron_occurrence_source s
    ON s.graph_name = c.graph_name AND s.coordinate = c.coordinate AND s.rule = c.rule
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  LEFT JOIN code_classpath_class oc ON oc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND oc.class_name = c.class_name
 WHERE c.graph_name = ?1 AND o.depth = ?2
