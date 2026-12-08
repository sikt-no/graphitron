-- Ordering rule: the rows the occurrence-orderings stage writes into graphitron_occurrence_ordering.
-- Every list a query reads has a default, one of its choices, one row per list that has a choice set,
-- every set holding #tableKey. Where the @orderBy argument has a default value, the default is the
-- choice its sort field names; where it has none, the @defaultOrder written on the field, else
-- #tableKey. A written default naming no choice of the set states no default, and the list no row:
-- the value it names is refused by its own defect, so nothing here stands in for it. A client giving
-- no value and one giving null read the same order. The default's direction
-- is the default value's written direction, else the direction field's default value, else ASC; a
-- @defaultOrder or #tableKey is read ASC, its keys carrying their written directions. A direction is
-- DESC where the value is DESC, as the generated code reads it. The argument a client picks a choice
-- through is the field's first @orderBy argument taking an order input; a second is refused.
SELECT t.graph_name, t.coordinate, ad.coordinate AS argument_coordinate,
       CASE WHEN ad.written_line IS NOT NULL THEN av.choice ELSE COALESCE(d.choice, t.choice) END AS default_choice,
       CASE WHEN av.choice IS NULL THEN 'ASC' ELSE ad.direction END AS default_direction
  FROM graphitron_occurrence_ordering_choice t
  LEFT JOIN graphitron_occurrence_ordering_choice d
    ON d.graph_name = t.graph_name AND d.coordinate = t.coordinate AND d.kind = 'DEFAULT_ORDER'
  -- The field occurrence's first @orderBy argument taking an order input, with the default value
  -- written on it: whether one is written, the sort enum value it names and the direction it gives,
  -- else the direction field's own default.
  LEFT JOIN (
    SELECT k.graph_name, k.parent_coordinate, k.coordinate,
           rv.source_line AS written_line,
           sf.named_type || '.' || sv.written_text AS named_choice,
           CASE WHEN dv.source_line IS NOT NULL
                  THEN CASE WHEN dv.kind = 'ENUM' AND dv.written_text = 'DESC' THEN 'DESC' ELSE 'ASC' END
                WHEN df.default_value_sdl = 'DESC' THEN 'DESC'
                ELSE 'ASC' END AS direction
      FROM graphitron_occurrence k
      JOIN graphitron_argument a ON a.graph_name = k.graph_name AND a.coordinate = k.element_coordinate
      JOIN graphitron_order_input oi ON oi.graph_name = a.graph_name AND oi.type_name = a.named_type
      JOIN graphitron_directive_application_authored ob
        ON ob.graph_name = a.graph_name AND ob.coordinate = a.coordinate AND ob.directive_name = 'orderBy'
      LEFT JOIN graphitron_field sf
        ON sf.graph_name = oi.graph_name AND sf.type_name = oi.type_name AND sf.field_name = oi.sort_field_name
      LEFT JOIN graphitron_field df
        ON df.graph_name = oi.graph_name AND df.type_name = oi.type_name AND df.field_name = oi.direction_field_name
      -- The argument's default value as written, an object held by the argument's declaration.
      LEFT JOIN graphql_ast_element_entry ae ON ae.graph_name = a.graph_name AND ae.coordinate = a.coordinate
      LEFT JOIN graphql_ast_value_entry rv
        ON rv.graph_name = ae.graph_name AND rv.source_name = ae.source_name
       AND rv.holder_line = ae.source_line AND rv.holder_column = ae.source_column
       AND rv.parent_line IS NULL AND rv.kind = 'OBJECT'
      LEFT JOIN graphql_ast_value_entry sv
        ON sv.graph_name = rv.graph_name AND sv.source_name = rv.source_name
       AND sv.parent_line = rv.source_line AND sv.parent_column = rv.source_column
       AND sv.object_field_name = oi.sort_field_name AND sv.kind = 'ENUM'
      LEFT JOIN graphql_ast_value_entry dv
        ON dv.graph_name = rv.graph_name AND dv.source_name = rv.source_name
       AND dv.parent_line = rv.source_line AND dv.parent_column = rv.source_column
       AND dv.object_field_name = oi.direction_field_name
     WHERE k.graph_name = ?1 AND k.kind = 'FIELD_ARGUMENT'
       -- No @orderBy argument of the same field written before it.
       AND NOT EXISTS (SELECT 1 FROM graphitron_argument ea
                         JOIN graphitron_directive_application_authored eb
                           ON eb.graph_name = ea.graph_name AND eb.coordinate = ea.coordinate
                          AND eb.directive_name = 'orderBy'
                        WHERE ea.graph_name = a.graph_name AND ea.type_name = a.type_name
                          AND ea.field_name = a.field_name AND ea.coordinate <> a.coordinate
                          AND eb.source_name = ob.source_name
                          AND (eb.source_line < ob.source_line
                               OR (eb.source_line = ob.source_line AND eb.source_column < ob.source_column)))
  ) ad ON ad.graph_name = t.graph_name AND ad.parent_coordinate = t.coordinate
  -- The choice the default value's sort field names, where it is one of the set.
  LEFT JOIN graphitron_occurrence_ordering_choice av
    ON av.graph_name = t.graph_name AND av.coordinate = t.coordinate AND av.kind = 'ENUM_VALUE'
   AND av.choice = ad.named_choice
 WHERE t.graph_name = ?1 AND t.kind = 'TABLE_KEY' AND (ad.written_line IS NULL OR av.choice IS NOT NULL)
