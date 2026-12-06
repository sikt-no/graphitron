-- Filled-twice rule: the PARAMETER_FILLED_TWICE rows the occurrence-producers stage writes into
-- graphitron_occurrence_call_parameter_defect, before the service calls' fills, which leave such a
-- parameter unfilled. A pair names a parameter once and lands at most once under a call, so two
-- written fills for one parameter of a pinned service call are a context key and a pair binding it to
-- $session or landing for it.
SELECT m.graph_name,
       m.coordinate,
       m.call,
       m.call_kind,
       p.position,
       p.parameter_name,
       'PARAMETER_FILLED_TWICE' AS code
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_call_context_key k
    ON k.graph_name = oc.graph_name AND k.coordinate = oc.application_coordinate
   AND k.directive_name = oc.application_directive AND k.ordinal = oc.application_ordinal
   AND k.owner = oc.application_owner AND k.parameter_name = p.parameter_name AND k.written_once
 WHERE m.graph_name = ?1 AND m.call_kind = 'SERVICE'
   AND (EXISTS (SELECT 1 FROM graphitron_argmapping_pair w
                 WHERE w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
                   AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
                   AND w.owner = oc.application_owner AND w.target_kind = 'NAME'
                   AND w.target_name = p.parameter_name
                   AND (w.bound_to = '$session' OR w.bound_to LIKE '$session.%'))
        OR EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    WHERE l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
                      AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
                      AND l.owner = oc.application_owner AND l.target_kind = 'NAME'
                      AND l.target_name = p.parameter_name AND l.call_coordinate = oc.coordinate))
