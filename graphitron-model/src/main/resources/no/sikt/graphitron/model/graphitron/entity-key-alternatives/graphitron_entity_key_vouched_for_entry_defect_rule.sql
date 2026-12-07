-- A vouched-for field that does not read one column of the marked type's own table, the test a key
-- field passes: an @accept's vouched-for values parse into it as one scalar value, as a key field's
-- value does, and an @issue's issuer reads each value off its own row. One row per marker, the detail
-- the first such field by name.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, 'VOUCHER_VOUCHED_FOR_NOT_A_COLUMN' AS code,
       MIN(c.field_name) AS detail, 'entity-key-alternatives' AS stage
  FROM graphitron_voucher_vouched_for c
  JOIN graphitron_field f
    ON f.graph_name = c.graph_name AND f.type_name = c.type_name AND f.field_name = c.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = c.graph_name AND tt.type_name = c.type_name
 WHERE c.graph_name = ?1 AND (f.is_list
    OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding b
                    WHERE b.graph_name = f.graph_name AND b.coordinate = f.coordinate
                      AND b.bound = tt.table_schema || '.' || tt.table_name AND b.kind = 'COLUMN'))
 GROUP BY c.graph_name, c.source_name, c.source_line, c.source_column
UNION ALL
-- The graph's vouched connections are keyed by one generated ConnectionKey, so every @accept vouches
-- for values of one shape: the same field names, each reading a column of the same Java type. An
-- @accept whose shape differs from the first accepting type's, a field either has and the other does
-- not, is refused at the @accept. The accepting type the others are held to is the first by name.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column, 'VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS' AS code,
       d.coordinate AS detail, 'entity-key-alternatives' AS stage
  FROM graphitron_ast_voucher_entry e
  JOIN graphql_directive_application d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.source_line AND d.source_column = e.source_column
   AND d.directive_name = 'accept'
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
  JOIN (SELECT v.graph_name, MIN(v.type_name) AS type_name
          FROM graphitron_voucher_vouched_for v
          JOIN graphql_ast_directive_application_entry a
            ON a.graph_name = v.graph_name AND a.source_name = v.source_name
           AND a.source_line = v.source_line AND a.source_column = v.source_column AND a.name = 'accept'
         WHERE v.graph_name = ?1
         GROUP BY v.graph_name) fa
    ON fa.graph_name = e.graph_name AND fa.type_name <> i.type_name
 WHERE e.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_accept_shape x
                WHERE x.graph_name = e.graph_name AND x.source_name = e.source_name
                  AND x.source_line = e.source_line AND x.source_column = e.source_column
                  AND NOT EXISTS (SELECT 1 FROM graphitron_accept_shape y
                                   WHERE y.graph_name = fa.graph_name AND y.type_name = fa.type_name
                                     AND y.field_name = x.field_name
                                     AND y.binding_type IS NOT DISTINCT FROM x.binding_type))
    OR EXISTS (SELECT 1 FROM graphitron_accept_shape y
                WHERE y.graph_name = fa.graph_name AND y.type_name = fa.type_name
                  AND NOT EXISTS (SELECT 1 FROM graphitron_accept_shape x
                                   WHERE x.graph_name = e.graph_name AND x.source_name = e.source_name
                                     AND x.source_line = e.source_line AND x.source_column = e.source_column
                                     AND x.field_name = y.field_name
                                     AND x.binding_type IS NOT DISTINCT FROM y.binding_type)))
