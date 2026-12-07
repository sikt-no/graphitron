-- A marker whose vouchesFor names no field: its parse has no first selection at it. A marker is a
-- graphitron_voucher_marker row, read at its application for where it was written.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_VOUCHES_FOR_EMPTY' AS code, s.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_marker m
  JOIN graphql_directive_application s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
   AND s.directive_name = m.directive_name AND s.ordinal = m.ordinal
 WHERE m.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_vouched_for_entry c
                    WHERE c.graph_name = s.graph_name AND c.source_name = s.source_name
                      AND c.source_line = s.source_line AND c.source_column = s.source_column
                      AND c.position = 0)
UNION ALL
-- A vouched-for field named twice, on either marker.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, 'VOUCHER_VOUCHED_FOR_REPEATED' AS code,
       MIN(c.field_name) AS detail, 'vouchers' AS stage
  FROM graphitron_ast_vouched_for_entry c
 WHERE c.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_ast_vouched_for_entry e
                WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                  AND e.source_line = c.source_line AND e.source_column = c.source_column
                  AND e.position < c.position AND e.field_name = c.field_name)
 GROUP BY c.graph_name, c.source_name, c.source_line, c.source_column
UNION ALL
-- A vouched-for field that names no field of the marked type: a name the type does not declare, the
-- voucher field, or a nested selection. One row per marker, the detail the first such name written.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, 'VOUCHER_VOUCHED_FOR_NOT_A_FIELD' AS code,
       MIN(c.field_name) AS detail, 'vouchers' AS stage
  FROM graphitron_ast_vouched_for_entry c
 WHERE c.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_voucher_vouched_for v
                    WHERE v.graph_name = c.graph_name AND v.source_name = c.source_name
                      AND v.source_line = c.source_line AND v.source_column = c.source_column
                      AND v.position = c.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_vouched_for_entry e
                    WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                      AND e.source_line = c.source_line AND e.source_column = c.source_column
                      AND e.position < c.position AND e.field_name = c.field_name))
 GROUP BY c.graph_name, c.source_name, c.source_line, c.source_column
