-- Route defect rule: the rows the occurrence-routes stage writes into graphitron_entry_defect.
-- The occurrence-routes stage's own defects: a call it cannot route, at the field making it. The detail
-- is NULL; the code says why.
-- A root service call, routine write or root read of a graph with a tenant column that the stored
-- connection lacks, the connection rule having decided no route reaches it, as UNROUTED_CHILD is raised
-- for a child: by why, a slot read off a node id of several node types, which names no one tenant and
-- routes nothing alone, no other slot routing the call either, tenant slots that may all be left out
-- on a call that re-reads a tenant's rows or is handed a connection (one needing neither runs unscoped) or on a
-- read of a tenant's rows, an insert into, a delete from or an update of a tenant's table that binds no
-- required value to its tenant column, an update's counting only where it names its row, a routine write onto a tenant's table, a routine read of the query root
-- naming no tenant, its arguments filling the routine's parameters rather than the tenant column, or
-- else a field naming no tenant that needs one. A root read across a tenant's tables and global ones
-- is refused for that first, whatever names its tenant: one statement runs on one connection, and none holds both. A node fetcher, which
-- routes by the id it decodes, has no stored route yet and draws nothing here.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_read_scope rsc
                          WHERE rsc.graph_name = p.graph_name AND rsc.coordinate = p.coordinate
                            AND rsc.scope = 'ACROSS')
            THEN 'TENANT_READ_ACROSS_SCOPES'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot s
                           JOIN graphitron_occurrence_node_id_several_types st
                             ON st.graph_name = s.graph_name AND st.coordinate = s.coordinate
                          WHERE s.graph_name = p.graph_name AND s.producer_coordinate = p.coordinate)
            THEN CASE WHEN p.kind IN ('SELECT', 'LOOKUP') THEN 'UNROUTED_ROOT_READ'
                      WHEN p.kind IN ('INSERT', 'UPDATE', 'DELETE') THEN 'UNROUTED_WRITE'
                      ELSE 'UNROUTED_SERVICE_CALL' END
            WHEN p.kind IN ('INSERT', 'UPDATE', 'DELETE') THEN 'UNROUTED_WRITE'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot s
                          WHERE s.graph_name = p.graph_name AND s.producer_coordinate = p.coordinate)
            THEN 'TENANT_SLOTS_OPTIONAL_ONLY'
            WHEN p.kind = 'ROUTINE'
                 AND EXISTS (SELECT 1 FROM graphql_root_operation ro
                              WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                                AND ro.operation = 'QUERY')
            THEN 'UNROUTED_ROUTINE_READ'
            WHEN p.kind = 'ROUTINE' THEN 'ROUTINE_WRITE_TENANT_SCOPED'
            WHEN p.kind IN ('SELECT', 'LOOKUP') THEN 'UNROUTED_ROOT_READ'
            WHEN p.kind IN ('INSERT', 'UPDATE', 'DELETE') THEN 'UNROUTED_WRITE'
            ELSE 'UNROUTED_SERVICE_CALL' END AS code,
       CAST(NULL AS VARCHAR) AS detail, 'occurrence-routes' AS stage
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
                           AND ro.operation IN ('QUERY', 'MUTATION')))
        AND EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                     WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate
                       AND c.call = 'producer')
        OR p.kind IN ('SELECT', 'LOOKUP')
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                            WHERE pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate)
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer_write w
                    WHERE w.graph_name = p.graph_name AND w.coordinate = p.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_connection oc
                    WHERE oc.graph_name = p.graph_name AND oc.coordinate = p.coordinate)
UNION ALL
-- A field of a nesting type, one with no table of its own, whose path from where it is nested starts
-- with a key fanning out by the parent row's tenant, at the field: routing it by that row's tenant
-- waits on a nesting start being stated per occurrence, so it is refused until then (Alf, 2026-11-15).
SELECT DISTINCT sc.graph_name, d.source_name, d.source_line, d.source_column,
       'TENANT_FAN_OUT_NESTED_UNSUPPORTED', CAST(NULL AS VARCHAR), 'occurrence-routes'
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
       'SERVICE_TENANT_FAN_OUT_UNSUPPORTED', CAST(NULL AS VARCHAR), 'occurrence-routes'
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
-- marked @tenantFanOut says so itself, and the connection rule states it a scatter; the marker says
-- nothing for any other producer, a @service among them, which is called once and fans out over
-- nothing, so one of those is refused here.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'UNROUTED_CHILD', CAST(NULL AS VARCHAR), 'occurrence-routes'
  FROM graphitron_occurrence_producer p
  JOIN store_graph_tenant_column t ON t.graph_name = p.graph_name
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE p.graph_name = ?1 AND p.start = 'CHILD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_connection c
                    WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate)
UNION ALL
-- A tenant an author named for a root call whose result is a global table's, at the @tenant or the
-- $tenant pair: a global table's rows are read on the key with an empty tenant part, there being no
-- default tenant (Alf, 2026-11-17), whatever the call's arguments name, so nothing routes by the
-- value. The detail is the global table.
SELECT DISTINCT sa.graph_name, m.source_name, m.source_line, m.source_column, 'TENANT_ROUTES_NOTHING',
       pr.table_name, 'occurrence-routes'
  FROM graphitron_occurrence_tenant_slot_authored sa
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = sa.graph_name AND p.coordinate = sa.producer_coordinate AND p.start = 'ROOT'
  JOIN graphitron_occurrence_connection oc
    ON oc.graph_name = p.graph_name AND oc.coordinate = p.coordinate AND oc.outcome = 'UNSCOPED'
  JOIN graphitron_occurrence_producer_result pr
    ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate AND pr.table_name IS NOT NULL
  JOIN graphitron_occurrence_tenant_named m
    ON m.graph_name = sa.graph_name AND m.coordinate = sa.coordinate
   AND m.call_coordinate = sa.producer_coordinate
 WHERE sa.graph_name = ?1
UNION ALL
-- A tenant named in a build with no tenant column, at the @tenant or the $tenant pair: no call is
-- routed by a tenant there, so the value decides nothing.
SELECT DISTINCT n.graph_name, n.source_name, n.source_line, n.source_column, 'TENANT_ROUTES_NOTHING',
       CAST(NULL AS VARCHAR), 'occurrence-routes'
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
       'GENERATED_SCALAR_UNDECODED', CAST(NULL AS VARCHAR), 'occurrence-routes'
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
   -- child @routine step's, as graphitron_argmapping_landing_deferral states.
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                     JOIN graphitron_argmapping_landing_deferral d
                       ON d.graph_name = l.graph_name AND d.coordinate = l.coordinate
                      AND d.directive_name = l.directive_name AND d.ordinal = l.ordinal AND d.owner = l.owner
                      AND d.target_kind = l.target_kind AND d.target_name = l.target_name
                      AND d.call_coordinate = l.call_coordinate
                    WHERE l.graph_name = o.graph_name AND l.landing_coordinate = o.coordinate)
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
   -- positions those codes are raised at, which occurrence-tenants has staged, pruned and merged by
   -- the time this rule runs.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence so ON so.graph_name = s.graph_name AND so.coordinate = s.step_coordinate
                     JOIN graphql_ast_element_entry se
                       ON se.graph_name = so.graph_name AND se.coordinate = so.element_coordinate
                     JOIN graphitron_entry_defect d
                       ON d.graph_name = se.graph_name AND d.source_name = se.source_name
                      AND d.source_line = se.source_line AND d.source_column = se.source_column
                      AND d.graph_name = ?1 AND d.stage = 'occurrence-tenants'
                      AND d.code IN ('ARGUMENT_UNBOUND', 'COLUMN_UNRESOLVED', 'MEMBER_UNKNOWN')
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence so ON so.graph_name = s.graph_name AND so.coordinate = s.step_coordinate
                     JOIN graphitron_directive_application_authored da
                       ON da.graph_name = so.graph_name AND da.coordinate = so.element_coordinate
                      AND da.directive_name = 'field'
                     JOIN graphitron_entry_defect d
                       ON d.graph_name = da.graph_name AND d.source_name = da.source_name
                      AND d.source_line = da.source_line AND d.source_column = da.source_column
                      AND d.graph_name = ?1 AND d.stage = 'occurrence-tenants'
                      AND d.code IN ('ARGUMENT_UNBOUND', 'COLUMN_UNRESOLVED', 'MEMBER_UNKNOWN')
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate)
UNION ALL
-- A field marker on a connection over an interface a discriminator tells apart that the store's child
-- load does not take, at the marker, the detail naming the field: the fetchers stage lets such a
-- connection through, since the keyed page and its lookups run every statement on the connection the
-- voucher keys, but only the page reads it so, and the walk would read one it does not take on the
-- caller's own. Raised here, where the routed connection and every fact the load's verdict reads are
-- written. The arm mirrors the child load's exclusions for vouched connections and empties as the load
-- takes them: a lookup or a routine's rows, a facet, a client order choice, a condition taking the
-- batch's keys by a key other than the parent table's primary key, a parent key not read as columns
-- off the parent's row by a key constraint, and a path not opening on its one hop. A scatter never
-- reaches it, a graph that accepts vouchers having no tenant column; nor does a field read at several
-- occurrences, since an accepting type has a resolvable @key and so a table, and a field of a
-- table-bound type is one occurrence. A list over the same participants is the fetchers stage's.
SELECT DISTINCT s.graph_name, s.source_name, s.source_line, s.source_column,
       'VOUCHER_GUARD_TARGET_UNSUPPORTED', g.coordinate, 'occurrence-routes'
  FROM graphitron_occurrence_connection_part vp
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = vp.graph_name AND p.coordinate = vp.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_voucher_guard g ON g.graph_name = o.graph_name AND g.coordinate = o.element_coordinate
  JOIN graphitron_directive_application_authored s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher'
  JOIN graphitron_occurrence_producer_connection cn
    ON cn.graph_name = p.graph_name AND cn.coordinate = p.coordinate
  LEFT JOIN graphitron_occurrence_producer_lift kr
    ON kr.graph_name = p.graph_name AND kr.coordinate = p.coordinate
  LEFT JOIN graphitron_occurrence_first_hop fh
    ON fh.graph_name = kr.graph_name AND fh.coordinate = kr.coordinate
   AND fh.target_type = kr.start_target_type AND fh.position = kr.start_position
 WHERE vp.graph_name = ?1 AND vp.part = 'VOUCHED_FOR'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                  AND x.recognized_by = 'DISCRIMINATOR')
   -- LOOKUP and ROUTINE.
   AND (p.kind <> 'SELECT'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                    WHERE lk.graph_name = p.graph_name AND lk.coordinate = p.coordinate)
        -- FACETED.
        OR cn.faceted
        -- ORDER_BY.
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_choice ch
                    WHERE ch.graph_name = p.graph_name AND ch.coordinate = p.coordinate
                      AND ch.kind = 'ENUM_VALUE')
        -- CONDITION.
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_condition_signature cs
                    WHERE cs.graph_name = p.graph_name AND cs.coordinate = p.coordinate
                      AND cs.takes_parent_keys
                      AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                                       WHERE pk.source_name = kr.key_source_name
                                         AND pk.table_schema = kr.key_schema
                                         AND pk.table_name = kr.key_table
                                         AND pk.constraint_name = kr.key_constraint))
        -- KEY.
        OR kr.coordinate IS NULL OR kr.read <> 'COLUMNS' OR kr.key_constraint IS NULL
        OR kr.origin <> 'SOURCE'
        -- PATH.
        OR kr.start_target_type IS NULL OR fh.coordinate IS NULL OR fh.hops <> 1)
