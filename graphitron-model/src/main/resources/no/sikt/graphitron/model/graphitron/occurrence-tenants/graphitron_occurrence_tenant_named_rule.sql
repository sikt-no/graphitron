-- Tenant naming rule: the rows the occurrence-tenants stage writes into
-- graphitron_occurrence_tenant_named, ahead of the bindings that read them. For example argMapping:
-- "$tenant: input.org" on Mutation.rate names Mutation.rate(input.org:) for Mutation.rate's producer
-- call, at the pair.
-- A $tenant pair of a @service's argMapping, where its path lands under the call's occurrence, at the
-- pair, and where it ends past a node id, the least key position it names.
SELECT l.graph_name,
       l.landing_coordinate AS coordinate,
       l.call_coordinate,
       c.call,
       'ARGMAPPING' AS origin,
       TRUE AS binds,
       (SELECT MIN(kc.position) FROM graphitron_argmapping_landing_key_column kc
         WHERE kc.graph_name = l.graph_name AND kc.coordinate = l.coordinate
           AND kc.directive_name = l.directive_name AND kc.ordinal = l.ordinal AND kc.owner = l.owner
           AND kc.target_kind = l.target_kind AND kc.target_name = l.target_name
           AND kc.call_coordinate = l.call_coordinate) AS key_position,
       pr.source_name,
       pr.source_line,
       pr.source_column
  FROM graphitron_argmapping_landing_occurrence l
  JOIN graphitron_argmapping_pair pr
    ON pr.graph_name = l.graph_name AND pr.coordinate = l.coordinate
   AND pr.directive_name = l.directive_name AND pr.ordinal = l.ordinal AND pr.owner = l.owner
   AND pr.target_kind = l.target_kind AND pr.target_name = l.target_name
  JOIN graphitron_occurrence_call c
    ON c.graph_name = l.graph_name AND c.coordinate = l.call_coordinate AND c.call_kind = 'SERVICE'
   AND l.coordinate = c.application_coordinate AND l.directive_name = c.application_directive
   AND l.ordinal = c.application_ordinal AND l.owner = c.application_owner
 WHERE l.graph_name = ?1 AND l.target_kind = 'TENANT'
UNION ALL
-- An argument or input field written @tenant, under the @service call of the field it is read by, or
-- the @routine call of a field of the query root, at the @tenant: a routine's arguments fill its
-- parameters, never the tenant column, and its body is opaque, so the marker is what names its tenant.
-- A mutation's routine is no such call, its write naming no tenant. It binds only under a root call, a
-- child service running on its parent's tenant, and only where it is not also written @nodeId, whose
-- decoded id names the tenant and the marker refused.
SELECT o.graph_name, o.coordinate, c.coordinate, c.call, 'DIRECTIVE',
       EXISTS (SELECT 1 FROM graphitron_occurrence_producer op
                WHERE op.graph_name = c.graph_name AND op.coordinate = c.coordinate AND op.start = 'ROOT')
         AND NOT EXISTS (SELECT 1 FROM graphql_directive_application n
                          WHERE n.graph_name = da.graph_name AND n.coordinate = da.coordinate
                            AND n.directive_name = 'nodeId'),
       CAST(NULL AS INT), da.source_name, da.source_line, da.source_column
  FROM graphql_directive_application da
  JOIN graphitron_occurrence o
    ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphitron_occurrence_call c
    ON c.graph_name = o.graph_name AND c.coordinate = o.field_coordinate
   AND (c.call_kind = 'SERVICE'
        OR c.call_kind = 'ROUTINE'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence fo
                         JOIN graphitron_field f ON f.graph_name = fo.graph_name AND f.coordinate = fo.element_coordinate
                         JOIN graphql_root_operation ro
                           ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
                        WHERE fo.graph_name = c.graph_name AND fo.coordinate = c.coordinate))
 WHERE da.graph_name = ?1 AND da.directive_name = 'tenant'
