-- The MEMBER binding each input field under a class only a condition or expression call builds hangs
-- its member under: graphitron_occurrence_condition_binding_member_rule's query with the select list
-- cut to the binding's columns, written first, since the member references it.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       pr.class_name || '#' || w.slot_name AS bound,
       'MEMBER' AS kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_built_class pr
    ON pr.graph_name = o.graph_name AND pr.coordinate = o.parent_coordinate
  JOIN code_write_slot w
    ON w.source_name = pr.class_source_ref AND w.class_name = pr.class_name
   AND w.slot_name = CASE WHEN pr.member_names = 'GRAPHQL' THEN o.name ELSE f.bound_name END
-- The input fields of the depth ?3 under a class only a condition or expression call builds, whose
-- parent row this reading wrote.
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND pr.stated_by = 'CONDITION' AND pr.touched_at = ?2
   AND o.kind = 'INPUT_FIELD' AND pr.record_table IS NULL
   AND NOT EXISTS (SELECT 1 FROM code_write_slot w2
                    WHERE w2.source_name = w.source_name AND w2.class_name = w.class_name
                      AND w2.slot_name = w.slot_name
                      AND (w2.method_name < w.method_name
                           OR w2.method_name = w.method_name AND w2.position < w.position))
