-- Pivot column defect table rule: the rows the occurrence-bindings stage writes into
-- graphitron_entry_defect_table, the table a @pivot's on: or value: was looked for in, under the
-- COLUMN_UNRESOLVED the stage ?2 raised at the argument. For example on: "language" over
-- film_translation gives a row naming film_translation, whose columns the message then suggests. A
-- field whose occurrences reach several tables gives a row for each lacking the column.
SELECT DISTINCT a.graph_name, a.source_name, a.source_line, a.source_column, 'COLUMN_UNRESOLVED' AS code,
       CAST(?2 AS VARCHAR) AS stage, jp.target_source_name AS table_source_name,
       jp.target_schema AS table_schema, jp.target_table AS table_name
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_ast_applied_argument_entry a
    ON a.graph_name = p.graph_name AND a.source_name = p.source_name
   AND a.parent_line = p.source_line AND a.parent_column = p.source_column AND a.name IN ('on', 'value')
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column AND d.ordinal = 0
  JOIN graphitron_occurrence o
    ON o.graph_name = d.graph_name AND o.element_coordinate = d.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_join_path jp ON jp.graph_name = o.graph_name AND jp.coordinate = o.coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM sql_column_spelling cs
                    WHERE cs.source_name = jp.target_source_name AND cs.table_schema = jp.target_schema
                      AND cs.table_name = jp.target_table
                      AND cs.spelling_upper = UPPER(CASE a.name WHEN 'on' THEN p.on_column ELSE p.value_column END))
   -- Under the defect the stage ?2 raised.
   AND EXISTS (SELECT 1 FROM graphitron_entry_defect e
                WHERE e.graph_name = a.graph_name AND e.source_name = a.source_name
                  AND e.source_line = a.source_line AND e.source_column = a.source_column
                  AND e.code = 'COLUMN_UNRESOLVED' AND e.stage = ?2)
