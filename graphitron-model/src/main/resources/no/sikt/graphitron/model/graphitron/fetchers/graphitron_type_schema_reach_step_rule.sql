-- One step of the type reach rule, from the types at the depth ?2 binds to the depth ?3 binds: the
-- type a field of a reached type returns and the connection it is unwrapped from, and the object types
-- that are a reached container's members, an interface implementing it typing no result. A union or interface is reached where a field returns it and never from a
-- member: no result is typed by a container nothing returns, so it leads to none of its other
-- members. The stage applies it a depth at a time from the entrances
-- graphitron_type_schema_reach_start_rule states until a step reaches nothing new, which a view cannot
-- state and H2 evaluates badly as a recursive view.
-- The types at the depth above, which this reading has already pruned and merged, are read in each
-- arm. A scalar, an enum or an input type is no type a field is fetched on, and a type already reached
-- at the depth above or nearer is not reached again, so each arm reads the kind of
-- the type it reaches and asks whether it is held.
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
 WHERE r.graph_name = ?1 AND r.depth = ?2 AND (m.member_kind = 'OBJECT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_schema_reach held
                    WHERE held.graph_name = r.graph_name AND held.type_name = m.member_type_name
                      AND held.depth <= ?2)
