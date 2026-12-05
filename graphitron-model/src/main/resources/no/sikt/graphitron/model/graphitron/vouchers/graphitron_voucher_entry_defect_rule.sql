-- The voucher stage's refusals, decided from the transcription, the capture entries, the members and
-- what the stage just wrote, each reported at the marker or at the member it is about. A rule either
-- marker can break is one code for both. A marker is a graphitron_voucher_marker row, read at its
-- application for where it was written.
-- A type carries one voucher field, so it issues or accepts, not both: refused at each marker.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_MARKERS_BOTH' AS code, m.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_marker m
  JOIN graphql_directive_application s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
   AND s.directive_name = m.directive_name AND s.ordinal = m.ordinal
 WHERE m.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_voucher_marker o
                WHERE o.graph_name = m.graph_name AND o.coordinate = m.coordinate
                  AND o.directive_name <> m.directive_name))
UNION ALL
-- The author declared a field of the name Graphitron mints: refused at the marker rather than taken
-- for the voucher field.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_FIELD_NAME_TAKEN' AS code,
       m.coordinate || '.internalGraphitronVoucher' AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_marker m
  JOIN graphql_directive_application s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
   AND s.directive_name = m.directive_name AND s.ordinal = m.ordinal
 WHERE m.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphql_field_element f
                WHERE f.graph_name = s.graph_name AND f.type_name = m.coordinate
                  AND f.field_name = 'internalGraphitronVoucher'))
UNION ALL
-- An authored @key would let a router reach the other subgraph's entity without the voucher.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_ISSUE_ON_KEYED_TYPE' AS code,
       m.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_marker m
  JOIN graphql_directive_application s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
   AND s.directive_name = m.directive_name AND s.ordinal = m.ordinal
 WHERE m.graph_name = ?1 AND s.directive_name = 'issue' AND (EXISTS (SELECT 1 FROM graphql_directive_application k
                WHERE k.graph_name = s.graph_name AND k.coordinate = m.coordinate
                  AND k.directive_name = 'key'))
UNION ALL
-- A node is keyed by its id, which the voucher would absorb.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_ISSUE_ON_NODE' AS code, m.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_marker m
  JOIN graphql_directive_application s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
   AND s.directive_name = m.directive_name AND s.ordinal = m.ordinal
  JOIN graphitron_node n ON n.graph_name = s.graph_name AND n.type_name = m.coordinate
 WHERE m.graph_name = ?1 AND s.directive_name = 'issue'
UNION ALL
-- A vouched connection is keyed by the vouched-for values alone: nothing pairs a voucher with the tenant
-- of the key it decodes to, so @accept in a database-per-tenant graph is refused.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_ACCEPT_WITH_TENANT_COLUMN' AS code,
       s.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_marker m
  JOIN graphql_directive_application s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
   AND s.directive_name = m.directive_name AND s.ordinal = m.ordinal
 WHERE m.graph_name = ?1 AND (s.directive_name = 'accept'
   AND EXISTS (SELECT 1 FROM store_graph_tenant_column tc WHERE tc.graph_name = s.graph_name))
UNION ALL
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_TTL_INVALID' AS code,
       COALESCE(e.ttl, '') AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_marker m
  JOIN graphql_directive_application s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
   AND s.directive_name = m.directive_name AND s.ordinal = m.ordinal
  JOIN graphitron_ast_issue_entry e
    ON e.graph_name = s.graph_name AND e.source_name = s.source_name
   AND e.source_line = s.source_line AND e.source_column = s.source_column
 WHERE m.graph_name = ?1 AND s.directive_name = 'issue' AND (e.ttl IS NULL OR e.ttl = 'PT'
    OR NOT REGEXP_LIKE(e.ttl, '^PT([0-9]+H)?([0-9]+M)?([0-9]+S)?$'))
UNION ALL
-- A vouched-for field that names no absorbed field: a name the type does not declare, the voucher field itself,
-- or a nested selection. One row per @issue, the detail the first such name written.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, 'VOUCHER_VOUCHED_FOR_NOT_ABSORBED' AS code,
       MIN(c.field_name) AS detail, 'vouchers' AS stage
  FROM graphitron_ast_issue_vouched_for_entry c
 WHERE c.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_voucher_vouched_for v
                    WHERE v.graph_name = c.graph_name AND v.source_name = c.source_name
                      AND v.source_line = c.source_line AND v.source_column = c.source_column
                      AND v.position = c.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_issue_vouched_for_entry e
                    WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                      AND e.source_line = c.source_line AND e.source_column = c.source_column
                      AND e.position < c.position AND e.field_name = c.field_name))
 GROUP BY c.graph_name, c.source_name, c.source_line, c.source_column
