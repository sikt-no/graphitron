-- One step of the type reach rule, from the types at the depth ?2 binds to the depth ?3 binds: the
-- type a field of a reached type returns and the connection it is unwrapped from, a reached
-- container's members, and a reached member's containers. Query.node's Node members arrive through
-- the interface, as a reached container's members. The stage applies it a depth at a time from the
-- entrances graphitron_type_schema_reach_start_rule states until a step reaches nothing new, which a
-- view cannot state and H2 evaluates badly as a recursive view.
-- The types at the depth above, which this reading has already pruned and merged, are read in each
-- arm. A scalar, an enum or an input type is no type a field is fetched on, and a type already reached
-- at the depth above or nearer is not reached again, so each arm joins the type it reaches to read its
-- kind and asks whether it is held.
SELECT ft.graph_name, ft.target_type_name AS type_name, CAST(?3 AS INT) AS depth
  FROM graphitron_type_schema_reach r
  JOIN graphitron_field_target ft ON ft.graph_name = r.graph_name AND ft.type_name = r.type_name
  JOIN graphitron_type t ON t.graph_name = r.graph_name AND t.type_name = ft.target_type_name
 WHERE r.graph_name = ?1 AND r.depth = ?2 AND (t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_schema_reach held
                    WHERE held.graph_name = r.graph_name AND held.type_name = ft.target_type_name
                      AND held.depth <= ?2)
UNION
SELECT ft.graph_name, ft.wrapper_type_name, CAST(?3 AS INT)
  FROM graphitron_type_schema_reach r
  JOIN graphitron_field_target ft ON ft.graph_name = r.graph_name AND ft.type_name = r.type_name
  JOIN graphitron_type t ON t.graph_name = r.graph_name AND t.type_name = ft.wrapper_type_name
 WHERE r.graph_name = ?1 AND r.depth = ?2 AND (t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_schema_reach held
                    WHERE held.graph_name = r.graph_name AND held.type_name = ft.wrapper_type_name
                      AND held.depth <= ?2)
UNION
SELECT m.graph_name, m.member_type_name, CAST(?3 AS INT)
  FROM graphitron_type_schema_reach r
  JOIN graphitron_type_member m ON m.graph_name = r.graph_name AND m.container_name = r.type_name
  JOIN graphitron_type t ON t.graph_name = r.graph_name AND t.type_name = m.member_type_name
 WHERE r.graph_name = ?1 AND r.depth = ?2 AND (t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_schema_reach held
                    WHERE held.graph_name = r.graph_name AND held.type_name = m.member_type_name
                      AND held.depth <= ?2)
UNION
SELECT m.graph_name, m.container_name, CAST(?3 AS INT)
  FROM graphitron_type_schema_reach r
  JOIN graphitron_type_member m ON m.graph_name = r.graph_name AND m.member_type_name = r.type_name
  JOIN graphitron_type t ON t.graph_name = r.graph_name AND t.type_name = m.container_name
 WHERE r.graph_name = ?1 AND r.depth = ?2 AND (t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_schema_reach held
                    WHERE held.graph_name = r.graph_name AND held.type_name = m.container_name
                      AND held.depth <= ?2)
