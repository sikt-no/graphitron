-- Call argument rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_call_argument for the service calls, the kind ?2, once their candidates say
-- which occurrences make one and before the fills weigh them: each argument of the call's field. An
-- argument is landed where a pair of the call's argMapping lands on it or inside it. DISTINCT, an
-- occurrence having several candidates.
SELECT DISTINCT c.graph_name, c.coordinate, c.call_kind, a.coordinate AS argument_coordinate,
       EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                 JOIN graphitron_occurrence lo
                   ON lo.graph_name = l.graph_name AND lo.coordinate = l.landing_coordinate
                WHERE l.graph_name = c.graph_name AND l.coordinate = c.application_coordinate
                  AND l.directive_name = c.application_directive AND l.ordinal = c.application_ordinal
                  AND l.owner = c.application_owner AND l.call_coordinate = c.coordinate
                  AND lo.argument_coordinate = a.coordinate) AS landed
  FROM graphitron_occurrence_call_candidate c
  JOIN graphitron_occurrence a
    ON a.graph_name = c.graph_name AND a.parent_coordinate = c.coordinate AND a.kind = 'FIELD_ARGUMENT'
 WHERE c.graph_name = ?1 AND c.call_kind = ?2
