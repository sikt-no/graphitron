-- An argument or input field binds the parameter of a service's, write's or root routine's call of
-- the kind ?3 its value supplies: one row per occurrence and parameter, read off the ARGUMENT fills.
-- One occurrence may bind several parameters, of one call or of several, and a parameter is bound by
-- one occurrence. The binding each row hangs under is written first, from
-- graphitron_occurrence_parameter_binding_rule, this query with the select list cut to the binding's
-- columns.
SELECT c.graph_name,
       c.landing_coordinate AS coordinate,
       c.coordinate AS call_coordinate,
       c.call,
       c.position,
       c.call_kind,
       c.fill,
       'PARAMETER' AS kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_parameter c
 WHERE c.graph_name = ?1 AND c.call_kind = ?3 AND c.fill = 'ARGUMENT'
