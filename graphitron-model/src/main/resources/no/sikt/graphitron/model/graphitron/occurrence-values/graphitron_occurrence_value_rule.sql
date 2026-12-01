-- Value rule: the rows the occurrence-values stage writes into graphitron_occurrence_binding_value.
-- The member each occurrence with an object source reads, off its accessor path.
SELECT a.graph_name, a.coordinate,
       CASE WHEN s.slot_method_name IS NULL THEN n.start_class
            ELSE n.start_class || '#' || s.slot_method_name END AS bound,
       'VALUE' AS kind,
       n.start_class AS source_class, a.target_class_name AS value_class, s.slot_source_name, s.slot_class_name,
       s.slot_method_name, s.slot_descriptor, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_accessor_path a
  JOIN graphitron_path_need_object n
    ON n.graph_name = a.graph_name AND n.coordinate = a.coordinate AND n.target_type = a.target_type
  LEFT JOIN graphitron_accessor_path_step s
    ON s.graph_name = a.graph_name AND s.coordinate = a.coordinate AND s.target_type = a.target_type
   AND s.position = 0
 WHERE a.graph_name = ?1
