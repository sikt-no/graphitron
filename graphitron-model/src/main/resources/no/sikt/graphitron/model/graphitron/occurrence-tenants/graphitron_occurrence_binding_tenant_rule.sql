-- Tenant binding rule: the call each argument or input field names the tenant of, the rows the
-- occurrence-tenants stage stages for graphitron_occurrence_binding_tenant, their supertype rows
-- derived from them, read off the namings graphitron_occurrence_tenant_named holds. For example
-- argMapping: "$tenant: input.org" on Mutation.rate binds Mutation.rate(input.org:) to the tenant of
-- Mutation.rate's producer call.
-- A $tenant pair, and where it ends past a node id, the key position it names; unless a @tenant that
-- binds names another value for the same call, when neither names its tenant and the defect says so.
SELECT a.graph_name,
       a.coordinate,
       a.call_coordinate,
       a.call,
       'TENANT' AS kind,
       'ARGMAPPING' AS origin,
       a.key_position
  FROM graphitron_occurrence_tenant_named a
 WHERE a.graph_name = ?1 AND a.origin = 'ARGMAPPING'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_named d
                    WHERE d.graph_name = a.graph_name AND d.call_coordinate = a.call_coordinate
                      AND d.call = a.call AND d.origin = 'DIRECTIVE' AND d.binds = TRUE
                      AND d.coordinate <> a.coordinate)
UNION ALL
-- A @tenant that binds, where no pair names the same call's tenant: a pair naming the same value wins,
-- and one naming another names the call twice.
SELECT d.graph_name, d.coordinate, d.call_coordinate, d.call, 'TENANT', 'DIRECTIVE', CAST(NULL AS INT)
  FROM graphitron_occurrence_tenant_named d
 WHERE d.graph_name = ?1 AND d.origin = 'DIRECTIVE' AND d.binds = TRUE
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_named a
                    WHERE a.graph_name = d.graph_name AND a.call_coordinate = d.call_coordinate
                      AND a.call = d.call AND a.origin = 'ARGMAPPING')
