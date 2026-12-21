-- One step of the published types, from the types at the depth ?2 binds to the depth ?3 binds: the
-- type a field, an input field or an argument of a published type names. The stage applies it a depth
-- at a time from the types graphitron_type_published_start_rule states until a step reaches nothing
-- new, so a support type one published type references, and a support type that one references in
-- turn, publish, and one nothing published references is withheld.
-- No arm follows a union's members or an interface's implementations: every type the bundled
-- vocabulary declares is an input or an enum, so a membership never leads to one.
-- A type already published at the depth above or nearer is not reached again, so each arm asks
-- whether it is held, and joins graphitron_type so it reaches only a type the graph has.
SELECT f.graph_name, f.named_type AS type_name, CAST(?3 AS INT) AS depth
  FROM graphitron_type_published p
  JOIN graphitron_field f ON f.graph_name = p.graph_name AND f.type_name = p.type_name
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
 WHERE p.graph_name = ?1 AND p.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_published held
                    WHERE held.graph_name = p.graph_name AND held.type_name = f.named_type
                      AND held.depth <= ?2)
UNION
SELECT a.graph_name, a.named_type, CAST(?3 AS INT)
  FROM graphitron_type_published p
  JOIN graphitron_argument a ON a.graph_name = p.graph_name AND a.type_name = p.type_name
  JOIN graphitron_type t ON t.graph_name = a.graph_name AND t.type_name = a.named_type
 WHERE p.graph_name = ?1 AND p.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_published held
                    WHERE held.graph_name = p.graph_name AND held.type_name = a.named_type
                      AND held.depth <= ?2)
