-- The PARAMETER binding each argument or input field a service's, write's or root routine's call of
-- the kind ?3 takes hangs its parameter under, read off the ARGUMENT fills:
-- graphitron_occurrence_binding_parameter_rule's query with the select list cut to the binding's
-- columns, written first, since the parameter references it.
SELECT c.graph_name,
       c.landing_coordinate AS coordinate,
       c.coordinate || ' ' || c.call || ' ' || c.position AS bound,
       'PARAMETER' AS kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_parameter c
 WHERE c.graph_name = ?1 AND c.call_kind = ?3 AND c.fill = 'ARGUMENT'
