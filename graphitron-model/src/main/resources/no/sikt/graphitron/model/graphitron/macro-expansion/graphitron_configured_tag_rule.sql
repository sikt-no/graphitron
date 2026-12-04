-- The tags a file's configuration applies to the elements declared in it, numbered after every tag
-- the author wrote on the element, in the order of the sites the tags come from: one site at its own
-- position, a union's sites at their merge ordinals.
-- A field or an input field, declared at one site, takes the tag of its file unless it carries one.
SELECT e.graph_name, e.coordinate,
       CAST((SELECT COUNT(*) FROM graphql_directive_application d
              WHERE d.graph_name = e.graph_name AND d.coordinate = e.coordinate
                AND d.directive_name = 'tag') AS INT) AS ordinal,
       '"' || s.tag || '"' AS value_sdl
  FROM graphql_field f
  JOIN store_graph_source_input s ON s.graph_name = f.graph_name AND s.source_name = f.source_name
  JOIN graphitron_element e
    ON e.graph_name = f.graph_name AND e.coordinate = f.type_name || '.' || f.field_name
 WHERE f.graph_name = ?1 AND s.tag IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = f.graph_name
                      AND d.coordinate = f.type_name || '.' || f.field_name
                      AND d.directive_name = 'tag')
UNION ALL
SELECT e.graph_name, e.coordinate,
       CAST((SELECT COUNT(*) FROM graphql_directive_application d
              WHERE d.graph_name = e.graph_name AND d.coordinate = e.coordinate
                AND d.directive_name = 'tag') AS INT),
       '"' || s.tag || '"'
  FROM graphql_argument a
  JOIN store_graph_source_input s ON s.graph_name = a.graph_name AND s.source_name = a.source_name
  JOIN graphitron_element e
    ON e.graph_name = a.graph_name
   AND e.coordinate = a.type_name || '.' || a.field_name || '(' || a.argument_name || ':)'
 WHERE a.graph_name = ?1 AND s.tag IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = a.graph_name
                      AND d.coordinate = a.type_name || '.' || a.field_name
                                         || '(' || a.argument_name || ':)'
                      AND d.directive_name = 'tag')
UNION ALL
SELECT e.graph_name, e.coordinate,
       CAST((SELECT COUNT(*) FROM graphql_directive_application d
              WHERE d.graph_name = e.graph_name AND d.coordinate = e.coordinate
                AND d.directive_name = 'tag') AS INT),
       '"' || s.tag || '"'
  FROM graphql_enum_value v
  JOIN store_graph_source_input s ON s.graph_name = v.graph_name AND s.source_name = v.source_name
  JOIN graphitron_element e
    ON e.graph_name = v.graph_name AND e.coordinate = v.type_name || '.' || v.value_name
 WHERE v.graph_name = ?1 AND s.tag IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = v.graph_name
                      AND d.coordinate = v.type_name || '.' || v.value_name
                      AND d.directive_name = 'tag')
UNION ALL
-- A union is tagged per declaration site, each site taking the tag of its own file unless the site
-- carries one, so a union declared in two tagged files carries both.
SELECT e.graph_name, e.coordinate,
       CAST((SELECT COUNT(*) FROM graphql_directive_application d
              WHERE d.graph_name = e.graph_name AND d.coordinate = e.coordinate
                AND d.directive_name = 'tag') AS INT) + t.merge_ordinal,
       '"' || s.tag || '"'
  FROM graphql_type_declaration t
  JOIN store_graph_source_input s ON s.graph_name = t.graph_name AND s.source_name = t.source_name
  JOIN graphitron_element e ON e.graph_name = t.graph_name AND e.coordinate = t.type_name
 WHERE t.graph_name = ?1 AND t.kind = 'UNION' AND s.tag IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphql_ast_entry x
                     JOIN graphql_ast_directive_application_entry a
                       ON a.graph_name = x.graph_name AND a.source_name = x.source_name
                      AND a.source_line = x.source_line AND a.source_column = x.source_column
                    WHERE x.graph_name = t.graph_name AND x.source_name = t.source_name
                      AND x.parent_line = t.source_line AND x.parent_column = t.source_column
                      AND a.name = 'tag')
