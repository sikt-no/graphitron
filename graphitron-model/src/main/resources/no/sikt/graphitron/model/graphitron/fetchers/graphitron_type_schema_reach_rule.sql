-- One round of the type reach rule: the roots, and one step from what this reading has already
-- reached. A field nothing reaches is one nothing in the schema leads to (Alf, 2026-11-19): its type
-- is no root and no field of a reached type returns it, itself or as a member of a union or interface
-- it returns. The fill merges the round until nothing changes, as the results' does, which a view
-- cannot state and H2 evaluates badly as a recursive view.
-- One round of the type reach rule: the roots, and one step from what this reading has already
-- reached. A field nothing reaches is one nothing in the schema leads to (Alf, 2026-11-19): its type
-- is no root and no field of a reached type returns it, itself or as a member of a union or interface
-- it returns. The fill merges the round until nothing changes, as the results' does, which a view
-- cannot state and H2 evaluates badly as a recursive view.
WITH
-- The types this reading has reached so far, marked with the reading's own instant. A row only an
-- earlier reading reached is no step: the sweep removes it. In a reading's first round none carries
-- the instant yet, so that round is the roots' alone.
reached (graph_name, type_name) AS (
  SELECT x.graph_name, x.type_name
    FROM graphitron_type_schema_reach x
    JOIN store_graph g ON g.graph_name = x.graph_name AND g.last_captured = x.touched_at
 WHERE x.graph_name = ?1
),
-- The entrances, what is reached, and one step from it: the type a field of a reached type returns
-- and the connection it is unwrapped from, a reached container's members, and a reached member's
-- containers. An entrance is an operation root, or an entity a federation router enters by its key
-- through _entities, whether or not any field returns it: a table-bound type carrying a @key whose
-- resolvable is not false, the author's or one graphitron mints for a node or an accepting type, the
-- same entities graphitron_result_rule hands a row.
-- Query.node's Node members arrive through the interface, as a reached container's members. An
-- authored @key seeds in a graph with no federation @link too, where no router enters it: that keeps a
-- fetcher nothing calls, which is accepted rather than read off the link.
step (graph_name, type_name) AS (
  SELECT ro.graph_name, ro.type_name FROM graphql_root_operation ro
 WHERE ro.graph_name = ?1
  UNION
  SELECT da.graph_name, da.coordinate
    FROM graphitron_directive_application da
    JOIN graphitron_tabletype b ON b.graph_name = da.graph_name AND b.type_name = da.coordinate
   WHERE da.graph_name = ?1 AND (da.directive_name = 'key'
     AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_arg a
                      WHERE a.graph_name = da.graph_name AND a.coordinate = da.coordinate
                        AND a.directive_name = da.directive_name AND a.ordinal = da.ordinal
                        AND a.directive_argument_name = 'resolvable' AND a.value_sdl = 'false'))
  UNION
  SELECT r.graph_name, r.type_name FROM reached r
 WHERE r.graph_name = ?1
  UNION
  SELECT ft.graph_name, ft.target_type_name
    FROM reached r
    JOIN graphitron_field_target ft ON ft.graph_name = r.graph_name AND ft.type_name = r.type_name
 WHERE r.graph_name = ?1
  UNION
  SELECT ft.graph_name, ft.wrapper_type_name
    FROM reached r
    JOIN graphitron_field_target ft ON ft.graph_name = r.graph_name AND ft.type_name = r.type_name
   WHERE r.graph_name = ?1 AND (ft.wrapper_type_name IS NOT NULL)
  UNION
  SELECT m.graph_name, m.member_type_name
    FROM reached r
    JOIN graphitron_type_member m ON m.graph_name = r.graph_name AND m.container_name = r.type_name
 WHERE r.graph_name = ?1
  UNION
  SELECT m.graph_name, m.container_name
    FROM reached r
    JOIN graphitron_type_member m ON m.graph_name = r.graph_name AND m.member_type_name = r.type_name
 WHERE r.graph_name = ?1
)
-- A scalar, an enum or an input type is no type a field is fetched on.
SELECT s.graph_name, s.type_name
  FROM step s
  JOIN graphitron_type t ON t.graph_name = s.graph_name AND t.type_name = s.type_name
 WHERE s.graph_name = ?1 AND (t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
