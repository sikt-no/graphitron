-- Open slot rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_condition_open_slot, beside the open parameters and before any fill. An
-- element the call sees by type may pair: one with an input type, that no parameter of the pinned
-- method other than a table one is named for, and that no pair's path of the call lands on or
-- inside, a pair at an argument's or input field's own @condition closing the element it is on.
SELECT m.graph_name, m.coordinate, m.call, s.slot_coordinate
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_condition_slot s ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
  JOIN graphitron_occurrence t ON t.graph_name = s.graph_name AND t.coordinate = s.slot_coordinate
  JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND NOT EXISTS (SELECT 1 FROM code_method_parameter p
                    WHERE p.source_name = m.method_source_name AND p.class_name = m.method_class_name
                      AND p.method_name = m.method_name AND p.descriptor = m.method_descriptor
                      AND p.parameter_name = t.name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                                       WHERE pt.graph_name = m.graph_name AND pt.fit <> 'RECORD'
                                         AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                                         AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                                         AND pt.position = p.position))
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                     JOIN graphitron_occurrence lo
                       ON lo.graph_name = l.graph_name AND lo.coordinate = l.landing_coordinate
                    WHERE l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
                      AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
                      AND l.owner = oc.application_owner AND l.call_coordinate = oc.coordinate
                      AND (s.slot_coordinate = m.coordinate
                           OR lo.argument_coordinate = s.slot_coordinate
                           OR lo.coordinate = s.slot_coordinate))
