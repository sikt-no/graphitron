-- Ordering choice rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_choice.
-- The choice set of a table-bound list or connection a query reads, at its occurrence: the table's
-- key, TABLE_KEY, a member of every set, spelled #tableKey, which no GraphQL name can take; a
-- @defaultOrder written on the field, DEFAULT_ORDER, spelled by the field's coordinate; and each value
-- of the sort enum its @orderBy argument takes, carrying @order or the deprecated @index, ENUM_VALUE,
-- spelled by the value's coordinate; only the field's first @orderBy argument offers choices, a second
-- being refused. A written order is a choice where the decode read exactly one surface; an application
-- writing none or several states no order. A field of the mutation type offers none: the order model
-- covers reads. A list whose rows come in the order a @service handed them back offers none either,
-- graphitron_occurrence_handed_order: nothing sorts it. A list binding several tables offers one set, each choice resolved against each table
-- under it.
SELECT DISTINCT c.graph_name, c.coordinate, c.choice, c.kind
  FROM (
    SELECT t.graph_name, t.coordinate, o.element_coordinate, 'DEFAULT_ORDER'
      FROM graphitron_occurrence_binding_table t
      JOIN graphitron_occurrence o
        ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate AND o.kind = 'FIELD'
      JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
      JOIN graphitron_directive_application_authored da
        ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
       AND da.directive_name = 'defaultOrder'
      JOIN graphitron_ast_order_entry oe
        ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
       AND oe.source_line = da.source_line AND oe.source_column = da.source_column
     WHERE t.graph_name = ?1 AND oe.surface IS NOT NULL
       AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
       AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                        WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                          AND ro.operation = 'MUTATION')
    UNION ALL
    SELECT t.graph_name, t.coordinate, '#tableKey', 'TABLE_KEY'
      FROM graphitron_occurrence_binding_table t
      JOIN graphitron_occurrence o
        ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate AND o.kind = 'FIELD'
      JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
     WHERE t.graph_name = ?1
       AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
       AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                        WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                          AND ro.operation = 'MUTATION')
    UNION ALL
    SELECT t.graph_name, t.coordinate, ev.coordinate, 'ENUM_VALUE'
      FROM graphitron_occurrence_binding_table t
      JOIN graphitron_occurrence o
        ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate AND o.kind = 'FIELD'
      JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
      JOIN graphitron_occurrence k
        ON k.graph_name = o.graph_name AND k.parent_coordinate = o.coordinate AND k.kind = 'FIELD_ARGUMENT'
      JOIN graphitron_argument ga ON ga.graph_name = k.graph_name AND ga.coordinate = k.element_coordinate
      JOIN graphitron_order_input oi ON oi.graph_name = ga.graph_name AND oi.type_name = ga.named_type
      JOIN graphitron_field s
        ON s.graph_name = oi.graph_name AND s.type_name = oi.type_name AND s.field_name = oi.sort_field_name
      JOIN graphitron_enum_value ev ON ev.graph_name = s.graph_name AND ev.type_name = s.named_type
      JOIN graphitron_directive_application_authored da
        ON da.graph_name = ev.graph_name AND da.coordinate = ev.coordinate
       AND da.directive_name = 'order'
      JOIN graphitron_ast_order_entry oe
        ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
       AND oe.source_line = da.source_line AND oe.source_column = da.source_column
     WHERE t.graph_name = ?1 AND oe.surface IS NOT NULL
       AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
       AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                        WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                          AND ro.operation = 'MUTATION')
       AND EXISTS (SELECT 1 FROM graphitron_directive_application_authored ob
                    WHERE ob.graph_name = ga.graph_name AND ob.coordinate = ga.coordinate
                      AND ob.directive_name = 'orderBy'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_argument ea
                                        JOIN graphitron_directive_application_authored eb
                                          ON eb.graph_name = ea.graph_name AND eb.coordinate = ea.coordinate
                                         AND eb.directive_name = 'orderBy'
                                       WHERE ea.graph_name = ga.graph_name AND ea.type_name = ga.type_name
                                         AND ea.field_name = ga.field_name AND ea.coordinate <> ga.coordinate
                                         AND eb.source_name = ob.source_name
                                         AND (eb.source_line < ob.source_line
                                              OR (eb.source_line = ob.source_line
                                                  AND eb.source_column < ob.source_column))))
    UNION ALL
    SELECT t.graph_name, t.coordinate, ev.coordinate, 'ENUM_VALUE'
      FROM graphitron_occurrence_binding_table t
      JOIN graphitron_occurrence o
        ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate AND o.kind = 'FIELD'
      JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
      JOIN graphitron_occurrence k
        ON k.graph_name = o.graph_name AND k.parent_coordinate = o.coordinate AND k.kind = 'FIELD_ARGUMENT'
      JOIN graphitron_argument ga ON ga.graph_name = k.graph_name AND ga.coordinate = k.element_coordinate
      JOIN graphitron_order_input oi ON oi.graph_name = ga.graph_name AND oi.type_name = ga.named_type
      JOIN graphitron_field s
        ON s.graph_name = oi.graph_name AND s.type_name = oi.type_name AND s.field_name = oi.sort_field_name
      JOIN graphitron_enum_value ev ON ev.graph_name = s.graph_name AND ev.type_name = s.named_type
      JOIN graphitron_directive_application_authored da
        ON da.graph_name = ev.graph_name AND da.coordinate = ev.coordinate
       AND da.directive_name = 'index'
      JOIN graphitron_ast_index_entry ie
        ON ie.graph_name = da.graph_name AND ie.source_name = da.source_name
       AND ie.source_line = da.source_line AND ie.source_column = da.source_column
     WHERE t.graph_name = ?1
       AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
       AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                        WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                          AND ro.operation = 'MUTATION')
       AND EXISTS (SELECT 1 FROM graphitron_directive_application_authored ob
                    WHERE ob.graph_name = ga.graph_name AND ob.coordinate = ga.coordinate
                      AND ob.directive_name = 'orderBy'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_argument ea
                                        JOIN graphitron_directive_application_authored eb
                                          ON eb.graph_name = ea.graph_name AND eb.coordinate = ea.coordinate
                                         AND eb.directive_name = 'orderBy'
                                       WHERE ea.graph_name = ga.graph_name AND ea.type_name = ga.type_name
                                         AND ea.field_name = ga.field_name AND ea.coordinate <> ga.coordinate
                                         AND eb.source_name = ob.source_name
                                         AND (eb.source_line < ob.source_line
                                              OR (eb.source_line = ob.source_line
                                                  AND eb.source_column < ob.source_column))))
       AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                        WHERE d.graph_name = ev.graph_name AND d.coordinate = ev.coordinate
                          AND d.directive_name = 'order')
  ) c (graph_name, coordinate, choice, kind)
 WHERE NOT EXISTS (SELECT 1 FROM graphitron_occurrence_handed_order h
                    WHERE h.graph_name = c.graph_name AND h.coordinate = c.coordinate)
