-- The node types publishing their wire type id: resolvable, in a graph composing @nodeType, after
-- every @nodeType the author wrote on the type, which the emitted registry refuses.
SELECT t.graph_name,
       t.type_name AS coordinate,
       'nodeType' AS directive_name,
       CAST((SELECT COUNT(*) FROM graphql_directive_application d
              WHERE d.graph_name = t.graph_name AND d.coordinate = t.type_name
                AND d.directive_name = 'nodeType') AS INT) AS ordinal
  FROM graphitron_node t
  JOIN graphitron_element e ON e.graph_name = t.graph_name AND e.coordinate = t.type_name
 WHERE t.graph_name = ?1 AND (t.resolvable
   AND EXISTS (SELECT 1 FROM graphitron_ast_compose_directive_entry c
                WHERE c.graph_name = ?1 AND c.directive_name = '@nodeType'))
