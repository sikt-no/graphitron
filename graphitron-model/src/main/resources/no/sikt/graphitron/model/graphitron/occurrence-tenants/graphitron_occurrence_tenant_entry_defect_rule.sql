-- Tenant defect rule: the rows the occurrence-tenants stage writes into graphitron_entry_defect from
-- the namings, the directive applications and the bindings it has just written. For example
-- $tenant: input.org beside @tenant on input.code, for one call, gives one TENANT_NAMED_TWICE row at
-- the pair, and @tenant on an Int under a String tenant column one TENANT_VALUE_TYPE_DISAGREES row at
-- the @tenant.
-- A call a $tenant pair and a @tenant name different values for, at the pair. The detail is the
-- marked argument or input field.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column, 'TENANT_NAMED_TWICE' AS code,
       MIN(o.element_coordinate) AS detail, 'occurrence-tenants' AS stage
  FROM graphitron_occurrence_tenant_named a
  JOIN graphitron_occurrence_tenant_named d
    ON d.graph_name = a.graph_name AND d.call_coordinate = a.call_coordinate AND d.call = a.call
   AND d.origin = 'DIRECTIVE' AND d.coordinate <> a.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = d.graph_name AND o.coordinate = d.coordinate
 WHERE a.graph_name = ?1 AND a.origin = 'ARGMAPPING'
 GROUP BY a.graph_name, a.source_name, a.source_line, a.source_column
UNION ALL
-- A value read as the tenant whose scalar arrives as another class than the tenant column's, or which
-- is an input object, whose value is a map no tenant key is, at what the author wrote. The detail names
-- both classes, or the input object and the column's class.
SELECT x.graph_name, x.source_name, x.source_line, x.source_column, 'TENANT_VALUE_TYPE_DISAGREES',
       MIN(x.value_class || ' where the tenant column is ' || x.tenant_class), 'occurrence-tenants'
  FROM (SELECT b.graph_name, n.source_name, n.source_line, n.source_column,
               CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN 'the input object ' || it.type_name
                    ELSE it.java_class END AS value_class,
               k.binding_type AS tenant_class
          FROM graphitron_occurrence_binding_tenant b
          JOIN graphitron_occurrence_input_type it
            ON it.graph_name = b.graph_name AND it.coordinate = b.coordinate
          -- The tenant key's type, off the graph's tenant column; where those disagree the
          -- configuration is at fault, which is not this rule's to say.
          JOIN (SELECT tc.graph_name, MIN(sc2.binding_type) AS binding_type
                  FROM graphitron_tenant_column tc
                  JOIN sql_column sc2
                    ON sc2.source_name = tc.source_name AND sc2.table_schema = tc.table_schema
                   AND sc2.table_name = tc.table_name AND sc2.column_name = tc.column_name
                 WHERE tc.graph_name = ?1
                 GROUP BY tc.graph_name
                HAVING COUNT(DISTINCT sc2.binding_type) = 1) k
            ON k.graph_name = b.graph_name
          JOIN graphitron_occurrence_tenant_named n
            ON n.graph_name = b.graph_name AND n.coordinate = b.coordinate
           AND n.call_coordinate = b.call_coordinate AND n.call = b.call AND n.origin = b.origin
         WHERE b.graph_name = ?1 AND b.key_position IS NULL) x
-- A scalar whose class is unknown is not judged here, its own rule says so; nor is an enum, whose
-- class is its binding's.
 WHERE x.value_class <> x.tenant_class
 GROUP BY x.graph_name, x.source_name, x.source_line, x.source_column
UNION ALL
-- An argument or input field written @tenant and read by a field that is not a root @service or a
-- @routine of the query root, at the @tenant: a child service runs on its parent's tenant, a query
-- binds it through @field(name:) on the tenant column, and a mutation's routine names no tenant. The
-- detail is the first such field, as declared.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column, 'TENANT_SITE_UNSUPPORTED',
       MIN(fo.element_coordinate), 'occurrence-tenants'
  FROM graphql_directive_application da
  JOIN graphitron_occurrence o
    ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphitron_occurrence fo ON fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'tenant'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                     JOIN graphitron_occurrence_producer op
                       ON op.graph_name = c.graph_name AND op.coordinate = c.coordinate
                      AND op.start = 'ROOT'
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.field_coordinate
                      AND (c.call_kind = 'SERVICE'
                           OR c.call_kind = 'ROUTINE'
                              AND EXISTS (SELECT 1 FROM graphitron_field f
                                            JOIN graphql_root_operation ro
                                              ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                                             AND ro.operation = 'QUERY'
                                           WHERE f.graph_name = fo.graph_name
                                             AND f.coordinate = fo.element_coordinate)))
   -- With no tenant column nothing routes by it anywhere, which TENANT_ROUTES_NOTHING says.
   AND EXISTS (SELECT 1 FROM store_graph_tenant_column t WHERE t.graph_name = da.graph_name)
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- An argument or input field written both @tenant and @nodeId, at the @tenant: the decoded id already
-- names its tenant, so the marker says nothing the key does not.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column, 'TENANT_MARKER_BESIDE_NODE_ID',
       CAST(NULL AS VARCHAR), 'occurrence-tenants'
  FROM graphql_directive_application t
 WHERE t.graph_name = ?1 AND t.directive_name = 'tenant'
   AND EXISTS (SELECT 1 FROM graphql_directive_application n
                WHERE n.graph_name = t.graph_name AND n.coordinate = t.coordinate
                  AND n.directive_name = 'nodeId')
UNION ALL
-- A value read as the tenant that fills a member of a jOOQ record, at what the author wrote: a record
-- field writes its table's column, and the member bound to the tenant column with @field(name:)
-- already names the call's tenant as a record column slot. The detail is the record's table.
SELECT x.graph_name, x.source_name, x.source_line, x.source_column, 'TENANT_MARKER_ON_RECORD_MEMBER',
       MIN(x.record_table), 'occurrence-tenants'
  FROM (SELECT b.graph_name, n.source_name, n.source_line, n.source_column, bc.record_table
          FROM graphitron_occurrence_binding_tenant b
          JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
          JOIN graphitron_occurrence_built_class bc
            ON bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate
           AND bc.record_table IS NOT NULL
          -- With no tenant column nothing routes by it anywhere, which TENANT_ROUTES_NOTHING says.
          JOIN store_graph_tenant_column t ON t.graph_name = b.graph_name
          JOIN graphitron_occurrence_tenant_named n
            ON n.graph_name = b.graph_name AND n.coordinate = b.coordinate
           AND n.call_coordinate = b.call_coordinate AND n.call = b.call AND n.origin = b.origin
         WHERE b.graph_name = ?1 AND o.kind = 'INPUT_FIELD') x
 GROUP BY x.graph_name, x.source_name, x.source_line, x.source_column
UNION ALL
-- A read run once on each tenant the request may see whose rows are one table's that no tenant column
-- scopes, at the @tenantFanOut: those rows are read on the key with an empty tenant part, so the marker
-- has nothing to fan out over, which TENANT_ROUTES_NOTHING says. The detail is the global table.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column, 'TENANT_ROUTES_NOTHING',
       pr.table_name, 'occurrence-tenants'
  FROM graphitron_occurrence_fan_out fo
  JOIN graphitron_occurrence o ON o.graph_name = fo.graph_name AND o.coordinate = fo.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'tenantFanOut'
  JOIN graphitron_occurrence_producer_result pr
    ON pr.graph_name = fo.graph_name AND pr.coordinate = fo.coordinate AND pr.table_name IS NOT NULL
 WHERE fo.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_tenant_column tc
                    WHERE tc.graph_name = pr.graph_name AND tc.source_name = pr.table_source_name
                      AND tc.table_schema = pr.table_schema AND tc.table_name = pr.table_name)
UNION ALL
-- A read run once on each tenant the request may see that one of its own arguments or input fields
-- names the tenant of in every call, once or once per element of a list, at the @tenantFanOut: the call
-- is read on the tenants the value names and never on the rest, so the marker fans out over nothing.
-- The detail is the first such argument or input field, as declared.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column, 'TENANT_FAN_OUT_TENANT_FIXED',
       MIN(so.element_coordinate), 'occurrence-tenants'
  FROM graphitron_occurrence_fan_out fo
  JOIN graphitron_occurrence o ON o.graph_name = fo.graph_name AND o.coordinate = fo.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'tenantFanOut'
  JOIN graphitron_occurrence_tenant_slot s
    ON s.graph_name = fo.graph_name AND s.producer_coordinate = fo.coordinate
   AND s.kind <> 'PARENT_ROW' AND (s.guaranteed = TRUE OR s.per_element = TRUE)
  JOIN graphitron_occurrence so ON so.graph_name = s.graph_name AND so.coordinate = s.coordinate
 WHERE fo.graph_name = ?1
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
