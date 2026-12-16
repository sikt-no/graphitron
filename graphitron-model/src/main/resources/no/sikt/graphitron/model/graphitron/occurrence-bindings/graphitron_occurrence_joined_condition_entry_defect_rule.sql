-- Joined-table condition defect rule: the rows the occurrence-bindings stage writes into
-- graphitron_entry_defect.
-- A field returning an interface whose participants a discriminator tells apart on its table, one of
-- them on a table of its own, reads its rows off the interface's table, and narrows them by nothing:
-- a @condition written on the field, on one of its arguments or on an input field under one is bound
-- to each participant's table and never called on the interface's, and an argument compared to a
-- column compares nowhere, so the field would answer rows its filter excludes. Refused at the
-- @condition as written, and at an argument or input field compared to a column that carries none.
-- A read whose participants are all on the interface's table is not refused, and neither is one over
-- several tables, which a participant read off its own table tells apart. The detail is the field, the
-- first by name where an input field is read under several.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'JOINED_TABLE_CONDITION_UNSUPPORTED' AS code, MIN(f.coordinate) AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_occurrence f
  JOIN graphitron_occurrence o
    ON o.graph_name = f.graph_name AND o.field_coordinate = f.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'condition'
 WHERE f.graph_name = ?1 AND f.kind = 'FIELD'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = f.graph_name AND x.coordinate = f.coordinate
                  AND x.recognized_by = 'DISCRIMINATOR' AND x.table_name <> x.base_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant y
                    WHERE y.graph_name = f.graph_name AND y.coordinate = f.coordinate
                      AND y.recognized_by = 'TABLE')
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- The same field's arguments and input fields bound to a column of a participant's own table that the
-- field's filter compares nowhere, no row input standing for them, at the element as written, where
-- the element carries no @condition of its own, which the arm above reports, and is no @lookupKey,
-- which a lookup reads. One bound to a column the interface's table alone has is COLUMN_UNRESOLVED
-- already.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'JOINED_TABLE_CONDITION_UNSUPPORTED', MIN(f.coordinate), 'occurrence-bindings'
  FROM graphitron_occurrence f
  JOIN graphitron_occurrence o
    ON o.graph_name = f.graph_name AND o.field_coordinate = f.coordinate AND o.coordinate <> f.coordinate
  JOIN graphitron_occurrence_column c ON c.graph_name = o.graph_name AND c.coordinate = o.coordinate
  JOIN graphitron_occurrence_participant x
    ON x.graph_name = f.graph_name AND x.coordinate = f.coordinate
   AND x.recognized_by = 'DISCRIMINATOR' AND x.table_name <> x.base_name
   AND x.table_source_name = c.table_source_name AND x.table_schema = c.table_schema
   AND x.table_name = c.table_name
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE f.graph_name = ?1 AND f.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant y
                    WHERE y.graph_name = f.graph_name AND y.coordinate = f.coordinate
                      AND y.recognized_by = 'TABLE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_row_input ri
                    WHERE ri.graph_name = o.graph_name AND ri.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_authored da
                    WHERE da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
                      AND da.directive_name IN ('condition', 'lookupKey'))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
