SELECT a.graph_name,
       a.directive_name,
       a.argument_name,
       a.ordinal,
       a.type_sdl,
       a.named_type,
       a.non_null,
       a.is_list,
       a.item_non_null,
       a.default_value_sdl,
       a.description, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_argument a
 WHERE a.graph_name = ?1
UNION ALL
-- A federation argument's type is the specification's name, which the graph may see under another.
SELECT f.graph_name,
       SUBSTRING(f.local_name FROM 2) AS directive_name,
       a.argument_name,
       a.ordinal,
       REPLACE(a.type_sdl, a.named_type, COALESCE(t.local_name, a.named_type)) AS type_sdl,
       COALESCE(t.local_name, a.named_type) AS named_type,
       a.non_null,
       a.is_list,
       a.item_non_null,
       a.default_value_sdl,
       a.description, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_federation_definition f
  JOIN federation_version_directive_argument a
    ON a.source_name = f.source_name AND a.version = f.version AND a.name = f.name
  LEFT JOIN graphitron_federation_definition t
    ON t.graph_name = f.graph_name AND t.name = a.named_type AND t.kind <> 'DIRECTIVE'
 WHERE f.graph_name = ?1 AND (f.kind = 'DIRECTIVE'
   AND NOT EXISTS (SELECT 1 FROM graphql_directive g
                    WHERE g.graph_name = f.graph_name
                      AND g.directive_name = SUBSTRING(f.local_name FROM 2)))
