-- Route defect rule: the rows the occurrence-routes stage writes into graphitron_entry_defect.
-- The occurrence-routes stage's own defects: a call it cannot route, at the field making it. The detail
-- is NULL; the code says why.
-- A root service call, routine write or root read of a graph with a tenant column that the stored
-- connection lacks, the connection rule having decided no route reaches it, as UNROUTED_CHILD is raised
-- for a child: by why, a slot read off a node id of several node types, which names no one tenant and
-- is refused as unrouted whatever else the field names, tenant slots that may all be left out on a call
-- that re-reads a tenant's rows or is handed a connection (one needing neither runs unscoped) or on a
-- read of a tenant's rows, a routine write onto a tenant's table, or else a field naming no tenant that
-- needs one. A root read across a tenant's tables and global ones is refused for that first, whatever
-- names its tenant: one statement runs on one connection, and none holds both. A node fetcher, which
-- routes by the id it decodes, and a read marked @tenantFanOut, which reads every tenant the request
-- may see, have no stored route yet and draw nothing here.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_read_scope rsc
                          WHERE rsc.graph_name = p.graph_name AND rsc.coordinate = p.coordinate
                            AND rsc.scope = 'ACROSS')
            THEN 'TENANT_READ_ACROSS_SCOPES'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot s
                           JOIN graphitron_occurrence_node_id n
                             ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate
                           JOIN graphitron_occurrence_node_id m
                             ON m.graph_name = n.graph_name AND m.coordinate = n.coordinate
                            AND m.node_type_name <> n.node_type_name
                          WHERE s.graph_name = p.graph_name AND s.producer_coordinate = p.coordinate
                            AND s.kind = 'NODE_ID_KEY')
            THEN CASE WHEN p.kind IN ('SELECT', 'LOOKUP') THEN 'UNROUTED_ROOT_READ'
                      ELSE 'UNROUTED_SERVICE_CALL' END
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot s
                          WHERE s.graph_name = p.graph_name AND s.producer_coordinate = p.coordinate)
            THEN 'TENANT_SLOTS_OPTIONAL_ONLY'
            WHEN p.kind = 'ROUTINE' THEN 'ROUTINE_WRITE_TENANT_SCOPED'
            WHEN p.kind IN ('SELECT', 'LOOKUP') THEN 'UNROUTED_ROOT_READ'
            ELSE 'UNROUTED_SERVICE_CALL' END AS code,
       CAST(NULL AS VARCHAR) AS detail, 'occurrence-routes' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN store_graph_tenant_column t ON t.graph_name = p.graph_name
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE p.graph_name = ?1 AND p.start = 'ROOT'
   AND ((p.kind = 'SERVICE'
         OR p.kind = 'ROUTINE'
            AND EXISTS (SELECT 1 FROM graphql_root_operation ro
                         WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                           AND ro.operation = 'MUTATION'))
        AND EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                     WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate
                       AND c.call = 'producer')
        OR p.kind IN ('SELECT', 'LOOKUP')
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                            WHERE pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate)
           AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application fo
                            WHERE fo.graph_name = f.graph_name AND fo.coordinate = f.coordinate
                              AND fo.directive_name = 'tenantFanOut'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_connection oc
                    WHERE oc.graph_name = p.graph_name AND oc.coordinate = p.coordinate)
UNION ALL
-- A field of a nesting type, one with no table of its own, whose path from where it is nested starts
-- with a key fanning out by the parent row's tenant, at the field: routing it by that row's tenant
-- waits on a nesting start being stated per occurrence, so it is refused until then (Alf, 2026-11-15).
SELECT DISTINCT sc.graph_name, d.source_name, d.source_line, d.source_column,
       'TENANT_FAN_OUT_NESTED_UNSUPPORTED', CAST(NULL AS VARCHAR), 'occurrence-routes', CAST(?2 AS TIMESTAMP)
  -- The column pairs the path's first step joins on, whatever kind of key it rode: one landing on
  -- the tenant column of a table it scopes, from a table none scopes.
  FROM graphitron_join_path_step_column sc
  JOIN graphitron_tenant_column tc
    ON tc.graph_name = sc.graph_name AND tc.source_name = sc.to_source_name
   AND tc.table_schema = sc.to_schema AND tc.table_name = sc.to_table AND tc.column_name = sc.to_column
  JOIN graphitron_occurrence o ON o.graph_name = sc.graph_name AND o.coordinate = sc.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE sc.graph_name = ?1 AND sc.position = 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_tenant_column ptc
                    WHERE ptc.graph_name = sc.graph_name AND ptc.source_name = sc.from_source_name
                      AND ptc.table_schema = sc.from_schema AND ptc.table_name = sc.from_table)
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype t WHERE t.graph_name = f.graph_name AND t.type_name = f.type_name)
UNION ALL
-- A child @service of a graph with a tenant column routed by its parent row's tenant, at the field: a
-- frame grouping its parents by the tenant each names is not emitted yet, so it is refused until then.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'SERVICE_TENANT_FAN_OUT_UNSUPPORTED', CAST(NULL AS VARCHAR), 'occurrence-routes', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_connection c
    ON c.graph_name = p.graph_name AND c.coordinate = p.coordinate AND c.outcome = 'ROUTED'
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'CHILD'
UNION ALL
-- A child producer of a graph with a tenant column that no connection is stated for, at the field: it
-- answers a tenant's rows under a table no tenant column scopes, by a key naming no tenant, so nothing
-- says which tenant's database to read. A field graphitron reads with a statement of its own and
-- marked @tenantFanOut says so itself, reading every tenant the request may see, a route the
-- connection does not state yet. The marker says nothing for any other producer, a @service among
-- them, which is called once and fans out over nothing, nor for a statement whose path starts at a
-- @routine, a database routine's SQL being nothing graphitron runs once per tenant.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'UNROUTED_CHILD', CAST(NULL AS VARCHAR), 'occurrence-routes', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN store_graph_tenant_column t ON t.graph_name = p.graph_name
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE p.graph_name = ?1 AND p.start = 'CHILD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_connection c
                    WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate)
   AND NOT (p.kind = 'SELECT'
            AND EXISTS (SELECT 1 FROM graphitron_directive_application fo
                         WHERE fo.graph_name = f.graph_name AND fo.coordinate = f.coordinate
                           AND fo.directive_name = 'tenantFanOut')
            AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                             WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate
                               AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step b
                                                WHERE b.graph_name = sr.graph_name
                                                  AND b.coordinate = sr.coordinate
                                                  AND b.target_type = sr.target_type
                                                  AND b.position < sr.position)))
UNION ALL
-- A tenant an author named for a root call whose result is a global table's, at the @tenant or the
-- $tenant pair: a global table's rows are read on the key with an empty tenant part, there being no
-- default tenant (Alf, 2026-11-17), whatever the call's arguments name, so nothing routes by the
-- value. The detail is the global table.
SELECT DISTINCT sa.graph_name, m.source_name, m.source_line, m.source_column, 'TENANT_ROUTES_NOTHING',
       pr.table_name, 'occurrence-routes', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_tenant_slot_authored sa
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = sa.graph_name AND p.coordinate = sa.producer_coordinate AND p.start = 'ROOT'
  JOIN graphitron_occurrence_connection oc
    ON oc.graph_name = p.graph_name AND oc.coordinate = p.coordinate AND oc.outcome = 'UNSCOPED'
  JOIN graphitron_occurrence_producer_result pr
    ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate AND pr.table_name IS NOT NULL
  JOIN (SELECT l.graph_name, l.landing_coordinate AS coordinate, l.call_coordinate, pa.source_name,
               pa.source_line, pa.source_column
          FROM graphitron_argmapping_landing l
          JOIN graphitron_argmapping_pair pa
            ON pa.graph_name = l.graph_name AND pa.coordinate = l.coordinate
           AND pa.directive_name = l.directive_name AND pa.ordinal = l.ordinal AND pa.owner = l.owner
           AND pa.target_kind = l.target_kind AND pa.target_name = l.target_name
         WHERE l.target_kind = 'TENANT'
        UNION ALL
        SELECT o.graph_name, o.coordinate, o.field_coordinate, da.source_name, da.source_line,
               da.source_column
          FROM graphql_directive_application da
          JOIN graphitron_occurrence o
            ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
           AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
         WHERE da.directive_name = 'tenant') m
    ON m.graph_name = sa.graph_name AND m.coordinate = sa.coordinate
   AND m.call_coordinate = sa.producer_coordinate
 WHERE sa.graph_name = ?1
UNION ALL
-- A tenant named in a build with no tenant column, at the @tenant or the $tenant pair: no call is
-- routed by a tenant there, so the value decides nothing.
SELECT DISTINCT n.graph_name, n.source_name, n.source_line, n.source_column, 'TENANT_ROUTES_NOTHING',
       CAST(NULL AS VARCHAR), 'occurrence-routes', CAST(?2 AS TIMESTAMP)
  FROM (SELECT da.graph_name, da.source_name, da.source_line, da.source_column
          FROM graphql_directive_application da
         WHERE da.graph_name = ?1 AND da.directive_name = 'tenant'
        UNION ALL
        SELECT pe.graph_name, pe.source_name, pe.source_line, pe.source_column
          FROM graphitron_ast_argmapping_pair_entry pe
         WHERE pe.graph_name = ?1 AND pe.target_kind = 'TENANT') n
 WHERE n.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM store_graph_tenant_column t WHERE t.graph_name = n.graph_name)
UNION ALL
-- An argument or input field of a generated scalar no component binding decodes, at its declaration:
-- nothing takes it and nothing binds it whole, so no call decodes its value and no @assertType on it
-- ever runs. Raised here, after occurrence-tenants, so it reads what that stage already decided: it
-- stands aside where ARGUMENT_UNBOUND, COLUMN_UNRESOLVED or MEMBER_UNKNOWN is stored at the
-- occurrence or a step above it, one cause drawing one code. A read through a list and a component
-- taken at a deferred site are their own deferrals, raised by occurrence-tenants, and win over it.
-- Only occurrence-tenants' stored rows are read, graphitron_entry_defect being declared split by its
-- stage column: a COLUMN_UNRESOLVED another stage raises, a sort key's at occurrence-orderings or a
-- record input field's at occurrence-depth-defects, is not, and draws this code beside it.
SELECT DISTINCT o.graph_name, el.source_name, el.source_line, el.source_column,
       'GENERATED_SCALAR_UNDECODED', CAST(NULL AS VARCHAR), 'occurrence-routes', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_input_type it ON it.graph_name = o.graph_name AND it.coordinate = o.coordinate
  JOIN graphitron_scalar_class sc
    ON sc.graph_name = it.graph_name AND sc.type_name = it.type_name AND sc.source = 'GENERATED'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 -- Not read through a list, its own or an input object's above it.
 WHERE o.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate AND s.is_list)
   -- Not a component landing where a call is still rendered without the store: a @condition's, and a
   -- @routine's that is not a mutation root's write.
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    WHERE l.graph_name = o.graph_name AND l.landing_coordinate = o.coordinate
                      AND l.receives = 'COMPONENT'
                      AND (l.directive_name = 'condition'
                           OR l.directive_name = 'routine'
                              AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                                                JOIN graphitron_occurrence co
                                                  ON co.graph_name = c.graph_name AND co.coordinate = c.coordinate
                                                JOIN graphitron_field cf
                                                  ON cf.graph_name = co.graph_name
                                                 AND cf.coordinate = co.element_coordinate
                                                JOIN graphql_root_operation ro
                                                  ON ro.graph_name = cf.graph_name AND ro.type_name = cf.type_name
                                                 AND ro.operation = 'MUTATION'
                                               WHERE c.graph_name = l.graph_name
                                                 AND c.coordinate = l.call_coordinate
                                                 AND c.call_kind = 'ROUTINE')))
   -- Nothing takes it (graphitron_occurrence_taken).
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_taken t
                    WHERE t.graph_name = o.graph_name AND t.coordinate = o.coordinate)
   -- No call parameter takes it whole: one whose fill came from no pair landing on a component.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_parameter bp
                    WHERE bp.graph_name = o.graph_name AND bp.coordinate = o.coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_pair pp
                                        JOIN graphitron_argmapping_landing l
                                          ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
                                         AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal
                                         AND l.owner = pp.owner AND l.target_kind = pp.target_kind
                                         AND l.target_name = pp.target_name AND l.call_coordinate = pp.coordinate
                                         AND l.receives = 'COMPONENT'
                                       WHERE pp.graph_name = bp.graph_name AND pp.coordinate = bp.call_coordinate
                                         AND pp.call = bp.call AND pp.position = bp.position
                                         AND l.landing_coordinate = bp.coordinate))
   -- No routine's pair lands on it whole.
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    WHERE l.graph_name = o.graph_name AND l.landing_coordinate = o.coordinate
                      AND l.directive_name = 'routine' AND l.receives <> 'COMPONENT')
   -- No parameter, member or condition takes an input object above it whole.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.step_coordinate
                      AND t.taken_by IN ('PARAMETER', 'MEMBER', 'CONDITION')
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate
                      AND s.step_coordinate <> s.coordinate)
   -- No ARGUMENT_UNBOUND, COLUMN_UNRESOLVED or MEMBER_UNKNOWN occurrence-tenants stored at the
   -- occurrence or a step above it, at the step's declaration or at the @field written on it, the
   -- positions those codes are raised at. Only the rows this reading marked, the step's own mark: the
   -- gatherer sweeps graphitron_entry_defect after its last stage, so an earlier reading's row may
   -- still stand here.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence so ON so.graph_name = s.graph_name AND so.coordinate = s.step_coordinate
                     JOIN graphql_ast_element_entry se
                       ON se.graph_name = so.graph_name AND se.coordinate = so.element_coordinate
                     JOIN graphitron_entry_defect d
                       ON d.graph_name = se.graph_name AND d.source_name = se.source_name
                      AND d.source_line = se.source_line AND d.source_column = se.source_column
                      AND d.stage = 'occurrence-tenants' AND d.touched_at = s.touched_at
                      AND d.code IN ('ARGUMENT_UNBOUND', 'COLUMN_UNRESOLVED', 'MEMBER_UNKNOWN')
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence so ON so.graph_name = s.graph_name AND so.coordinate = s.step_coordinate
                     JOIN graphitron_directive_application da
                       ON da.graph_name = so.graph_name AND da.coordinate = so.element_coordinate
                      AND da.directive_name = 'field' AND da.ordinal = 0
                     JOIN graphitron_entry_defect d
                       ON d.graph_name = da.graph_name AND d.source_name = da.source_name
                      AND d.source_line = da.source_line AND d.source_column = da.source_column
                      AND d.stage = 'occurrence-tenants' AND d.touched_at = s.touched_at
                      AND d.code IN ('ARGUMENT_UNBOUND', 'COLUMN_UNRESOLVED', 'MEMBER_UNKNOWN')
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate)
