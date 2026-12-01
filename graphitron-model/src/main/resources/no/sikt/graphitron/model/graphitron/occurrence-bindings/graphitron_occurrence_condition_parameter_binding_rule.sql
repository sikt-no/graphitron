-- The PARAMETER binding each argument or input field a @condition call's ARGUMENT fill takes hangs
-- its parameter under, read off the fills: graphitron_occurrence_condition_binding_parameter_rule's
-- query with the select list cut to the binding's columns, written first, since the parameter
-- references it. The occurrence-producers stage writes its own calls' from rule files of its own.
SELECT c.graph_name,
       c.landing_coordinate AS coordinate,
       c.coordinate || ' ' || c.call || ' ' || c.position AS bound,
       'PARAMETER' AS kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_parameter c
 WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND c.fill = 'ARGUMENT'
