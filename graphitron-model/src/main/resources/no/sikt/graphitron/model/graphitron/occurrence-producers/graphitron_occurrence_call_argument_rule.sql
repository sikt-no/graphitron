-- Call argument rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_call_argument for the service calls, the kind ?2, once their candidates say
-- which occurrences make one and before the fills weigh them: each argument of the call's field. DISTINCT,
-- an occurrence having several candidates.
SELECT DISTINCT c.graph_name, c.coordinate, c.call_kind, a.coordinate AS argument_coordinate
  FROM graphitron_occurrence_call_candidate c
  JOIN graphitron_occurrence a
    ON a.graph_name = c.graph_name AND a.parent_coordinate = c.coordinate AND a.kind = 'FIELD_ARGUMENT'
 WHERE c.graph_name = ?1 AND c.call_kind = ?2
