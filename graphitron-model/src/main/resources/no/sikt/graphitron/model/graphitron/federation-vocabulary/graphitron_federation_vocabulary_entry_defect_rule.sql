-- The defects the federation-vocabulary stage raises, off graphitron_type once its federation types
-- have joined the ones macro expansion wrote.
-- Two types whose names differ only in case, among the types the generator writes a file for, which
-- is every kind but a scalar and includes what a macro minted. On a filesystem that folds case the
-- two files are one, and neither name is the right one to keep. Reported at each authored type's
-- base declaration; a minted type has none, and its authored sibling carries the row. The detail
-- names a sibling, the first by name where there are several, the rest being rows of their own.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'TYPE_NAME_CASE_COLLISION' AS code,
       (SELECT MIN(o.type_name) FROM graphitron_type o
         WHERE o.graph_name = g.graph_name AND o.type_name_folded = g.type_name_folded
           AND o.kind <> 'SCALAR' AND o.type_name <> g.type_name) AS detail, 'federation-vocabulary' AS stage
  FROM graphitron_type g
  JOIN graphql_type_declaration d
    ON d.graph_name = g.graph_name AND d.type_name = g.type_name AND NOT d.is_extension
 WHERE g.graph_name = ?1 AND (g.kind <> 'SCALAR'
   AND EXISTS (SELECT 1 FROM graphitron_type o
                WHERE o.graph_name = g.graph_name AND o.type_name_folded = g.type_name_folded
                  AND o.kind <> 'SCALAR' AND o.type_name <> g.type_name))
UNION ALL
-- A type the expansion would mint that the author declared instead, judged here because this stage
-- is the last to write graphitron_type, whose authored rows are the declaration. The declaration stands and the
-- mint stands down, so the declaration is checked against what each position owes: the Relay
-- specification's shape where it states one, graphitron's own where none does, nothing where the
-- position is optional, and at the edges, the node and the nodes where declared the carrier's own
-- edge and items, so a declared connection pages what its carrier pages. Raised at each @asConnection asking for the type, one row per carrier naming
-- the first shortfall by name. A name the applications contest is MINTED_NAME_CONTESTED's.
SELECT s.graph_name, c.source_name, c.source_line, c.source_column,
       'MINTED_TYPE_DECLARED_SHORT' AS code, MIN(s.detail) AS detail,
       'federation-vocabulary' AS stage
  FROM (SELECT t.graph_name, t.carrier_coordinate, t.type_name || ' is not an object type' AS detail
          FROM graphitron_type_minted_candidate t
          -- The author's declaration, as the anchor holds it: a type the mint stood down to.
          JOIN graphitron_type d
            ON d.graph_name = t.graph_name AND d.type_name = t.type_name AND d.origin = 'AUTHORED'
         WHERE d.kind <> 'OBJECT'
           AND NOT EXISTS (SELECT 1 FROM graphitron_minted_conflict m
                            WHERE m.graph_name = t.graph_name AND m.coordinate = t.type_name)
        UNION
        SELECT t.graph_name, t.carrier_coordinate,
               CASE WHEN df.field_name IS NULL THEN t.type_name || ' lacks ' || f.field_name
                    WHEN p.carrier_typed
                     AND (f.named_type <> df.named_type OR f.list_depth <> df.list_depth
                         OR (df.non_null AND NOT f.non_null)
                         OR COALESCE(df.item_non_null AND NOT f.item_non_null, FALSE))
                      THEN f.coordinate || ' is not ' || f.type_sdl
                    ELSE f.coordinate || ' is not ' || COALESCE(p.shape_text, f.type_sdl) END
          FROM graphitron_type_minted_candidate t
          JOIN graphitron_type d
            ON d.graph_name = t.graph_name AND d.type_name = t.type_name AND d.origin = 'AUTHORED'
           AND d.kind = 'OBJECT'
          JOIN graphitron_field_minted_candidate f
            ON f.graph_name = t.graph_name AND f.type_name = t.type_name
           AND f.carrier_coordinate = t.carrier_coordinate AND f.arm = t.arm
          JOIN graphitron_connection_position p
            ON p.position = f.position AND (p.requirement <> 'OPTIONAL' OR p.carrier_typed)
          -- Its fields as the anchor holds them: no machinery field is minted on a type the author
          -- declared.
          LEFT JOIN graphitron_field df
            ON df.graph_name = f.graph_name AND df.type_name = f.type_name
           AND df.field_name = f.field_name
         WHERE NOT EXISTS (SELECT 1 FROM graphitron_minted_conflict m
                            WHERE m.graph_name = t.graph_name AND m.coordinate = t.type_name)
           AND NOT EXISTS (SELECT 1 FROM graphitron_minted_conflict m
                            WHERE m.graph_name = f.graph_name AND m.coordinate = f.coordinate)
           -- Missing, or of another shape: a column the position leaves free compares as NULL and
           -- decides nothing.
           AND (df.field_name IS NULL AND p.requirement <> 'OPTIONAL'
                OR CASE WHEN p.requirement = 'GRAPHITRON' THEN f.named_type ELSE p.named_type END
                     <> df.named_type
                OR CASE WHEN p.requirement = 'GRAPHITRON' THEN f.list_depth ELSE p.list_depth END
                     <> df.list_depth
                OR (CASE WHEN p.requirement = 'GRAPHITRON' THEN f.non_null ELSE p.requires_non_null END = TRUE
                    AND NOT df.non_null)
                -- Where the position holds what the carrier pages, declared: its type and list
                -- depth, and non-null, outside or on its items, only where the mint is, a nullable
                -- declaration over non-null items being safe. An optional position is judged only
                -- where it is declared.
                OR (p.carrier_typed
                    AND (f.named_type <> df.named_type OR f.list_depth <> df.list_depth
                        OR (df.non_null AND NOT f.non_null)
                        OR COALESCE(df.item_non_null AND NOT f.item_non_null, FALSE))))) s
  JOIN graphitron_connection_carrier c
    ON c.graph_name = s.graph_name AND c.coordinate = s.carrier_coordinate
 WHERE s.graph_name = ?1
 GROUP BY s.graph_name, c.source_name, c.source_line, c.source_column
UNION ALL
-- An output field whose @field(name:) starts with $ and is no sigil graphitron knows, at that
-- @field: a member or column name never starts with $, so the name can never resolve. $errors, the
-- one sigil left, is inert and draws its own warning; $source, which once bound a payload's data
-- field to the producer's value, is retired, the data field binding that value without it. The
-- detail is the name as written.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'FIELD_NAME_SIGIL_UNKNOWN' AS code, f.bound_name AS detail, 'federation-vocabulary' AS stage
  FROM graphitron_field f
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.type_name AND t.kind IN ('OBJECT', 'INTERFACE')
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = f.graph_name AND da.coordinate = f.coordinate
   AND da.directive_name = 'field'
 WHERE f.graph_name = ?1 AND (LEFT(f.bound_name, 1) = '$' AND f.bound_name <> '$errors')
