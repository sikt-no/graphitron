SELECT v.graph_name,
       el.coordinate,
       da.name AS directive_name,
       gd.ordinal,
       m.argument_name
         || COALESCE('.' || CAST(m.argument_index AS VARCHAR), '')
         || COALESCE('.path.' || CAST(m.path_index AS VARCHAR), '') AS owner,
       CASE WHEN m.argument_index IS NULL THEN 'ROOT'
            WHEN m.argument_name = 'path' THEN 'PATH_ELEMENT'
            WHEN m.argument_name = 'fields' THEN 'ORDER_FIELD_PATH'
            WHEN m.argument_name = 'routes' THEN 'ROUTE_PATH' END AS kind,
       en.entry_kind AS element_kind,
       v.source_name,
       v.source_line,
       v.source_column, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT DISTINCT graph_name, source_name, source_line, source_column, argument_name,
               argument_index, path_index
          FROM graphitron_ast_argmapping_pair_entry) m
  JOIN graphql_ast_value_entry v
    ON v.graph_name = m.graph_name AND v.source_name = m.source_name
   AND v.source_line = m.source_line AND v.source_column = m.source_column
  -- The applied argument holding the string, at any depth, and the application it belongs to.
  JOIN graphql_ast_entry arg
    ON arg.graph_name = v.graph_name AND arg.source_name = v.source_name
   AND arg.source_line = v.holder_line AND arg.source_column = v.holder_column
  JOIN graphql_ast_directive_application_entry da
    ON da.graph_name = arg.graph_name AND da.source_name = arg.source_name
   AND da.source_line = arg.parent_line AND da.source_column = arg.parent_column
  JOIN graphql_ast_entry an
    ON an.graph_name = da.graph_name AND an.source_name = da.source_name
   AND an.source_line = da.source_line AND an.source_column = da.source_column
  JOIN graphql_ast_element_entry el
    ON el.graph_name = an.graph_name AND el.source_name = an.source_name
   AND el.source_line = an.parent_line AND el.source_column = an.parent_column
  JOIN graphql_ast_entry en
    ON en.graph_name = el.graph_name AND en.source_name = el.source_name
   AND en.source_line = el.source_line AND en.source_column = el.source_column
  -- The application anchored: where it was written names its element, directive and ordinal.
  JOIN graphql_directive_application gd
    ON gd.graph_name = da.graph_name AND gd.source_name = da.source_name
   AND gd.source_line = da.source_line AND gd.source_column = da.source_column
   AND gd.directive_name = da.name
 -- A method a fields element of an ordering names is refused, SORT_KEY_METHOD, so a mapping written
 -- on it sits nowhere anything reads.
 WHERE m.graph_name = ?1 AND (m.argument_index IS NULL OR m.argument_name <> 'fields' OR m.path_index IS NOT NULL)
