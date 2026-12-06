-- Open parameter rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_condition_open_parameter, once the condition calls have pinned their methods
-- and before any fill. A declared parameter of the call by type may pair: named, taking no table, and
-- nothing written, named or keyed for it: no argMapping pair under its @condition names it, no
-- contextArguments key does, and no element the call sees has its name.
SELECT m.graph_name, m.coordinate, m.call, p.position
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION' AND p.parameter_name IS NOT NULL
   AND NOT p.takes_table
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair w
                    WHERE w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
                      AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
                      AND w.owner = oc.application_owner
                      AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_context_key k
                    WHERE k.graph_name = oc.graph_name AND k.coordinate = oc.application_coordinate
                      AND k.directive_name = oc.application_directive AND k.ordinal = oc.application_ordinal
                      AND k.owner = oc.application_owner AND k.written_once
                      AND k.parameter_name = p.parameter_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_argument e
                     JOIN graphitron_occurrence eo
                       ON eo.graph_name = e.graph_name AND eo.coordinate = e.argument_coordinate
                    WHERE e.graph_name = m.graph_name AND e.coordinate = m.coordinate
                      AND e.call_kind = m.call_kind AND eo.name = p.parameter_name)
