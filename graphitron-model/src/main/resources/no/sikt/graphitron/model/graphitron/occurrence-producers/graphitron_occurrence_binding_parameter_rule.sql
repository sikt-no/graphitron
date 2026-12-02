-- An argument or input field binds the parameter of a service's, write's or root routine's call of
-- the kind ?2 its value supplies: one row per occurrence and parameter, read off the ARGUMENT fills.
-- One occurrence may bind several parameters, of one call or of several, and a parameter is bound by
-- one occurrence. The binding each row hangs under is derived from these rows once staged.
SELECT c.graph_name,
       c.landing_coordinate AS coordinate,
       c.coordinate AS call_coordinate,
       c.call,
       c.position,
       c.call_kind,
       c.fill,
       'PARAMETER' AS kind
  FROM graphitron_occurrence_call_parameter c
 WHERE c.graph_name = ?1 AND c.call_kind = ?2 AND c.fill = 'ARGUMENT'
