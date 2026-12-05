-- Write call rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call.
-- A write is a call as a service is: its body is a method graphitron could extract, binding the
-- field's arguments. It pins no method, so its call is its producer's own, stated directly.
-- The call comes from the field's @mutation, which writes no code reference and no argMapping.
SELECT w.graph_name,
       w.coordinate,
       'producer' AS call,
       'WRITE' AS call_kind,
       d.coordinate AS application_coordinate,
       d.directive_name AS application_directive,
       d.ordinal AS application_ordinal,
       CAST(NULL AS VARCHAR) AS application_owner
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphitron_directive_application d
    ON d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
   AND d.directive_name = 'mutation' AND d.ordinal = 0
 WHERE w.graph_name = ?1
