-- The third by-type step of the manual's @condition reference, staged after the first two into
-- graphitron_occurrence_call_parameter: an open parameter, graphitron_occurrence_condition_open_parameter's,
-- that the steps before it left unbound, no fill they stored for it landing on an open element, takes
-- the one field, one level inside an open input object element, of its name and its type. It reads the
-- open parameter p of the call whose pinned method is m, that parameter's declaration mp, the open
-- element e and the field t inside it; the fill carries the table whose generated record the parameter
-- takes, graphitron_call_parameter_table's RECORD fit, and how the argument is coerced.
SELECT p.graph_name, p.coordinate, p.call, m.call_kind, p.position, mp.parameter_name, 'ARGUMENT' AS fill,
       t.coordinate AS landing_coordinate, CAST(NULL AS VARCHAR) AS context_key,
       CAST(NULL AS VARCHAR) AS session_member, rt.table_source_name AS record_source_name,
       rt.table_schema AS record_schema, rt.table_name AS record_table,
       rt.table_source_name AS record_source_ref, rt.table_schema AS record_schema_ref,
       rt.table_name AS record_table_ref, mp.extraction,
       COALESCE(mp.element_class, mp.erased_class, mp.parameter_type) AS value_class
  FROM graphitron_occurrence_condition_open_parameter p
  JOIN graphitron_occurrence_call_method m
    ON m.graph_name = p.graph_name AND m.coordinate = p.coordinate AND m.call = p.call
  JOIN code_method_parameter mp
    ON mp.source_name = m.method_source_name AND mp.class_name = m.method_class_name
   AND mp.method_name = m.method_name AND mp.descriptor = m.method_descriptor AND mp.position = p.position
  JOIN graphitron_occurrence_condition_open_slot e
    ON e.graph_name = p.graph_name AND e.coordinate = p.coordinate AND e.call = p.call
  JOIN graphitron_occurrence_input_type sei
    ON sei.graph_name = e.graph_name AND sei.coordinate = e.slot_coordinate
   AND sei.type_kind = 'INPUT_OBJECT' AND NOT sei.is_list
  JOIN graphitron_occurrence t
    ON t.graph_name = e.graph_name AND t.parent_coordinate = e.slot_coordinate AND t.name = mp.parameter_name
  JOIN graphitron_occurrence_input_type ti
    ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate AND ti.java_type = mp.parameter_type
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = p.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = mp.source_name AND rt.class_name = mp.class_name
   AND rt.method_name = mp.method_name AND rt.descriptor = mp.descriptor AND rt.position = mp.position
 WHERE p.graph_name = ?1
   -- Bound by a step before: a fill stored for it landing on an open element.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter b
                     JOIN graphitron_occurrence_condition_open_slot bs
                       ON bs.graph_name = b.graph_name AND bs.coordinate = b.coordinate AND bs.call = b.call
                      AND bs.slot_coordinate = b.landing_coordinate
                    WHERE b.graph_name = p.graph_name AND b.coordinate = p.coordinate AND b.call = p.call
                      AND b.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_open_slot f
                     JOIN graphitron_occurrence_input_type fsi
                       ON fsi.graph_name = f.graph_name AND fsi.coordinate = f.slot_coordinate
                      AND fsi.type_kind = 'INPUT_OBJECT' AND NOT fsi.is_list
                     JOIN graphitron_occurrence u
                       ON u.graph_name = f.graph_name AND u.parent_coordinate = f.slot_coordinate
                      AND u.name = mp.parameter_name
                     JOIN graphitron_occurrence_input_type ui
                       ON ui.graph_name = u.graph_name AND ui.coordinate = u.coordinate
                      AND ui.java_type = mp.parameter_type
                    WHERE f.graph_name = p.graph_name AND f.coordinate = p.coordinate AND f.call = p.call
                      AND u.coordinate <> t.coordinate)
