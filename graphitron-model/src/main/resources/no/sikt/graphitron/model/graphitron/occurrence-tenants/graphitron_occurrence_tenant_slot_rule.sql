-- Tenant slot rule, the supertype's rows: every value a producer's tenant is read from, written into
-- graphitron_occurrence_tenant_slot ahead of the subtypes from the queries of the authored, column and
-- node id key slot rules with the select list cut to the slot's columns, and how the value is present.
-- For example Mutation.rateFilms reads its tenant from Mutation.rateFilms(input.filmId:), and an insert
-- into a tenant's table from the input field writing its tenant column. A child routed by its parent
-- row's tenant reads it off that row, a PARENT_ROW slot at the producer's own occurrence.
-- How each slot's value is present, a fact of its occurrence and the same for every slot the
-- occurrence is: whether it may be left out, whether it is read under a list or is one, and whether
-- a list it is read through is other than its own argument or is an input field's own. Guaranteed
-- where every call holds the value once, per element where it holds it once per element of a list,
-- and its own argument where every list it is read through is. A parent row's value is a column of
-- that row, held once by every call where the column takes no null, and read under no list.
SELECT s.graph_name,
       s.producer_coordinate,
       s.slot,
       s.kind,
       s.coordinate,
       s.key_position,
       CASE WHEN s.kind = 'PARENT_ROW' THEN NOT s.parent_nullable
            ELSE NOT EXISTS (SELECT 1 FROM graphitron_occurrence_optional op
                              WHERE op.graph_name = s.graph_name AND op.coordinate = s.coordinate)
                 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_list_element le
                                  WHERE le.graph_name = s.graph_name AND le.coordinate = s.coordinate)
                 AND COALESCE((SELECT it.is_list FROM graphitron_occurrence_input_type it
                                WHERE it.graph_name = s.graph_name AND it.coordinate = s.coordinate), FALSE) = FALSE
            END AS guaranteed,
       s.kind <> 'PARENT_ROW'
       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_optional op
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
               b.key_position, CAST(NULL AS BOOLEAN)
          FROM graphitron_occurrence_binding_tenant b
         WHERE b.graph_name = ?1 AND b.call = 'producer'
        UNION ALL
        -- An argument or input field bound to the tenant column of the table it lands on: under a @service
        -- call, an input field of an input object built into a jOOQ record of that table; under a root read,
        -- any one its predicate lands on, its own table's or one a @reference reaches, as the walk routes on
        -- the tenant column wherever a filter lands. One slot per table an occurrence lands on.
        SELECT DISTINCT oc.graph_name, c.coordinate, oc.coordinate || ' ' || oc.bound || ' column', 'COLUMN',
               oc.coordinate, CAST(NULL AS INT), CAST(NULL AS BOOLEAN)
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
               oc.coordinate, CAST(NULL AS INT), CAST(NULL AS BOOLEAN)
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
                              AND ic.role IN ('KEY', 'FILTER')))
        UNION ALL
        SELECT oc.graph_name, p.coordinate, oc.coordinate || ' ' || oc.bound || ' column', 'COLUMN', oc.coordinate,
               CAST(NULL AS INT), CAST(NULL AS BOOLEAN)
          FROM graphitron_occurrence_column oc
          JOIN graphitron_tenant_column tc
            ON tc.graph_name = oc.graph_name AND tc.source_name = oc.table_source_name
           AND tc.table_schema = oc.table_schema AND tc.table_name = oc.table_name AND tc.column_name = oc.column_name
          JOIN graphitron_occurrence o
            ON o.graph_name = oc.graph_name AND o.coordinate = oc.coordinate
           AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
          JOIN graphitron_occurrence_producer p
            ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
         WHERE oc.graph_name = ?1
           AND (p.start = 'ROOT' AND p.kind IN ('SELECT', 'LOOKUP')
                -- A child read marked @tenantFanOut, run on every tenant the request may see, is narrowed
                -- to the tenants its own arguments name; one whose path starts at a @routine is not run per
                -- tenant (graphitron_occurrence_connection_rule), so it is narrowed by nothing.
                OR p.start = 'CHILD' AND p.kind = 'SELECT'
                   AND EXISTS (SELECT 1 FROM graphitron_occurrence po
                                 JOIN graphitron_directive_application fo
                                   ON fo.graph_name = po.graph_name AND fo.coordinate = po.element_coordinate
                                  AND fo.directive_name = 'tenantFanOut'
                                WHERE po.graph_name = p.graph_name AND po.coordinate = p.coordinate)
                   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                                    WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate
                                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step b
                                                       WHERE b.graph_name = sr.graph_name
                                                         AND b.coordinate = sr.coordinate
                                                         AND b.target_type = sr.target_type
                                                         AND b.position < sr.position)))
        UNION ALL
        -- A node id argument or input field whose node's key holds the tenant column, under the @service
        -- call, the root read, the insert, the delete or the update of the field it is read by.
        SELECT n.graph_name, p.coordinate, n.coordinate || ' ' || n.bound || ' ' || n.position,
               'NODE_ID_KEY', n.coordinate, n.position, CAST(NULL AS BOOLEAN)
          FROM graphitron_occurrence_node_id n
          JOIN graphitron_tenant_column tc
            ON tc.graph_name = n.graph_name AND tc.source_name = n.table_source_name
           AND tc.table_schema = n.table_schema AND tc.table_name = n.table_name AND tc.column_name = n.column_name
          JOIN graphitron_occurrence o
            ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
           AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
          JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
         WHERE n.graph_name = ?1
           -- One slot per key position of the table, as its subtype states it.
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n2
                            WHERE n2.graph_name = n.graph_name AND n2.coordinate = n.coordinate
                              AND n2.bound = n.bound AND n2.position = n.position
                              AND n2.node_type_name < n.node_type_name)
           AND (EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                         WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate AND c.call_kind = 'SERVICE'
                           AND c.call = 'producer')
                OR p.start = 'ROOT' AND p.kind IN ('SELECT', 'LOOKUP', 'INSERT', 'DELETE')
                -- A fanned child read's narrows it, as its column arguments do, under the same routine exception.
                OR p.start = 'CHILD' AND p.kind = 'SELECT'
                   AND EXISTS (SELECT 1 FROM graphitron_occurrence po
                                 JOIN graphitron_directive_application fo
                                   ON fo.graph_name = po.graph_name AND fo.coordinate = po.element_coordinate
                                  AND fo.directive_name = 'tenantFanOut'
                                WHERE po.graph_name = p.graph_name AND po.coordinate = p.coordinate)
                   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                                    WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate
                                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step b
                                                       WHERE b.graph_name = sr.graph_name
                                                         AND b.coordinate = sr.coordinate
                                                         AND b.target_type = sr.target_type
                                                         AND b.position < sr.position))
                -- An update's id routes only at the key positions it names the row by, never one it sets.
                OR p.start = 'ROOT' AND p.kind = 'UPDATE'
                   AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column ic
                                WHERE ic.graph_name = n.graph_name AND ic.coordinate = p.coordinate
                                  AND ic.input_coordinate = n.coordinate AND ic.position = n.position
                                  AND ic.role IN ('KEY', 'FILTER')))
        UNION ALL
        -- A child routed by its parent row's tenant, where its field's first key fans out by tenant: the
        -- column of the parent's row naming the tenant, at its place in the key the parent is batched by,
        -- the key constraint its lift reads the parent's columns by off the parent's table, the declaring
        -- type's. Stated per occurrence, so what routes a child is read as a root's slots are. A child
        -- with no such lift, one the schema walk reads by keys of its own, or whose lift's key does not
        -- hold the column, states no slot.
        SELECT p.graph_name, p.coordinate, p.coordinate || ' parent ' || tf.parent_column, 'PARENT_ROW',
               p.coordinate, kc.position, pc.nullable
          FROM graphitron_occurrence_producer p
          JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
          JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          JOIN graphitron_field_tenant_fan_out tf
            ON tf.graph_name = f.graph_name AND tf.element_coordinate = f.coordinate
           AND tf.target_type = ft.target_type_name
          JOIN graphitron_tabletype dt ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
          JOIN sql_column pc
            ON pc.source_name = dt.table_source_name AND pc.table_schema = dt.table_schema
           AND pc.table_name = dt.table_name AND pc.column_name = tf.parent_column
          JOIN graphitron_occurrence_source_key kr
            ON kr.graph_name = p.graph_name AND kr.coordinate = p.coordinate AND kr.read = 'COLUMNS'
           AND kr.key_source_name = dt.table_source_name AND kr.key_schema = dt.table_schema
           AND kr.key_table = dt.table_name
          JOIN sql_constraint_column kc
            ON kc.source_name = kr.key_source_name AND kc.table_schema = kr.key_schema
           AND kc.table_name = kr.key_table AND kc.constraint_name = kr.key_constraint
           AND kc.column_name = tf.parent_column
         WHERE p.graph_name = ?1 AND p.start = 'CHILD'
       ) s (graph_name, producer_coordinate, slot, kind, coordinate, key_position, parent_nullable)
 WHERE s.graph_name = ?1
