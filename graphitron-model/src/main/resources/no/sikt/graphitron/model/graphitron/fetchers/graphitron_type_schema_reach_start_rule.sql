-- The type reach rule's entrances, at depth 0: an operation root, or an entity a federation router
-- enters by its key through _entities, whether or not any field returns it: a table-bound type
-- carrying a @key whose resolvable is not false, the author's or one graphitron mints for a node or an
-- accepting type, the same entities graphitron_result_start_rule hands a row. An authored @key seeds in a
-- graph with no federation @link too, where no router enters it: that keeps a fetcher nothing calls,
-- which is accepted rather than read off the link. A field nothing reaches is one nothing in the
-- schema leads to (Alf, 2026-11-19); graphitron_type_schema_reach_step_rule steps from these.
WITH entrance (graph_name, type_name) AS (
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
)
-- A scalar, an enum or an input type is no type a field is fetched on.
SELECT e.graph_name, e.type_name, 0 AS depth
  FROM entrance e
  JOIN graphitron_type t ON t.graph_name = e.graph_name AND t.type_name = e.type_name
 WHERE e.graph_name = ?1 AND (t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
