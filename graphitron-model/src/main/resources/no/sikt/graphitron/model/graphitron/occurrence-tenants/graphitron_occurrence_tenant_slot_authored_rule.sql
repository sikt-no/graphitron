-- Authored tenant slot rule: the slots an author wrote, the rows the occurrence-tenants stage reads and
-- writes into graphitron_occurrence_tenant_slot, with how each value is present, and into its subtype
-- graphitron_occurrence_tenant_slot_authored. For example the slot Mutation.rate(input.org:) of
-- Mutation.rate's producer rests on the $tenant pair binding it.
-- A tenant binding is a root service's, so its call is its producer's.
SELECT b.graph_name,
       b.call_coordinate AS producer_coordinate,
       b.coordinate || ' authored' AS slot,
       'AUTHORED' AS kind,
       b.coordinate,
       b.key_position
  FROM graphitron_occurrence_binding_tenant b
 WHERE b.graph_name = ?1 AND b.call = 'producer'
