-- An accepting entity is reached by the router through an authored key this subgraph resolves it by,
-- and a type with none has no representation to carry the voucher in. Reported at the @accept.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column, 'VOUCHER_ACCEPT_WITHOUT_KEY' AS code,
       i.type_name AS detail, 'entity-key-alternatives' AS stage
  FROM graphitron_ast_voucher_entry e
  JOIN graphql_directive_application d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.source_line AND d.source_column = e.source_column
   AND d.directive_name = 'accept'
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE e.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_directive_application a
                    JOIN graphitron_ast_federation_key_entry k
                      ON k.graph_name = a.graph_name AND k.source_name = a.source_name
                     AND k.source_line = a.source_line AND k.source_column = a.source_column
                   WHERE a.graph_name = i.graph_name AND a.coordinate = i.type_name
                     AND a.directive_name = 'key' AND a.origin = 'AUTHORED'
                     AND COALESCE(k.resolvable, TRUE) = TRUE))
