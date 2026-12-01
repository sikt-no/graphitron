SELECT e.graph_name, e.source_name, e.source_line, e.source_column, 'VOUCHER_ACCEPT_WITHOUT_KEY' AS code,
       i.type_name AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_accept_entry e
  JOIN graphql_directive_application d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.source_line AND d.source_column = e.source_column
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE e.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_directive_application a
                    JOIN graphitron_ast_federation_key_entry k
                      ON k.graph_name = a.graph_name AND k.source_name = a.source_name
                     AND k.source_line = a.source_line AND k.source_column = a.source_column
                   WHERE a.graph_name = i.graph_name AND a.coordinate = i.type_name
                     AND a.directive_name = 'key' AND a.origin = 'AUTHORED'
                     AND COALESCE(k.resolvable, TRUE) = TRUE))
UNION ALL
-- key: left out, and more than one authored resolvable key to choose from.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column, 'VOUCHER_ACCEPT_KEY_AMBIGUOUS' AS code,
       i.type_name AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_accept_entry e
  JOIN graphql_directive_application d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.source_line AND d.source_column = e.source_column
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE e.graph_name = ?1 AND (e.key_fields IS NULL
   AND (SELECT COUNT(*) FROM graphitron_directive_application a
                    JOIN graphitron_ast_federation_key_entry k
                      ON k.graph_name = a.graph_name AND k.source_name = a.source_name
                     AND k.source_line = a.source_line AND k.source_column = a.source_column
                   WHERE a.graph_name = i.graph_name AND a.coordinate = i.type_name
                     AND a.directive_name = 'key' AND a.origin = 'AUTHORED'
                     AND COALESCE(k.resolvable, TRUE) = TRUE) > 1)
UNION ALL
-- key: with a nested selection, which the voucher's lookup part, top-level scalars, cannot fill.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column, 'VOUCHER_ACCEPT_KEY_NESTED' AS code,
       e.key_fields AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_accept_entry e
  JOIN graphql_directive_application d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.source_line AND d.source_column = e.source_column
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE e.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_ast_accept_key_entry s
                WHERE s.graph_name = e.graph_name AND s.source_name = e.source_name
                  AND s.source_line = e.source_line AND s.source_column = e.source_column AND s.nested))
UNION ALL
-- key: names no authored resolvable key of the type, field set for field set, where the type has one.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column, 'VOUCHER_ACCEPT_KEY_UNKNOWN' AS code,
       e.key_fields AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_accept_entry e
  JOIN graphql_directive_application d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.source_line AND d.source_column = e.source_column
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE e.graph_name = ?1 AND (e.key_fields IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_directive_application a
                    JOIN graphitron_ast_federation_key_entry k
                      ON k.graph_name = a.graph_name AND k.source_name = a.source_name
                     AND k.source_line = a.source_line AND k.source_column = a.source_column
                   WHERE a.graph_name = i.graph_name AND a.coordinate = i.type_name
                     AND a.directive_name = 'key' AND a.origin = 'AUTHORED'
                     AND COALESCE(k.resolvable, TRUE) = TRUE)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_accept_key_entry s
                    WHERE s.graph_name = e.graph_name AND s.source_name = e.source_name
                      AND s.source_line = e.source_line AND s.source_column = e.source_column AND s.nested)
   AND NOT EXISTS (SELECT 1 FROM graphitron_accept_key ak
                    WHERE ak.graph_name = e.graph_name AND ak.source_name = e.source_name
                      AND ak.source_line = e.source_line AND ak.source_column = e.source_column))
