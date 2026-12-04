-- Every writing of a parameter's context key, by a $context pair or a contextArguments element. A
-- parameter written once is the one its call fills; one written twice, by two elements or by an
-- element and a pair, fills nothing and is CONTEXT_KEY_DUPLICATE at each place it was written. The
-- writings are a derived table, read again for the other writing of each.
SELECT w.graph_name,
       w.coordinate,
       w.directive_name,
       w.ordinal,
       w.owner,
       w.parameter_name,
       w.context_key,
       w.origin,
       w.source_name,
       w.origin_line,
       w.origin_column,
       w.origin_position,
       NOT EXISTS (SELECT 1
                     FROM (
                       -- The writings below, again.
                       SELECT p.graph_name, s.coordinate, s.directive_name, s.ordinal, s.owner, p.target_name,
                              SUBSTRING(p.bound_to, 10), 'PAIR', p.source_name, p.source_line, p.source_column, p.position
                         FROM graphitron_ast_argmapping_pair_entry p
                         JOIN graphitron_argmapping_site s
                           ON s.graph_name = p.graph_name AND s.source_name = p.source_name
                          AND s.source_line = p.source_line AND s.source_column = p.source_column
                        WHERE p.graph_name = ?1 AND (p.target_kind = 'NAME' AND LEFT(p.bound_to, 9) = '$context.'
                          AND CHAR_LENGTH(p.bound_to) > 9 AND POSITION('.' IN SUBSTRING(p.bound_to, 10)) = 0
                          AND EXISTS (SELECT 1 FROM graphitron_code_reference r
                                       WHERE r.graph_name = s.graph_name AND r.coordinate = s.coordinate
                                         AND r.directive_name = s.directive_name AND r.ordinal = s.ordinal
                                         AND r.owner = s.owner))
                       UNION ALL
                       SELECT v.graph_name, r.coordinate, r.directive_name, r.ordinal, r.owner, v.written_text,
                              v.written_text, 'CONTEXT_ARGUMENTS', v.source_name, v.source_line, v.source_column,
                              COALESCE(v.position, 0)
                         FROM graphql_ast_applied_argument_entry a
                         JOIN graphql_ast_directive_application_entry da
                           ON da.graph_name = a.graph_name AND da.source_name = a.source_name
                          AND da.source_line = a.parent_line AND da.source_column = a.parent_column
                         JOIN graphql_ast_value_entry v
                           ON v.graph_name = a.graph_name AND v.source_name = a.source_name
                          AND v.holder_line = a.source_line AND v.holder_column = a.source_column
                          AND v.kind = 'STRING'
                         JOIN graphql_ast_applied_argument_entry ra
                           ON ra.graph_name = a.graph_name AND ra.source_name = a.source_name
                          AND ra.parent_line = a.parent_line AND ra.parent_column = a.parent_column
                         JOIN graphql_ast_value_entry rv
                           ON rv.graph_name = ra.graph_name AND rv.source_name = ra.source_name
                          AND rv.holder_line = ra.source_line AND rv.holder_column = ra.source_column
                          AND rv.parent_line IS NULL
                         JOIN graphitron_code_reference r
                           ON r.graph_name = rv.graph_name AND r.source_name = rv.source_name
                          AND r.source_line = rv.source_line AND r.source_column = rv.source_column
                        WHERE a.graph_name = ?1 AND (a.name = 'contextArguments' AND da.name IN ('service', 'condition'))
                          ) d (graph_name, coordinate, directive_name, ordinal, owner, parameter_name,
                               context_key, origin, source_name, origin_line, origin_column,
                               origin_position)
                    WHERE d.graph_name = w.graph_name AND d.coordinate = w.coordinate
                      AND d.directive_name = w.directive_name AND d.ordinal = w.ordinal
                      AND d.owner = w.owner AND d.parameter_name = w.parameter_name
                      AND (d.origin_line <> w.origin_line OR d.origin_column <> w.origin_column
                           OR d.origin_position <> w.origin_position)) AS written_once
  FROM (
      -- A $context pair names its parameter on the left and its key after the dot, exactly one name.
      -- Its call is the code reference its string is a field of, which shares the mapping's key; a
      -- mapping with none, a @routine's, has no call to fill here and is refused where the sigil is
      -- judged.
      SELECT p.graph_name, s.coordinate, s.directive_name, s.ordinal, s.owner, p.target_name,
             SUBSTRING(p.bound_to, 10), 'PAIR', p.source_name, p.source_line, p.source_column, p.position
        FROM graphitron_ast_argmapping_pair_entry p
        JOIN graphitron_argmapping_site s
          ON s.graph_name = p.graph_name AND s.source_name = p.source_name
         AND s.source_line = p.source_line AND s.source_column = p.source_column
       WHERE p.graph_name = ?1 AND (p.target_kind = 'NAME' AND LEFT(p.bound_to, 9) = '$context.'
         AND CHAR_LENGTH(p.bound_to) > 9 AND POSITION('.' IN SUBSTRING(p.bound_to, 10)) = 0
         AND EXISTS (SELECT 1 FROM graphitron_code_reference r
                      WHERE r.graph_name = s.graph_name AND r.coordinate = s.coordinate
                        AND r.directive_name = s.directive_name AND r.ordinal = s.ordinal
                        AND r.owner = s.owner))
      UNION ALL
      -- A contextArguments element is the pair naming the parameter of its own name: a string written
      -- in the list a @service or @condition application takes under that name. Its call is the code
      -- reference written as the application's other argument, the object at that argument's top. A
      -- lone string is the list holding it, as an input list coerces one value.
      SELECT v.graph_name, r.coordinate, r.directive_name, r.ordinal, r.owner, v.written_text,
             v.written_text, 'CONTEXT_ARGUMENTS', v.source_name, v.source_line, v.source_column,
             COALESCE(v.position, 0)
        FROM graphql_ast_applied_argument_entry a
        JOIN graphql_ast_directive_application_entry da
          ON da.graph_name = a.graph_name AND da.source_name = a.source_name
         AND da.source_line = a.parent_line AND da.source_column = a.parent_column
        JOIN graphql_ast_value_entry v
          ON v.graph_name = a.graph_name AND v.source_name = a.source_name
         AND v.holder_line = a.source_line AND v.holder_column = a.source_column
         AND v.kind = 'STRING'
        JOIN graphql_ast_applied_argument_entry ra
          ON ra.graph_name = a.graph_name AND ra.source_name = a.source_name
         AND ra.parent_line = a.parent_line AND ra.parent_column = a.parent_column
        JOIN graphql_ast_value_entry rv
          ON rv.graph_name = ra.graph_name AND rv.source_name = ra.source_name
         AND rv.holder_line = ra.source_line AND rv.holder_column = ra.source_column
         AND rv.parent_line IS NULL
        JOIN graphitron_code_reference r
          ON r.graph_name = rv.graph_name AND r.source_name = rv.source_name
         AND r.source_line = rv.source_line AND r.source_column = rv.source_column
       WHERE a.graph_name = ?1 AND (a.name = 'contextArguments' AND da.name IN ('service', 'condition'))
       ) w (graph_name, coordinate, directive_name, ordinal, owner, parameter_name, context_key,
            origin, source_name, origin_line, origin_column, origin_position)
 WHERE w.graph_name = ?1
