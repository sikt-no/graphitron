-- Tenant slot rule, the supertype's rows: every value a producer's tenant is read from, written into
-- graphitron_occurrence_tenant_slot ahead of the subtypes from the queries of the authored, column and
-- node id key slot rules with the select list cut to the slot's columns, and how the value is present.
-- For example Mutation.rateFilms reads its tenant from Mutation.rateFilms(input.filmId:), and an insert
-- into a tenant's table from the input field writing its tenant column.
-- How each slot's value is present, a fact of its occurrence and the same for every slot the
-- occurrence is: whether it may be left out, whether it is read under a list or is one, and whether
-- a list it is read through is other than its own argument or is an input field's own. Guaranteed
-- where every call holds the value once, per element where it holds it once per element of a list,
-- and its own argument where every list it is read through is.
SELECT s.graph_name,
       s.producer_coordinate,
       s.slot,
       s.kind,
       s.coordinate,
       s.key_position,
       NOT EXISTS (SELECT 1 FROM graphitron_occurrence_optional op
                     WHERE op.graph_name = s.graph_name AND op.coordinate = s.coordinate)
       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_list_element le
                     WHERE le.graph_name = s.graph_name AND le.coordinate = s.coordinate)
       AND COALESCE((SELECT it.is_list FROM graphitron_occurrence_input_type it
                      WHERE it.graph_name = s.graph_name AND it.coordinate = s.coordinate), FALSE) = FALSE
           AS guaranteed,
       NOT EXISTS (SELECT 1 FROM graphitron_occurrence_optional op
                     WHERE op.graph_name = s.graph_name AND op.coordinate = s.coordinate)
       AND (EXISTS (SELECT 1 FROM graphitron_occurrence_list_element le
                     WHERE le.graph_name = s.graph_name AND le.coordinate = s.coordinate)
            OR COALESCE((SELECT it.is_list FROM graphitron_occurrence_input_type it
                          WHERE it.graph_name = s.graph_name AND it.coordinate = s.coordinate), FALSE) = TRUE)
           AS per_element,
       NOT EXISTS (SELECT 1 FROM graphitron_occurrence_list_element le
                     JOIN graphitron_occurrence o ON o.graph_name = le.graph_name AND o.coordinate = le.coordinate
                    WHERE le.graph_name = s.graph_name AND le.coordinate = s.coordinate
                      AND le.list_coordinate <> o.argument_coordinate)
       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence o
                         JOIN graphitron_occurrence_input_type it
                           ON it.graph_name = o.graph_name AND it.coordinate = o.coordinate
                        WHERE o.graph_name = s.graph_name AND o.coordinate = s.coordinate
                          AND o.kind = 'INPUT_FIELD' AND it.is_list) AS own_argument
  FROM (-- A tenant binding is a root service's or a query root routine's, so its call is its producer's.
        SELECT b.graph_name, b.call_coordinate, b.coordinate || ' authored', 'AUTHORED', b.coordinate,
               b.key_position
          FROM graphitron_occurrence_binding_tenant b
         WHERE b.graph_name = ?1 AND b.call = 'producer'
        UNION ALL
        -- An argument or input field bound to the tenant column of the table it lands on: under a @service
        -- call, an input field of an input object built into a jOOQ record of that table; under a root read,
        -- any one its predicate lands on, its own table's or one a @reference reaches, as the walk routes on
        -- the tenant column wherever a filter lands. One slot per table an occurrence lands on.
        SELECT DISTINCT oc.graph_name, c.coordinate, oc.coordinate || ' ' || oc.bound || ' column', 'COLUMN',
               oc.coordinate, CAST(NULL AS INT)
          FROM graphitron_occurrence_column oc
          JOIN graphitron_tenant_column tc
            ON tc.graph_name = oc.graph_name AND tc.source_name = oc.table_source_name
           AND tc.table_schema = oc.table_schema AND tc.table_name = oc.table_name AND tc.column_name = oc.column_name
          JOIN graphitron_occurrence o
            ON o.graph_name = oc.graph_name AND o.coordinate = oc.coordinate AND o.kind = 'INPUT_FIELD'
          JOIN graphitron_occurrence_built_class bc
            ON bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate
           AND bc.record_source_name = oc.table_source_name AND bc.record_schema = oc.table_schema
           AND bc.record_table = oc.table_name
          JOIN graphitron_occurrence_call c
            ON c.graph_name = o.graph_name AND c.coordinate = o.field_coordinate AND c.call_kind = 'SERVICE'
           AND c.call = 'producer'
         WHERE oc.graph_name = ?1
        UNION ALL
        -- Under an insert, a delete or an update, an input field bound to the table it writes, as the input
        -- object builds the row an insert writes or names the rows a delete or an update matches. An
        -- update's column routes only where it names the row, a KEY or a FILTER: a column it sets is the
        -- value written, not the row's tenant.
        SELECT DISTINCT oc.graph_name, w.coordinate, oc.coordinate || ' ' || oc.bound || ' column', 'COLUMN',
               oc.coordinate, CAST(NULL AS INT)
          FROM graphitron_occurrence_column oc
          JOIN graphitron_tenant_column tc
            ON tc.graph_name = oc.graph_name AND tc.source_name = oc.table_source_name
           AND tc.table_schema = oc.table_schema AND tc.table_name = oc.table_name AND tc.column_name = oc.column_name
          JOIN graphitron_occurrence o
            ON o.graph_name = oc.graph_name AND o.coordinate = oc.coordinate AND o.kind = 'INPUT_FIELD'
          JOIN graphitron_occurrence_producer_write w
            ON w.graph_name = o.graph_name AND w.coordinate = o.field_coordinate
           AND w.kind IN ('INSERT', 'UPDATE', 'DELETE')
           AND w.table_source_name = oc.table_source_name AND w.table_schema = oc.table_schema
           AND w.table_name = oc.table_name
         WHERE oc.graph_name = ?1
           AND (w.kind IN ('INSERT', 'DELETE')
                OR EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column ic
                            WHERE ic.graph_name = w.graph_name AND ic.coordinate = w.coordinate
                              AND ic.input_coordinate = oc.coordinate AND ic.column_name = oc.column_name
                              AND ic.role IN ('KEY', 'FILTER', 'DROPPED')))
        UNION ALL
        SELECT oc.graph_name, p.coordinate, oc.coordinate || ' ' || oc.bound || ' column', 'COLUMN', oc.coordinate,
               CAST(NULL AS INT)
          FROM graphitron_occurrence_column oc
          JOIN graphitron_tenant_column tc
            ON tc.graph_name = oc.graph_name AND tc.source_name = oc.table_source_name
           AND tc.table_schema = oc.table_schema AND tc.table_name = oc.table_name AND tc.column_name = oc.column_name
          JOIN graphitron_occurrence o
            ON o.graph_name = oc.graph_name AND o.coordinate = oc.coordinate
           AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
          JOIN graphitron_occurrence_producer p
            ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate AND p.start = 'ROOT'
           AND p.kind IN ('SELECT', 'LOOKUP')
         WHERE oc.graph_name = ?1
        UNION ALL
        -- A node id argument or input field whose node's key holds the tenant column, under the @service
        -- call, the root read, the insert, the delete or the update of the field it is read by.
        SELECT n.graph_name, p.coordinate, n.coordinate || ' ' || n.bound || ' ' || n.position,
               'NODE_ID_KEY', n.coordinate, n.position
          FROM graphitron_occurrence_node_id n
          JOIN graphitron_tenant_column tc
            ON tc.graph_name = n.graph_name AND tc.source_name = n.table_source_name
           AND tc.table_schema = n.table_schema AND tc.table_name = n.table_name AND tc.column_name = n.column_name
          JOIN graphitron_occurrence o
            ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
           AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
          JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
         WHERE n.graph_name = ?1
           AND (EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                         WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate AND c.call_kind = 'SERVICE'
                           AND c.call = 'producer')
                OR p.start = 'ROOT' AND p.kind IN ('SELECT', 'LOOKUP', 'INSERT', 'DELETE')
                -- An update's id routes only at the key positions it names the row by, never one it sets.
                OR p.start = 'ROOT' AND p.kind = 'UPDATE'
                   AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column ic
                                WHERE ic.graph_name = n.graph_name AND ic.coordinate = p.coordinate
                                  AND ic.input_coordinate = n.coordinate AND ic.position = n.position
                                  AND ic.role IN ('KEY', 'FILTER', 'DROPPED')))
       ) s (graph_name, producer_coordinate, slot, kind, coordinate, key_position)
 WHERE s.graph_name = ?1
