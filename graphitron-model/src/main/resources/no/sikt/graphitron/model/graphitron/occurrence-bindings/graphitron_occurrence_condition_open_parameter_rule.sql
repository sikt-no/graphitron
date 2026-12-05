-- Open parameter rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_condition_open_parameter, once the condition calls have pinned their methods
-- and before any fill. A parameter of the pinned method by type may pair: named, taking no table, and
-- nothing written, named or keyed for it: no argMapping pair under its @condition names it, no
-- contextArguments key does, and no element the call sees has its name.
SELECT m.graph_name, m.coordinate, m.call, p.position
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence o ON o.graph_name = m.graph_name AND o.coordinate = m.coordinate
  JOIN code_method_parameter p
    ON p.source_name = m.method_source_name AND p.class_name = m.method_class_name
   AND p.method_name = m.method_name AND p.descriptor = m.method_descriptor
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION' AND p.parameter_name IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                    WHERE pt.graph_name = m.graph_name AND pt.fit <> 'RECORD'
                      AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                      AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                      AND pt.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair w
                    WHERE w.graph_name = o.graph_name AND w.coordinate = o.element_coordinate
                      AND w.directive_name = 'condition' AND w.owner = 'condition'
                      AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_context_key k
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate
                      AND k.directive_name = 'condition' AND k.owner = 'condition' AND k.written_once
                      AND k.parameter_name = p.parameter_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_slot e
                     JOIN graphitron_occurrence eo ON eo.graph_name = e.graph_name AND eo.coordinate = e.slot_coordinate
                    WHERE e.graph_name = m.graph_name AND e.coordinate = m.coordinate
                      AND eo.name = p.parameter_name)
