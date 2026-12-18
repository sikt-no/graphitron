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
