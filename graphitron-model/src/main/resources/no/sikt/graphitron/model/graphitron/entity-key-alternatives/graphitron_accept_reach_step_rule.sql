-- One step of the reach rule, from the types at the depth ?2 binds to the depth ?3 binds: the object,
-- interface or union type a field of a type reached at the depth above returns, unless the field is
-- one @asConnection expands or the type a connection type, and the members of an interface or union
-- reached there. The stage applies it a depth at a time from the accepting types
-- graphitron_accept_reach_start_rule states until a step reaches nothing new. A type already reached
-- from the same accepting type at the depth above or nearer is not reached again, which ends a cycle
-- through the types.
SELECT r.graph_name, r.accept_type, ft.target_type_name AS type_name, CAST(?3 AS INT) AS depth
  FROM graphitron_accept_reach r
  JOIN graphitron_field_target ft ON ft.graph_name = r.graph_name AND ft.type_name = r.type_name
  JOIN graphitron_type t
    ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
   AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION')
 WHERE r.graph_name = ?1 AND r.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_connection_carrier cc
                    WHERE cc.graph_name = ft.graph_name AND cc.type_name = ft.type_name
                      AND cc.field_name = ft.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_connection c
                    WHERE c.graph_name = ft.graph_name AND c.type_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_accept_reach held
                    WHERE held.graph_name = r.graph_name AND held.accept_type = r.accept_type
                      AND held.type_name = ft.target_type_name AND held.depth <= ?2)
UNION
SELECT r.graph_name, r.accept_type, m.member_type_name, CAST(?3 AS INT)
  FROM graphitron_accept_reach r
  JOIN graphitron_type_member m ON m.graph_name = r.graph_name AND m.container_name = r.type_name
 WHERE r.graph_name = ?1 AND r.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_accept_reach held
                    WHERE held.graph_name = r.graph_name AND held.accept_type = r.accept_type
                      AND held.type_name = m.member_type_name AND held.depth <= ?2)
