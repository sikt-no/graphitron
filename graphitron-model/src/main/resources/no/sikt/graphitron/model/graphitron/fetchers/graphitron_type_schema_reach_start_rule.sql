-- The type reach rule's entrances, at depth 0: an operation root, or an entity a federation router
-- enters by its key through _entities, whether or not any field returns it: a type with a @table,
-- resolved or not, carrying a @key whose resolvable is not false, the author's or one graphitron mints
-- for a node or an accepting type, the entities graphitron_result_start_rule hands a row where the
-- @table resolves. An authored @key seeds in a
-- graph with no federation @link too, where no router enters it: that keeps a fetcher nothing calls,
-- which is accepted rather than read off the link. A field nothing reaches is one nothing in the
-- schema leads to; graphitron_type_schema_reach_step_rule steps from these.
-- A scalar, an enum or an input type is no type a field is fetched on, so each entrance joins its type
-- to read the kind.
SELECT ro.graph_name, ro.type_name, 0 AS depth
  FROM graphql_root_operation ro
  JOIN graphitron_type t ON t.graph_name = ro.graph_name AND t.type_name = ro.type_name
 WHERE ro.graph_name = ?1 AND (t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
UNION
SELECT da.graph_name, da.coordinate, 0
  FROM graphitron_directive_application da
  JOIN graphitron_table_shaped_type b
    ON b.graph_name = ?1 AND b.graph_name = da.graph_name AND b.type_name = da.coordinate
  JOIN graphitron_type t ON t.graph_name = da.graph_name AND t.type_name = da.coordinate
 WHERE da.graph_name = ?1 AND (da.directive_name = 'key' AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION')
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_arg a
                    WHERE a.graph_name = da.graph_name AND a.coordinate = da.coordinate
                      AND a.directive_name = da.directive_name AND a.ordinal = da.ordinal
                      AND a.directive_argument_name = 'resolvable' AND a.value_sdl = 'false'))
