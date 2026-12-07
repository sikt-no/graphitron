-- The voucher stage's refusals of a marker, decided from the transcription, the capture entries and
-- what the stage just wrote, each reported at the marker it is about. A rule either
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
