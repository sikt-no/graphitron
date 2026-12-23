-- Why the store does not load a child read it decides on, by where it runs or is wired: once per tenant,
-- routed by a tenant its batch key does not hold, or a field read at several occurrences. Each row a
-- reason that holds; the reads are the stored graphitron_occurrence_read rows, written first.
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
UNION ALL
-- SHARED_FIELD: a field read at several occurrences under a type with no table, whose fetcher is wired
-- once per field and cannot tell which occurrence a fetch serves but by the execution path.
SELECT r.graph_name, r.coordinate, 'SHARED_FIELD'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
 WHERE r.graph_name = ?1
   AND (SELECT COUNT(*) FROM graphitron_occurrence o2
          JOIN graphitron_occurrence_producer p2
            ON p2.graph_name = o2.graph_name AND p2.coordinate = o2.coordinate AND p2.start = 'CHILD'
         WHERE o2.graph_name = o.graph_name AND o2.element_coordinate = o.element_coordinate) > 1
