-- Connection rule: the rows the occurrence-routes stage writes into graphitron_occurrence_connection.
-- Its routed rows' parts are graphitron_occurrence_connection_part_rule's, which the stage writes from
-- these rows once they are stored. A root no route reaches has no row, and the stage's defect rule
-- raises a code at each root the stored connection lacks.
-- Each root producer of a graph with a tenant column that a route is stated for, and what decides it:
-- a service call; a routine write, a ROUTINE producer on the mutation root; and a root read, a SELECT
-- or LOOKUP, or a ROUTINE producer on the query root. A routine write mints no tenant slot and is
-- handed no connection, so its result's table alone decides: a global table's runs on the key with an
-- empty tenant part, and a tenant's table's has no row, which the stage's defect rule refuses. A root
-- read is routed by its slots as a service call is, over the tables it reads, and a read marked
-- @tenantFanOut runs once on each tenant the request may see, each on that tenant's key, whatever it
-- names; a node fetcher, which routes by the id it decodes, is a route the connection does not state
-- yet, and has no row. An insert, a delete or an update is routed by the values its input binds to its table's
-- tenant column, an update's only those naming its row, as a root read is by its slots; one on a global
-- table runs on the key with an empty tenant part. A routine read is a tenant's read whatever its tables (its read scope says so),
-- so it is routed by the @tenant its author wrote, and one naming none has no row.
SELECT v.graph_name, v.coordinate, v.outcome
  FROM (SELECT r.graph_name, r.coordinate,
               -- Global records are re-read on the key with an empty tenant part whatever the arguments
               -- name. A root no route reaches has none, and no row: a read across a tenant's tables and
               -- global ones; a call needing a tenant, reading or re-reading a tenant's records or handed
               -- a connection, whose tenant slots are all read off a node id of several node types, or
               -- may all be left out, or that names no tenant at all; a routine read naming none; and a
               -- routine write onto a tenant's table. A call needing none runs on the empty tenant part
               -- beside such slots, which then route nothing.
               CASE WHEN r.fanned = TRUE THEN 'SCATTER'
                    WHEN r.result_scope = 'GLOBAL' THEN 'UNSCOPED'
                    WHEN r.result_scope = 'ACROSS' THEN CAST(NULL AS VARCHAR)
                    WHEN r.guaranteed = TRUE OR r.per_element = TRUE THEN 'ROUTED'
                    WHEN r.result_scope = 'TENANT' OR r.bound = TRUE THEN CAST(NULL AS VARCHAR)
                    ELSE 'UNSCOPED' END AS outcome
          FROM (SELECT p.graph_name, p.coordinate,
                       EXISTS (SELECT 1 FROM graphitron_directive_application fo
                                WHERE fo.graph_name = o.graph_name AND fo.coordinate = o.element_coordinate
                                  AND fo.directive_name = 'tenantFanOut'
                                  AND p.kind IN ('SELECT', 'LOOKUP')) AS fanned,
                       -- The tables the producer's rows are read from: a read's scope as the bindings
                       -- state it, a routine read's among them, across both a read no one route
                       -- reaches; a call's the table its records are re-read from, none, one a tenant's
                       -- database holds, or one the default source holds.
                       CASE WHEN p.kind IN ('INSERT', 'UPDATE', 'DELETE') THEN CASE WHEN wtc.table_name IS NOT NULL THEN 'TENANT'
                                                             ELSE 'GLOBAL' END
                            WHEN p.kind IN ('SELECT', 'LOOKUP') OR rsc.scope IS NOT NULL THEN rsc.scope
                            WHEN pr.table_name IS NULL THEN 'NONE'
                            WHEN rtc.table_name IS NOT NULL THEN 'TENANT' ELSE 'GLOBAL' END AS result_scope,
                       -- Handed a connection: a parameter of its call filled with the jOOQ context or the
                       -- session, or a holder made with the jOOQ context.
                       EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter cp
                                WHERE cp.graph_name = p.graph_name AND cp.coordinate = p.coordinate
                                  AND cp.call = 'producer'
                                  AND cp.fill IN ('DSL_CONTEXT', 'SESSION', 'SESSION_MEMBER'))
                         OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer_service ps
                                     WHERE ps.graph_name = p.graph_name AND ps.coordinate = p.coordinate
                                       AND ps.constructor_descriptor = '(Lorg/jooq/DSLContext;)V') AS bound,
                       -- The slots below are the ones that route the call: every slot but one read off a
                       -- node id of several node types, an interface's or a union's, each member
                       -- decoding the id with its own key, so one slot names a tenant only for an id of
                       -- its own member. Such a slot routes nothing alone; beside a slot that routes, it
                       -- must agree with it like any other.
                       EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot s
                                WHERE s.graph_name = p.graph_name AND s.producer_coordinate = p.coordinate
                                  AND s.guaranteed = TRUE
                                  AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types st
                                                   WHERE st.graph_name = s.graph_name
                                                     AND st.coordinate = s.coordinate)) AS guaranteed,
                       EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot s
                                WHERE s.graph_name = p.graph_name AND s.producer_coordinate = p.coordinate
                                  AND s.per_element = TRUE
                                  AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types st
                                                   WHERE st.graph_name = s.graph_name
                                                     AND st.coordinate = s.coordinate)) AS per_element
                  FROM graphitron_occurrence_producer p
                  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
                  JOIN store_graph_tenant_column t ON t.graph_name = p.graph_name
                  LEFT JOIN graphitron_occurrence_producer_result pr
                    ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
                  LEFT JOIN graphitron_tenant_column rtc
                    ON rtc.graph_name = pr.graph_name AND rtc.source_name = pr.table_source_name
                   AND rtc.table_schema = pr.table_schema AND rtc.table_name = pr.table_name
                  LEFT JOIN graphitron_occurrence_read_scope rsc
                    ON rsc.graph_name = p.graph_name AND rsc.coordinate = p.coordinate
                  -- A write's rows lie in the table it writes, a tenant's or a global one.
                  LEFT JOIN graphitron_occurrence_producer_write w
                    ON w.graph_name = p.graph_name AND w.coordinate = p.coordinate
                  LEFT JOIN graphitron_tenant_column wtc
                    ON wtc.graph_name = w.graph_name AND wtc.source_name = w.table_source_name
                   AND wtc.table_schema = w.table_schema AND wtc.table_name = w.table_name
                 WHERE p.graph_name = ?1 AND p.start = 'ROOT'
                   AND ((p.kind = 'SERVICE'
                         OR p.kind = 'ROUTINE'
                            AND EXISTS (SELECT 1 FROM graphitron_field f
                                          JOIN graphql_root_operation ro
                                            ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                                           AND ro.operation IN ('QUERY', 'MUTATION')
                                         WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate))
                        AND EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                                     WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate
                                       AND c.call = 'producer')
                        OR p.kind IN ('SELECT', 'LOOKUP')
                           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                                            WHERE pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate)
                        OR w.coordinate IS NOT NULL)) r
         WHERE r.graph_name = ?1) v
 WHERE v.graph_name = ?1 AND v.outcome IS NOT NULL
UNION ALL
-- A child producer of a graph with a tenant column, by the table of the parent it starts from: the
-- declaring type's table for a field of a table-bound type, the parent occurrence's source tables for a
-- field of a nesting type. A statement graphitron writes for a field marked @tenantFanOut runs once on
-- each tenant the request may see, each on that tenant's key, unless its path starts at a @routine, a
-- database routine's SQL being nothing graphitron runs once per tenant. Else routed by its parent row's tenant where its field's first key fans out, the
-- part EMPTY where the parent's column may hold none. Else a child answering rows of a table no tenant
-- column scopes runs on the key with an empty tenant part, even below a tenant's row; one under a
-- tenant's rows, or under an object with no table, whose producer chain hands its key down, runs on the
-- key handed down; and one answering no table's rows under a table no tenant scopes runs on the key
-- with an empty tenant part. A child answering a tenant's rows under a table no tenant scopes has no
-- row: nothing says which tenant's database to read, which the stage's defect rule refuses.
SELECT x.graph_name, x.coordinate, x.outcome
  FROM (SELECT p.graph_name, p.coordinate,
               CASE WHEN p.kind = 'SELECT'
                         AND EXISTS (SELECT 1 FROM graphitron_directive_application fo
                                      WHERE fo.graph_name = o.graph_name AND fo.coordinate = o.element_coordinate
                                        AND fo.directive_name = 'tenantFanOut')
                         AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                                          WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate
                                            AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step b
                                                             WHERE b.graph_name = sr.graph_name
                                                               AND b.coordinate = sr.coordinate
                                                               AND b.target_type = sr.target_type
                                                               AND b.position < sr.position))
                      THEN 'SCATTER'
                    WHEN tf.parent_column IS NOT NULL THEN 'ROUTED'
                    WHEN pr.table_name IS NOT NULL AND rtc.table_name IS NULL THEN 'UNSCOPED'
                    WHEN dt.type_name IS NULL
                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table pst
                                          WHERE pst.graph_name = o.graph_name
                                            AND pst.coordinate = o.parent_coordinate) THEN 'INHERIT'
                    WHEN EXISTS (SELECT 1 FROM graphitron_tenant_column ptc
                                  WHERE ptc.graph_name = p.graph_name
                                    AND ptc.source_name = dt.table_source_name AND ptc.table_schema = dt.table_schema
                                    AND ptc.table_name = dt.table_name)
                      OR EXISTS (SELECT 1 FROM graphitron_occurrence_source_table pst
                                   JOIN graphitron_tenant_column ptc
                                     ON ptc.graph_name = pst.graph_name AND ptc.source_name = pst.table_source_name
                                    AND ptc.table_schema = pst.table_schema AND ptc.table_name = pst.table_name
                                  WHERE dt.type_name IS NULL AND pst.graph_name = o.graph_name
                                    AND pst.coordinate = o.parent_coordinate) THEN 'INHERIT'
                    WHEN pr.table_name IS NULL THEN 'UNSCOPED' END AS outcome,
               COALESCE(pc.nullable, FALSE) AS parent_nullable
          FROM graphitron_occurrence_producer p
          JOIN store_graph_tenant_column t ON t.graph_name = p.graph_name
          LEFT JOIN graphitron_occurrence_producer_result pr
            ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
          LEFT JOIN graphitron_tenant_column rtc
            ON rtc.graph_name = pr.graph_name AND rtc.source_name = pr.table_source_name
           AND rtc.table_schema = pr.table_schema AND rtc.table_name = pr.table_name
          -- The field the producer is an occurrence of, routed by its parent row's tenant where its
          -- first key fans out, the parent's column naming the tenant and an empty one naming none.
          JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
          LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          LEFT JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          LEFT JOIN graphitron_field_tenant_fan_out tf
            ON tf.graph_name = f.graph_name AND tf.element_coordinate = f.coordinate
           AND tf.target_type = ft.target_type_name
          LEFT JOIN graphitron_tabletype dt ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
          LEFT JOIN sql_column pc
            ON pc.source_name = dt.table_source_name AND pc.table_schema = dt.table_schema
           AND pc.table_name = dt.table_name AND pc.column_name = tf.parent_column
         WHERE p.graph_name = ?1 AND p.start = 'CHILD') x
 WHERE x.graph_name = ?1 AND x.outcome IS NOT NULL
UNION ALL
-- A child producer of a graph that accepts vouchers, which has no tenant column, the two never meeting.
-- A field a voucher guards is routed: its connection is keyed by the vouched-for values of the voucher
-- its parent entity was handed. Every other child runs on the key its parent row was handed, the
-- vouched-for values' where the parent is read on a vouched key, every child, an occurrence being kept
-- per field rather than per path; one reached with no key handed down runs on the request's own
-- connection, the rule for a field outside a vouched subtree. Roots and _entities have no row: a root
-- runs on the request's connection, and a vouched key is minted in two places only, by _entities for a
-- type a voucher guards and by a guarded field's own producer.
SELECT p.graph_name, p.coordinate,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence o
                           JOIN graphitron_voucher_guard g
                             ON g.graph_name = o.graph_name AND g.coordinate = o.element_coordinate
                          WHERE o.graph_name = p.graph_name AND o.coordinate = p.coordinate)
            THEN 'ROUTED' ELSE 'INHERIT' END
  FROM graphitron_occurrence_producer p
 WHERE p.graph_name = ?1 AND p.start = 'CHILD'
   AND EXISTS (SELECT 1 FROM graphitron_voucher_vouched_for av
                 JOIN graphql_ast_directive_application_entry a
                   ON a.graph_name = av.graph_name AND a.source_name = av.source_name
                  AND a.source_line = av.source_line AND a.source_column = av.source_column
                  AND a.name = 'accept'
                WHERE av.graph_name = p.graph_name)
   AND NOT EXISTS (SELECT 1 FROM store_graph_tenant_column t WHERE t.graph_name = p.graph_name)
