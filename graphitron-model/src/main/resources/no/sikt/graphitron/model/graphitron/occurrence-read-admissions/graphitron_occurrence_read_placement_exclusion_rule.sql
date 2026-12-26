-- Why the store does not load a child read it decides on, by where it runs: once per tenant, or routed
-- by a tenant its batch key does not hold. Each row a reason that holds; the reads are the stored
-- graphitron_occurrence_read rows, written first.
-- SCATTERED: a read marked @tenantFanOut, a list run once on each tenant's key.
SELECT r.graph_name, r.coordinate, 'SCATTERED' AS exclusion
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence_connection oc
    ON oc.graph_name = p.graph_name AND oc.coordinate = p.coordinate AND oc.outcome = 'SCATTER'
 WHERE r.graph_name = ?1
UNION ALL
-- TENANT_SLOT: routed by the parent row's tenant, where the key the parent is batched by holds no
-- column naming it.
SELECT r.graph_name, r.coordinate, 'TENANT_SLOT'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence_connection oc
    ON oc.graph_name = p.graph_name AND oc.coordinate = p.coordinate AND oc.outcome = 'ROUTED'
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_connection_part vp
                    WHERE vp.graph_name = p.graph_name AND vp.coordinate = p.coordinate
                      AND vp.part = 'VOUCHED_FOR')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot ts
                    WHERE ts.graph_name = p.graph_name AND ts.producer_coordinate = p.coordinate
                      AND ts.kind = 'PARENT_ROW')
