-- A type carrying @node and no @table that a @construct returns is a node whose value the construct
-- builds. Its type id is the one its first @node declares, else its own name: there is no class to
-- publish one. It is never resolvable, having no table to fetch it from, whatever its @node writes;
-- a resolvable: true written on one is NODE_CONSTRUCTED_RESOLVABLE. The @table read is the written
-- application, so a @table that binds no table makes no constructed node either.
SELECT ct.graph_name,
       ct.type_name,
       COALESCE(ne.type_id, ct.type_name) AS type_id,
       CASE WHEN ne.type_id IS NOT NULL THEN 'SDL_DECLARED' ELSE 'TYPE_NAME' END AS type_id_origin,
       FALSE AS resolvable,
       'CONSTRUCTED' AS backing
  FROM graphitron_constructed_type ct
  JOIN graphql_directive_application a
    ON a.graph_name = ct.graph_name AND a.coordinate = ct.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
  LEFT JOIN graphitron_ast_node_entry ne
    ON ne.graph_name = a.graph_name AND ne.source_name = a.source_name
   AND ne.source_line = a.source_line AND ne.source_column = a.source_column
 WHERE ct.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application t
                    WHERE t.graph_name = ct.graph_name AND t.coordinate = ct.type_name
                      AND t.directive_name = 'table')
