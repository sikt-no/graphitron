SELECT t.graph_name,
       t.type_name,
       'AUTHORED' AS origin,
       t.kind,
       t.description,
       s.description_note AS note
  FROM graphql_type t
  -- A type takes the note of the file holding its base definition, the one its description is
  -- read from; a scalar takes none.
  LEFT JOIN graphql_type_declaration d
    ON d.graph_name = t.graph_name AND d.type_name = t.type_name
   AND d.merge_ordinal = 0 AND NOT d.is_extension AND d.kind <> 'SCALAR'
  LEFT JOIN store_graph_source_input s
    ON s.graph_name = d.graph_name AND s.source_name = d.source_name
 WHERE t.graph_name = ?1
