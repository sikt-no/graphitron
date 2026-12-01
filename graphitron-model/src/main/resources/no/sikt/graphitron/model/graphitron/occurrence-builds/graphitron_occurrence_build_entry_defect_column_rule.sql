-- The columns a VALIDATION_COLUMN_UNCHECKED names, the rows the occurrence-builds stage writes into
-- graphitron_entry_defect_column: each written column of the validated record that the record reads
-- through no getter. For example renamed_getter_draft.description under the
-- VALIDATION_COLUMN_UNCHECKED at Mutation.saveDrafts. Written under the defect the stage ?3 raised
-- and marked in this reading, with that stage.
SELECT DISTINCT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'VALIDATION_COLUMN_UNCHECKED' AS code,
       CAST(?3 AS VARCHAR) AS stage,
       oc.table_source_name,
       oc.table_schema,
       oc.table_name,
       oc.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer_service v
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = v.graph_name AND p.coordinate = v.coordinate AND p.start = 'ROOT'
  JOIN graphitron_occurrence fo ON fo.graph_name = v.graph_name AND fo.coordinate = v.coordinate
  JOIN graphql_ast_element_entry el
    ON el.graph_name = fo.graph_name AND el.coordinate = fo.element_coordinate
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = v.graph_name AND cp.coordinate = v.coordinate AND cp.record_table IS NOT NULL
  JOIN graphitron_occurrence w
    ON w.graph_name = cp.graph_name AND w.parent_coordinate = cp.landing_coordinate
  JOIN graphitron_occurrence_column oc
    ON oc.graph_name = w.graph_name AND oc.coordinate = w.coordinate
   AND oc.table_source_name = cp.record_source_name AND oc.table_schema = cp.record_schema
   AND oc.table_name = cp.record_table
  JOIN graphitron_entry_defect d
    ON d.graph_name = ?1 AND d.graph_name = el.graph_name AND d.source_name = el.source_name AND d.source_line = el.source_line
   AND d.source_column = el.source_column AND d.code = 'VALIDATION_COLUMN_UNCHECKED' AND d.stage = ?3
   AND d.touched_at = ?2
 WHERE v.graph_name = ?1 AND v.validates
   AND NOT EXISTS (SELECT 1 FROM sql_column_record_accessor a
                    WHERE a.source_name = oc.table_source_name AND a.table_schema = oc.table_schema
                      AND a.table_name = oc.table_name AND a.column_name = oc.column_name)
