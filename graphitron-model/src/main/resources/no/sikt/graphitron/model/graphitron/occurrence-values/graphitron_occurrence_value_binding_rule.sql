-- The VALUE binding each occurrence with an object source hangs its member under:
-- graphitron_occurrence_value_rule's query with the select list cut to the binding's columns, written
-- first, since the member references it.
SELECT a.graph_name, a.coordinate,
       CASE WHEN s.slot_method_name IS NULL THEN n.start_class
            ELSE n.start_class || '#' || s.slot_method_name END AS bound,
       'VALUE' AS kind, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_accessor_path a
  JOIN graphitron_path_need_object n
    ON n.graph_name = a.graph_name AND n.coordinate = a.coordinate AND n.target_type = a.target_type
  LEFT JOIN graphitron_accessor_path_step s
    ON s.graph_name = a.graph_name AND s.coordinate = a.coordinate AND s.target_type = a.target_type
   AND s.position = 0
 WHERE a.graph_name = ?1
