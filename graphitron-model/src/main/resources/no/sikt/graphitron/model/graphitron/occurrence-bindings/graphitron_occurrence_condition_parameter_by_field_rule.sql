-- The third by-type step of the manual's @condition reference, staged after the first two into
-- graphitron_occurrence_call_parameter: an open parameter, graphitron_occurrence_condition_open_parameter's,
-- that the steps before it left unbound, no fill they stored for it landing on an open element, takes
-- the one field, one level inside an open input object element, of its name and its type. It reads the
-- open parameter p, that parameter's declaration as the call states it, mp, the open element e and the
-- field t inside it.
SELECT p.graph_name, p.coordinate, p.call, mp.call_kind, p.position, mp.parameter_name, 'ARGUMENT' AS fill,
       t.coordinate AS landing_coordinate, CAST(NULL AS VARCHAR) AS context_key,
       CAST(NULL AS VARCHAR) AS session_member
  FROM graphitron_occurrence_condition_open_parameter p
  JOIN graphitron_occurrence_call_declared_parameter mp
    ON mp.graph_name = p.graph_name AND mp.coordinate = p.coordinate AND mp.call = p.call
   AND mp.position = p.position
  JOIN graphitron_occurrence_call_declared_parameter_class mpc
    ON mpc.graph_name = mp.graph_name AND mpc.coordinate = mp.coordinate AND mpc.call = mp.call
   AND mpc.position = mp.position
  JOIN graphitron_occurrence_condition_open_slot e
    ON e.graph_name = p.graph_name AND e.coordinate = p.coordinate AND e.call = p.call
  JOIN graphitron_occurrence t
    ON t.graph_name = e.graph_name AND t.parent_coordinate = e.slot_coordinate AND t.name = mp.parameter_name
  JOIN graphitron_occurrence_input_type ti
    ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate AND ti.java_type = mpc.declared_class
 WHERE p.graph_name = ?1
   -- The open element is one input object, not a list of them.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_input_type sei
                WHERE sei.graph_name = e.graph_name AND sei.coordinate = e.slot_coordinate
                  AND sei.type_kind = 'INPUT_OBJECT' AND NOT sei.is_list)
   -- Bound by a step before: a fill stored for it landing on an open element.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_parameter b
                     JOIN graphitron_occurrence_condition_open_slot bs
                       ON bs.graph_name = b.graph_name AND bs.coordinate = b.call_coordinate AND bs.call = b.call
                      AND bs.slot_coordinate = b.coordinate
                    WHERE b.graph_name = p.graph_name AND b.call_coordinate = p.coordinate AND b.call = p.call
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
                      AND ui.java_type = mpc.declared_class
                    WHERE f.graph_name = p.graph_name AND f.coordinate = p.coordinate AND f.call = p.call
                      AND u.coordinate <> t.coordinate)
