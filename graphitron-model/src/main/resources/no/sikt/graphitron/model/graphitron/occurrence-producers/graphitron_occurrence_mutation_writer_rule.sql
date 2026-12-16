-- Mutation writer rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_mutation_writer.
-- Each producer of a field of the mutation root that can change rows, a write, a routine or a service,
-- and who owns the transaction it writes in: the service, where its @service says
-- transactionControl: SERVICE, else graphitron. A lookup on the mutation root reads and is no writer.
SELECT p.graph_name,
       p.coordinate,
       p.kind,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_producer_service s
                          WHERE s.graph_name = p.graph_name AND s.coordinate = p.coordinate
                            AND s.owns_transactions)
            THEN 'SERVICE' ELSE 'GRAPHITRON' END AS transaction_owner
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
 WHERE p.graph_name = ?1 AND p.start = 'ROOT'
   AND p.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE', 'SERVICE')
