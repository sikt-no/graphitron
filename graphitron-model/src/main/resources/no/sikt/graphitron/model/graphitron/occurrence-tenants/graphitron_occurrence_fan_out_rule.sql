-- Fan-out rule: the rows the occurrence-tenants stage writes into graphitron_occurrence_fan_out.
-- Each read of a database-per-tenant graph marked @tenantFanOut whose statement graphitron writes: a
-- root select, or a child select whose path does not start at a @routine, a routine read not being
-- run once per tenant yet (TENANT_FAN_OUT_ON_ROUTINE refuses the marker there). The connection rule runs each on every
-- tenant's key in turn, and the tenant slot rules narrow it by the slots its own arguments name. A
-- marked lookup is none: TENANT_FAN_OUT_ON_LOOKUP refuses it.
SELECT p.graph_name, p.coordinate
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN store_graph_tenant_column t ON t.graph_name = p.graph_name
 WHERE p.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_directive_application fo
                WHERE fo.graph_name = o.graph_name AND fo.coordinate = o.element_coordinate
                  AND fo.directive_name = 'tenantFanOut')
   AND (p.start = 'ROOT' AND p.kind = 'SELECT'
        OR p.start = 'CHILD' AND p.kind = 'SELECT'
           AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                            WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate
                              AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step b
                                               WHERE b.graph_name = sr.graph_name
                                                 AND b.coordinate = sr.coordinate
                                                 AND b.target_type = sr.target_type
                                                 AND b.position < sr.position)))
