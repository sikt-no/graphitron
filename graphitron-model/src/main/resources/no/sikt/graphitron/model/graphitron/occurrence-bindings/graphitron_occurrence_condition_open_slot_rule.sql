-- Open slot rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_condition_open_slot, beside the open parameters and before any fill. An
-- element the call sees by type may pair: one with an input type, that no parameter of the pinned
-- method other than a table one is named for, and that no pair's path of the call lands on or
-- inside, a pair at an argument's or input field's own @condition closing the element it is on.
SELECT m.graph_name, m.coordinate, m.call, s.argument_coordinate AS slot_coordinate
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call_argument s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate AND s.call_kind = m.call_kind
  JOIN graphitron_occurrence t ON t.graph_name = s.graph_name AND t.coordinate = s.argument_coordinate
  JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND NOT s.landed
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_declared_parameter p
                     JOIN graphitron_occurrence_call_declared_parameter_class pc
                       ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate AND pc.call = p.call
                      AND pc.position = p.position
                    WHERE p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
                      AND p.parameter_name = t.name AND NOT pc.takes_table)
