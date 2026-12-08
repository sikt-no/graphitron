-- Occurrence order rule: the rows the occurrence-orderings stage writes into graphitron_occurrence_order.
-- The orders a table-bound list or connection can be read in, at its occurrence and each table its
-- binding reads: the default, a @defaultOrder written on the field or, where none is, the table's
-- primary key; and each choice a client may make through an @orderBy argument, one per value of the
-- argument's sort enum carrying @order or the deprecated @index. Only a field's first @orderBy
-- argument states choices: a second is refused, ORDER_ARGUMENT_REPEATED. The surface is the one the decode
-- read, where exactly one is written; an application writing none or several states no order. A
-- routine writing a plural identifying mutation answers its function's rows, which have no order of
-- their own: its default is the one written, its names resolved on the function's result by the
-- rules below, and never the primary key of the table the field reads, which says nothing of the
-- order the routine hands its rows back in.
SELECT written.graph_name, written.coordinate, written.bound, written.choice, written.kind,
       written.argument_coordinate, written.order_kind, written.order_choice,
       COALESCE(fn.source_name, bt.table_source_name) AS read_source_name,
       COALESCE(fn.table_schema, bt.table_schema) AS read_schema,
       COALESCE(fn.table_name, bt.table_name) AS read_table
  FROM (
    SELECT t.graph_name, t.coordinate, t.bound, o.element_coordinate, 'DEFAULT',
           oe.surface, oe.direction,
           da.coordinate, da.directive_name, da.ordinal, CAST(NULL AS VARCHAR), 'WRITTEN', da.coordinate
      FROM graphitron_occurrence_binding_table t
      JOIN graphitron_occurrence o
        ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate AND o.kind = 'FIELD'
      JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
      JOIN graphitron_directive_application_authored da
        ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
       AND da.directive_name = 'defaultOrder' AND da.ordinal = 0
      JOIN graphitron_ast_order_entry oe
        ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
       AND oe.source_line = da.source_line AND oe.source_column = da.source_column
     WHERE t.graph_name = ?1
       AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
    UNION ALL
    SELECT t.graph_name, t.coordinate, t.bound, o.element_coordinate, 'DEFAULT', 'PRIMARY_KEY',
           CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS INT),
           CAST(NULL AS VARCHAR), 'PRIMARY_KEY', pk.constraint_name
      FROM graphitron_occurrence_binding_table t
      JOIN graphitron_occurrence o
        ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate AND o.kind = 'FIELD'
      JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
      JOIN sql_primary_key pk
        ON pk.source_name = t.table_source_name AND pk.table_schema = t.table_schema
       AND pk.table_name = t.table_name
     WHERE t.graph_name = ?1
       AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
       AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                        WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                          AND d.directive_name = 'defaultOrder')
       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_input_order io
                          JOIN graphitron_occurrence_producer_routine pr
                            ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
                          JOIN sql_table ft
                            ON ft.source_name = pr.routine_source_name AND ft.table_schema = pr.table_schema
                           AND ft.table_name = pr.routine_name AND ft.table_type = 'FUNCTION'
                         WHERE io.graph_name = t.graph_name AND io.coordinate = t.coordinate
                           AND io.declared_by = 'WRITE_SHAPE')
    UNION ALL
    SELECT t.graph_name, t.coordinate, t.bound, ev.coordinate, 'CHOICE',
           oe.surface, oe.direction,
           da.coordinate, da.directive_name, da.ordinal, k.coordinate, 'WRITTEN', da.coordinate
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
       AND da.directive_name = 'order' AND da.ordinal = 0
      JOIN graphitron_ast_order_entry oe
        ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
       AND oe.source_line = da.source_line AND oe.source_column = da.source_column
     WHERE t.graph_name = ?1
       AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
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
    SELECT t.graph_name, t.coordinate, t.bound, ev.coordinate, 'CHOICE', 'INDEX', CAST(NULL AS VARCHAR),
           da.coordinate, da.directive_name, da.ordinal, k.coordinate, 'WRITTEN', da.coordinate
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
       AND da.directive_name = 'index' AND da.ordinal = 0
      JOIN graphitron_ast_index_entry ie
        ON ie.graph_name = da.graph_name AND ie.source_name = da.source_name
       AND ie.source_line = da.source_line AND ie.source_column = da.source_column
     WHERE t.graph_name = ?1
       AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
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
  ) written (graph_name, coordinate, bound, choice, kind, surface, direction, application_coordinate,
             application_directive, application_ordinal, argument_coordinate, order_kind, order_choice)
  JOIN graphitron_occurrence_binding_table bt
    ON bt.graph_name = written.graph_name AND bt.coordinate = written.coordinate AND bt.bound = written.bound
  -- A routine writing a plural identifying mutation answers its function's rows, so its orders read the
  -- function's result: the one place an order's table is decided.
  LEFT JOIN graphitron_occurrence_input_order io
    ON io.graph_name = written.graph_name AND io.coordinate = written.coordinate
   AND io.declared_by = 'WRITE_SHAPE'
  LEFT JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
  LEFT JOIN sql_table fn
    ON fn.source_name = pr.routine_source_name AND fn.table_schema = pr.table_schema
   AND fn.table_name = pr.routine_name AND fn.table_type = 'FUNCTION'
 WHERE written.surface IS NOT NULL
