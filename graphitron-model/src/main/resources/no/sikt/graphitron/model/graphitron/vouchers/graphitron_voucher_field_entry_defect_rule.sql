WITH marker (graph_name, source_name, source_line, source_column, directive_name, type_name,
             coordinate) AS (
  SELECT d.graph_name, d.source_name, d.source_line, d.source_column, d.directive_name, i.type_name,
         d.coordinate
    FROM graphql_directive_application d
    JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
   WHERE d.graph_name = ?1 AND (d.directive_name IN ('issue', 'accept'))
)
-- A marker whose vouchesFor names no field: neither parse has a first selection at it.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_VOUCHES_FOR_EMPTY' AS code, s.coordinate AS detail, 'vouchers' AS stage
  FROM marker s
 WHERE s.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_issue_vouched_for_entry c
                    WHERE c.graph_name = s.graph_name AND c.source_name = s.source_name
                      AND c.source_line = s.source_line AND c.source_column = s.source_column
                      AND c.position = 0)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_accept_vouched_for_entry c
                    WHERE c.graph_name = s.graph_name AND c.source_name = s.source_name
                      AND c.source_line = s.source_line AND c.source_column = s.source_column
                      AND c.position = 0)
UNION ALL
-- A vouched-for field named twice, on either marker.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, 'VOUCHER_VOUCHED_FOR_REPEATED' AS code,
       MIN(c.field_name) AS detail, 'vouchers' AS stage
  -- Each selection either marker's vouchesFor parsed into, the two parses read alike.
  FROM (SELECT ic.graph_name, ic.source_name, ic.source_line, ic.source_column, ic.position, ic.field_name
          FROM graphitron_ast_issue_vouched_for_entry ic
         WHERE ic.graph_name = ?1
        UNION ALL
        SELECT ac.graph_name, ac.source_name, ac.source_line, ac.source_column, ac.position, ac.field_name
          FROM graphitron_ast_accept_vouched_for_entry ac
         WHERE ac.graph_name = ?1)
       c (graph_name, source_name, source_line, source_column, position, field_name)
 WHERE c.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_ast_issue_vouched_for_entry e
                 WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                   AND e.source_line = c.source_line AND e.source_column = c.source_column
                   AND e.position < c.position AND e.field_name = c.field_name)
        OR EXISTS (SELECT 1 FROM graphitron_ast_accept_vouched_for_entry e
                    WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                      AND e.source_line = c.source_line AND e.source_column = c.source_column
                      AND e.position < c.position AND e.field_name = c.field_name))
 GROUP BY c.graph_name, c.source_name, c.source_line, c.source_column
UNION ALL
-- An @accept vouched-for field that names no field of the accepting type: a name the type does not declare, a
-- voucher field, or a nested selection. One row per @accept, the detail the first such name written.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, 'VOUCHER_VOUCHED_FOR_NOT_A_FIELD' AS code,
       MIN(c.field_name) AS detail, 'vouchers' AS stage
  FROM graphitron_ast_accept_vouched_for_entry c
 WHERE c.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_accept_vouched_for v
                    WHERE v.graph_name = c.graph_name AND v.source_name = c.source_name
                      AND v.source_line = c.source_line AND v.source_column = c.source_column
                      AND v.position = c.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_accept_vouched_for_entry e
                    WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                      AND e.source_line = c.source_line AND e.source_column = c.source_column
                      AND e.position < c.position AND e.field_name = c.field_name))
 GROUP BY c.graph_name, c.source_name, c.source_line, c.source_column
UNION ALL
-- A member the voucher cannot carry as one scalar value: a list, or an object, interface or union,
-- or an enum, whose wire value the voucher's issuer has no scalar to serialize by.
SELECT f.graph_name, f.source_name, f.source_line, f.source_column, 'VOUCHER_MEMBER_NOT_SCALAR' AS code,
       m.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_member m
  JOIN graphql_field f
    ON f.graph_name = m.graph_name AND f.type_name = m.type_name AND f.field_name = m.field_name
 WHERE m.graph_name = ?1 AND (f.is_list = TRUE
    OR EXISTS (SELECT 1 FROM graphql_type t
                WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type
                  AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION', 'INPUT_OBJECT', 'ENUM')))
UNION ALL
-- A member given a value of its own, which the voucher would not read off the row.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'VOUCHER_MEMBER_COMPUTED' AS code,
       m.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_member m
  JOIN graphql_directive_application d ON d.graph_name = m.graph_name AND d.coordinate = m.coordinate
 WHERE m.graph_name = ?1 AND (d.directive_name IN ('nodeId', 'service', 'routine', 'reference', 'externalField', 'pivot'))
UNION ALL
-- A scalar member read off no column of the issuing table: it stays withheld, and is refused.
SELECT f.graph_name, f.source_name, f.source_line, f.source_column, 'VOUCHER_MEMBER_COLUMN_UNRESOLVED' AS code,
       m.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_member m
  JOIN graphql_field f
    ON f.graph_name = m.graph_name AND f.type_name = m.type_name AND f.field_name = m.field_name
 WHERE m.graph_name = ?1 AND (f.is_list = FALSE
   AND NOT EXISTS (SELECT 1 FROM graphql_type t
                    WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type
                      AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION', 'INPUT_OBJECT'))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = m.graph_name AND d.coordinate = m.coordinate
                      AND d.directive_name IN ('nodeId', 'service', 'routine', 'reference',
                                               'externalField', 'pivot'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_voucher_component c
                    WHERE c.graph_name = m.graph_name AND c.type_name = m.type_name
                      AND c.field_name = m.field_name))
