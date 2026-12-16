-- Filled-twice rule: the PARAMETER_FILLED_TWICE rows the occurrence-producers stage writes into
-- graphitron_occurrence_call_parameter_defect, before the service calls' fills, which leave such a
-- parameter unfilled. A pair names a parameter once and lands at most once under a call, so two
-- written fills for one parameter of a pinned service call are a context key and a pair binding it to
-- $session or landing for it, the key and the pair being one row of graphitron_call_written_parameter.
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
  JOIN graphitron_call_written_parameter w
    ON w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
   AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
   AND w.owner = oc.application_owner AND w.parameter_name = p.parameter_name
 WHERE m.graph_name = ?1 AND m.call_kind = 'SERVICE' AND w.context_key IS NOT NULL
   AND (w.bound_to = '$session' OR LEFT(w.bound_to, 9) = '$session.'
        OR EXISTS (SELECT 1 FROM graphitron_argmapping_landing_occurrence l
                    WHERE l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
                      AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
                      AND l.owner = oc.application_owner AND l.target_kind = 'NAME'
                      AND l.target_name = p.parameter_name AND l.call_coordinate = oc.coordinate))
