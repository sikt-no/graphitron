-- The table-bound types whose projection reads the session, one step at a time. An inline call is a
-- field of a projection reading a row nested in it from a table-bound object type, its own nesting
-- excepted. A type is seeded where one of its inline calls carries a @condition, its own or an
-- argument's, applied to the call's table or a node id and filling a parameter from the session, as
-- the condition glue it calls then takes the statement's connection; and it is marked where one of its
-- inline calls reaches a type graphitron_tabletype_session already holds. The stage clears the graph's
-- rows and writes the rule until a pass adds nothing, so the closure is one plain join per pass; a
-- type the relation already holds is not written again. Until
-- the walk's projection units go, the walk decides whether a unit takes the connection by a closure of
-- its own, and the generated compile is all that holds the two together: a lift handing over a
-- connection the unit does not take, or withholding one it does, fails there.
WITH inline_call (graph_name, coordinate, type_name, callee) AS (
  SELECT p.graph_name, p.coordinate, p.type_name, ft.target_type_name
    FROM graphitron_occurrence_projection p
    JOIN graphitron_occurrence_reader r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_field_target ft
      ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
    JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
    JOIN graphitron_type gt
      ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name AND gt.kind = 'OBJECT'
   WHERE p.graph_name = ?1 AND r.reads = 'NESTED'
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_nesting ns
                      WHERE ns.graph_name = p.graph_name AND ns.coordinate = p.coordinate)
)
SELECT i.graph_name,
       i.type_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM inline_call i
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
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype_session held
                    WHERE held.graph_name = i.graph_name AND held.type_name = i.type_name)
UNION
SELECT i.graph_name,
       i.type_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM inline_call i
  JOIN graphitron_tabletype_session ts ON ts.graph_name = i.graph_name AND ts.type_name = i.callee
 WHERE i.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype_session held
                    WHERE held.graph_name = i.graph_name AND held.type_name = i.type_name)
