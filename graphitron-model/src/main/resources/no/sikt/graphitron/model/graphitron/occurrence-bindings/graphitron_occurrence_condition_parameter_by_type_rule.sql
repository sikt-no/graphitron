-- The first two by-type steps of the manual's @condition reference, staged after the named rungs into
-- graphitron_occurrence_call_parameter: an open parameter, graphitron_occurrence_condition_open_parameter's,
-- takes an open element, graphitron_occurrence_condition_open_slot's, only where nothing else could be
-- meant. Each arm reads the open parameter p of the call whose pinned method is m, that parameter's
-- declaration mp, and the open element e with its input type ei; the fill carries the table whose
-- generated record the parameter takes, graphitron_call_parameter_table's RECORD fit, and how the
-- argument is coerced. An element's Java type is graphitron_occurrence_input_type.java_type, and the
-- input objects inside it a search may enter are graphitron_occurrence_condition_reach's.
-- Step one: one parameter and one element left, the element an input object or an enum, the
-- parameter no scalar's class, and no field inside the element of the parameter's type.
SELECT p.graph_name, p.coordinate, p.call, m.call_kind, p.position, mp.parameter_name, 'ARGUMENT' AS fill,
       e.slot_coordinate AS landing_coordinate, CAST(NULL AS VARCHAR) AS context_key,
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
  JOIN graphitron_occurrence_input_type ei ON ei.graph_name = e.graph_name AND ei.coordinate = e.slot_coordinate
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = p.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = mp.source_name AND rt.class_name = mp.class_name
   AND rt.method_name = mp.method_name AND rt.descriptor = mp.descriptor AND rt.position = mp.position
 WHERE p.graph_name = ?1 AND ei.type_kind IN ('INPUT_OBJECT', 'ENUM')
   AND NOT EXISTS (SELECT 1 FROM graphitron_scalar_class j
                    WHERE j.graph_name = p.graph_name AND j.java_class = mp.parameter_type)
   -- A field inside the element, at any depth, of the parameter's type.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_reach r
                     JOIN graphitron_occurrence t ON t.graph_name = r.graph_name AND t.parent_coordinate = r.coordinate
                     JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
                    WHERE r.graph_name = e.graph_name AND r.slot_coordinate = e.slot_coordinate
                      AND ti.java_type = mp.parameter_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_open_parameter q
                    WHERE q.graph_name = p.graph_name AND q.coordinate = p.coordinate AND q.call = p.call
                      AND q.position <> p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_open_slot f
                    WHERE f.graph_name = e.graph_name AND f.coordinate = e.coordinate AND f.call = e.call
                      AND f.slot_coordinate <> e.slot_coordinate)
UNION ALL
-- Step two: a Java type once among the parameters and once among the elements, no field inside an
-- element having it too.
SELECT p.graph_name, p.coordinate, p.call, m.call_kind, p.position, mp.parameter_name, 'ARGUMENT',
       e.slot_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       rt.table_source_name, rt.table_schema, rt.table_name, rt.table_source_name, rt.table_schema,
       rt.table_name, mp.extraction, COALESCE(mp.element_class, mp.erased_class, mp.parameter_type)
  FROM graphitron_occurrence_condition_open_parameter p
  JOIN graphitron_occurrence_call_method m
    ON m.graph_name = p.graph_name AND m.coordinate = p.coordinate AND m.call = p.call
  JOIN code_method_parameter mp
    ON mp.source_name = m.method_source_name AND mp.class_name = m.method_class_name
   AND mp.method_name = m.method_name AND mp.descriptor = m.method_descriptor AND mp.position = p.position
  JOIN graphitron_occurrence_condition_open_slot e
    ON e.graph_name = p.graph_name AND e.coordinate = p.coordinate AND e.call = p.call
  JOIN graphitron_occurrence_input_type ei
    ON ei.graph_name = e.graph_name AND ei.coordinate = e.slot_coordinate AND ei.java_type = mp.parameter_type
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = p.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = mp.source_name AND rt.class_name = mp.class_name
   AND rt.method_name = mp.method_name AND rt.descriptor = mp.descriptor AND rt.position = mp.position
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_open_parameter q
                     JOIN code_method_parameter qp
                       ON qp.source_name = m.method_source_name AND qp.class_name = m.method_class_name
                      AND qp.method_name = m.method_name AND qp.descriptor = m.method_descriptor
                      AND qp.position = q.position
                    WHERE q.graph_name = p.graph_name AND q.coordinate = p.coordinate AND q.call = p.call
                      AND q.position <> p.position AND qp.parameter_type = mp.parameter_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_open_slot f
                     JOIN graphitron_occurrence_input_type fi
                       ON fi.graph_name = f.graph_name AND fi.coordinate = f.slot_coordinate
                    WHERE f.graph_name = e.graph_name AND f.coordinate = e.coordinate AND f.call = e.call
                      AND f.slot_coordinate <> e.slot_coordinate AND fi.java_type = ei.java_type)
   -- A field inside an element, at any depth, of the parameter's type.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_open_slot f
                     JOIN graphitron_occurrence_condition_reach r
                       ON r.graph_name = f.graph_name AND r.slot_coordinate = f.slot_coordinate
                     JOIN graphitron_occurrence t ON t.graph_name = r.graph_name AND t.parent_coordinate = r.coordinate
                     JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
                    WHERE f.graph_name = p.graph_name AND f.coordinate = p.coordinate AND f.call = p.call
                      AND ti.java_type = mp.parameter_type)
