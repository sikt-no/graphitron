-- Authored tenant slot rule: the slots an author wrote, the subtype rows the occurrence-tenants stage
-- writes into graphitron_occurrence_tenant_slot_authored once their slots are written from
-- graphitron_occurrence_tenant_slot_rule. For example the slot Mutation.rate(input.org:) of
-- Mutation.rate's producer rests on the $tenant pair binding it.
-- A tenant binding is a root service's, so its call is its producer's.
SELECT b.graph_name,
       b.call_coordinate AS producer_coordinate,
       b.coordinate || ' authored' AS slot,
       'AUTHORED' AS kind,
       b.coordinate,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_binding_tenant b
 WHERE b.graph_name = ?1 AND b.call = 'producer'
