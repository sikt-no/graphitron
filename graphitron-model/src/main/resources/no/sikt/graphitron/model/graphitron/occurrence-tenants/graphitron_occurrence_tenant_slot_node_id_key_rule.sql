-- Node id key tenant slot rule: the slots a node id carries, the subtype rows the occurrence-tenants
-- stage writes into graphitron_occurrence_tenant_slot_node_id_key once their slots are written from
-- graphitron_occurrence_tenant_slot_rule. For example Mutation.rateFilmsAsRecords(input.film:), a
-- Film id whose key is film_id, the tenant column.
-- A node id argument or input field whose node's key holds the tenant column, under the @service
-- call, the root read, the insert, the delete or the update of the field it is read by.
SELECT n.graph_name,
       p.coordinate AS producer_coordinate,
       n.coordinate || ' ' || n.bound || ' ' || n.position AS slot,
       'NODE_ID_KEY' AS kind,
       n.coordinate,
       n.node_type_name,
       n.bound,
       n.position
  FROM graphitron_occurrence_node_id n
  JOIN graphitron_tenant_column tc
    ON tc.graph_name = n.graph_name AND tc.source_name = n.table_source_name
   AND tc.table_schema = n.table_schema AND tc.table_name = n.table_name AND tc.column_name = n.column_name
  JOIN graphitron_occurrence o
    ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
 WHERE n.graph_name = ?1
   -- One slot per key position of the table: two node types on one table, told apart by a
   -- discriminator, share it, the first by name naming it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n2
                    WHERE n2.graph_name = n.graph_name AND n2.coordinate = n.coordinate AND n2.bound = n.bound
                      AND n2.position = n.position AND n2.node_type_name < n.node_type_name)
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                 WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate AND c.call_kind = 'SERVICE'
                   AND c.call = 'producer')
        OR p.start = 'ROOT' AND p.kind IN ('SELECT', 'LOOKUP', 'INSERT', 'DELETE')
        -- A fanned child read's narrows it, as its column arguments do, under the same routine exception.
        OR p.start = 'CHILD' AND p.kind = 'SELECT'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence po
                         JOIN graphitron_directive_application fo
                           ON fo.graph_name = po.graph_name AND fo.coordinate = po.element_coordinate
                          AND fo.directive_name = 'tenantFanOut'
                        WHERE po.graph_name = p.graph_name AND po.coordinate = p.coordinate)
                   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                                    WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate
                                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step b
                                                       WHERE b.graph_name = sr.graph_name
                                                         AND b.coordinate = sr.coordinate
                                                         AND b.target_type = sr.target_type
                                                         AND b.position < sr.position))
        -- An update's id routes only at the key positions it names the row by, never one it sets.
        OR p.start = 'ROOT' AND p.kind = 'UPDATE'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column ic
                        WHERE ic.graph_name = n.graph_name AND ic.coordinate = p.coordinate
                          AND ic.input_coordinate = n.coordinate AND ic.position = n.position
                          AND ic.role IN ('KEY', 'FILTER')))
