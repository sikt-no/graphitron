-- Joined-table condition defect rule: the rows the occurrence-bindings stage writes into
-- graphitron_entry_defect.
-- A field returning an interface whose participants a discriminator tells apart on its table, one of
-- them on a table of its own, reads its rows off the interface's table, and narrows them by no
-- @condition: one written on the field, on one of its arguments or on an input field under one is
-- never called on the interface's table, so the field would answer rows its filter excludes. Refused
-- at the @condition as written. An argument or input field compared to a column lands on the
-- interface's table and is compared there, or is COLUMN_UNRESOLVED where that table has no such
-- column. A read whose participants are all on the interface's table is not refused, and neither is
-- one over several tables, which a participant read off its own table tells apart. The detail is the
-- field, the first by name where an input field is read under several.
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
