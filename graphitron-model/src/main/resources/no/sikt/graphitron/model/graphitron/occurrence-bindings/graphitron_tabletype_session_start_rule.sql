-- The table-bound types whose projection reads the session, at depth 0. An inline call is a field of
-- a projection reading a row nested in it from a table-bound object type, its own nesting excepted,
-- as graphitron_occurrence_inline_call states it.
-- A type is a seed where one of its inline calls carries a @condition, its own or an argument's,
-- applied to the call's table or a node id and filling a parameter from the session, as the condition
-- glue it calls then takes the statement's connection; graphitron_tabletype_session_step_rule steps
-- from these. Until the walk's projection units go, the walk decides whether a unit takes the
-- connection by a closure of its own, and the generated compile is all that holds the two together:
-- a lift handing over a connection the unit does not take, or withholding one it does, fails there.
-- DISTINCT, a type making several such calls.
SELECT DISTINCT i.graph_name,
       p.type_name,
       0 AS depth
  FROM graphitron_occurrence_inline_call i
  -- The projection the call is made in, whose type it is.
  JOIN graphitron_occurrence_projection p ON p.graph_name = i.graph_name AND p.coordinate = i.coordinate
 WHERE i.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_occurrence co
                 JOIN graphitron_occurrence_condition cc
                   ON cc.graph_name = co.graph_name AND cc.coordinate = co.coordinate
                 JOIN graphitron_occurrence_binding cb
                   ON cb.graph_name = cc.graph_name AND cb.coordinate = cc.coordinate AND cb.bound = cc.bound
                 JOIN graphitron_occurrence_call_parameter cp
                   ON cp.graph_name = cc.graph_name AND cp.coordinate = cc.coordinate AND cp.call = cc.call
                WHERE co.graph_name = i.graph_name AND co.field_coordinate = i.coordinate
                  AND cp.call_kind = 'CONDITION' AND cp.fill IN ('SESSION', 'SESSION_MEMBER')
                  AND (cb.kind = 'NODE_ID'
                       OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table rb
                                   WHERE rb.graph_name = i.graph_name AND rb.coordinate = i.coordinate
                                     AND rb.bound = cc.bound))))
