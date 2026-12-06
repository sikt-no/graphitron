-- The import elements the graph's authored link writes, each at its place in the link's import list.
SELECT l.graph_name, v.position AS ordinal, i.source_name, i.source_line, i.source_column
  FROM graphitron_federation_link l
  JOIN graphql_ast_applied_argument_entry a
    ON a.graph_name = l.graph_name AND a.source_name = l.source_name
   AND a.parent_line = l.source_line AND a.parent_column = l.source_column
   AND a.name = 'import'
  JOIN graphql_ast_value_entry v
    ON v.graph_name = a.graph_name AND v.source_name = a.source_name
   AND v.holder_line = a.source_line AND v.holder_column = a.source_column
  JOIN graphitron_ast_link_import_entry i
    ON i.graph_name = v.graph_name AND i.source_name = v.source_name
   AND i.source_line = v.source_line AND i.source_column = v.source_column
 WHERE l.graph_name = ?1 AND (l.origin = 'AUTHORED')
