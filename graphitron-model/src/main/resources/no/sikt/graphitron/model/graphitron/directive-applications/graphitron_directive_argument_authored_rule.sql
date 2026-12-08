-- The arguments of every directive a document defines, as the document declares them.
SELECT a.graph_name,
       a.directive_name,
       a.argument_name,
       'AUTHORED' AS origin,
       a.ordinal,
       a.type_sdl,
       a.named_type,
       a.is_list,
       a.item_non_null,
       a.default_value_sdl,
       a.description
  FROM graphql_directive_argument a
 WHERE a.graph_name = ?1
