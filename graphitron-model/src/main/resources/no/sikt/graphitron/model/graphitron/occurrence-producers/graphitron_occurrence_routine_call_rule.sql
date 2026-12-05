-- Routine call rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call.
-- A root @routine is a call: the routine's generated method, taking each of its parameters. A child
-- @routine is a step of its load's path, not a call, and states its parameters on the step. It pins
-- no method, so its call is its producer's own, stated directly.
-- The call comes from the field's first @routine, the one the producer calls, and names no code
-- reference: the application takes its argMapping as its own, which is what its pairs are written
-- under.
SELECT pr.graph_name,
       pr.coordinate,
       'producer' AS call,
       'ROUTINE' AS call_kind,
       d.coordinate AS application_coordinate,
       d.directive_name AS application_directive,
       d.ordinal AS application_ordinal,
       'argMapping' AS application_owner
  FROM graphitron_occurrence_producer_routine pr
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = pr.graph_name AND p.coordinate = pr.coordinate AND p.start = 'ROOT'
  JOIN graphitron_occurrence o ON o.graph_name = pr.graph_name AND o.coordinate = pr.coordinate
  JOIN graphitron_directive_application d
    ON d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
   AND d.directive_name = 'routine'
   AND d.ordinal = (SELECT MIN(d2.ordinal) FROM graphitron_directive_application d2
                     WHERE d2.graph_name = d.graph_name AND d2.coordinate = d.coordinate
                       AND d2.directive_name = 'routine')
 WHERE pr.graph_name = ?1
