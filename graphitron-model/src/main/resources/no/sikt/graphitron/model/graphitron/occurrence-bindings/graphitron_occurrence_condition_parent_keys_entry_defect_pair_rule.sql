-- The entries under the occurrence-bindings stage's $parentKeys defects, one row per entry and code,
-- which ArgMappingPairDefects writes under the strings
-- graphitron_occurrence_condition_parent_keys_entry_defect_rule raises from the same statement.
WITH
-- The SOURCE fills a $parentKeys pair under @condition wrote, one per occurrence the pair is written
-- for, with what the parameter is declared as and the table the batch is keyed on.
filled (graph_name, source_name, source_line, source_column, position, erased_class, element_class,
        method_source_name, method_class_name, method_name, method_descriptor, parameter_position,
        key_source_name, key_schema, key_table) AS (
  SELECT DISTINCT pr.graph_name, pr.source_name, pr.source_line, pr.source_column, pr.position, mp.erased_class,
         mp.element_class, cm.method_source_name, cm.method_class_name, cm.method_name, cm.method_descriptor,
         cp.position, l.key_source_name, l.key_schema, l.key_table
    FROM graphitron_argmapping_pair pr
    JOIN graphitron_occurrence o ON o.graph_name = pr.graph_name AND o.element_coordinate = pr.coordinate
    JOIN graphitron_occurrence_call_parameter cp
      ON cp.graph_name = o.graph_name AND cp.coordinate = o.coordinate AND cp.call_kind = 'CONDITION'
     AND cp.fill = 'SOURCE' AND cp.parameter_name = pr.target_name
    JOIN graphitron_occurrence_call_method cm
      ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
    JOIN code_method_parameter mp
      ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
     AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor AND mp.position = cp.position
    JOIN graphitron_occurrence_producer_lift l
      ON l.graph_name = o.graph_name AND l.coordinate = o.field_coordinate
   WHERE pr.graph_name = ?1 AND pr.directive_name = 'condition' AND pr.owner = 'condition'
     AND pr.target_kind = 'NAME' AND pr.bound_to = '$parentKeys'
)
-- One row per entry and code, the detail the least of the code's at the entry, where the stage's
-- rule raised that code at the entry's string.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, d.position, d.code,
       CAST(?2 AS VARCHAR) AS stage, MIN(d.detail) AS detail
  FROM (
  -- The arms are bracketed as a balanced tree. The first two read each occurrence a $parentKeys pair
  -- under @condition is written for where the fill rule wrote no SOURCE fill for it: no batch keyed on
  -- the parent's own key is there.
  (
  -- No batch whose statement graphitron builds: the field the condition folds into is no child
  -- producer of a SELECT or a LOOKUP, a root, an inline child or a @service among them. The detail
  -- is the field.
  SELECT u.graph_name, u.source_name, u.source_line, u.source_column, u.position,
         'CONDITION_PARENT_KEYS_WITHOUT_BATCH' AS code, o.field_coordinate AS detail
    FROM graphitron_argmapping_pair u
    JOIN graphitron_occurrence o ON o.graph_name = u.graph_name AND o.element_coordinate = u.coordinate
   WHERE u.graph_name = ?1 AND u.directive_name = 'condition' AND u.owner = 'condition'
     AND u.target_kind = 'NAME' AND u.bound_to = '$parentKeys'
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter cp
                      WHERE cp.graph_name = o.graph_name AND cp.coordinate = o.coordinate
                        AND cp.call_kind = 'CONDITION' AND cp.fill = 'SOURCE'
                        AND cp.parameter_name = u.target_name)
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                      WHERE p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
                        AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP'))
  UNION ALL
  -- A batch keyed on another table than the parent's, through a member handing over records, or on
  -- no primary key: a load or lift whose key table is not the one the field's values are read from,
  -- one read through a member, or none stated at all. The detail is the table the batch is keyed on,
  -- none where no load or lift is stated.
  SELECT u.graph_name, u.source_name, u.source_line, u.source_column, u.position,
         'CONDITION_PARENT_KEYS_NOT_PARENT_KEY', l.key_table
    FROM graphitron_argmapping_pair u
    JOIN graphitron_occurrence o ON o.graph_name = u.graph_name AND o.element_coordinate = u.coordinate
    JOIN graphitron_occurrence_producer p
      ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
     AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
    LEFT JOIN graphitron_occurrence_producer_lift l
      ON l.graph_name = p.graph_name AND l.coordinate = p.coordinate
   WHERE u.graph_name = ?1 AND u.directive_name = 'condition' AND u.owner = 'condition'
     AND u.target_kind = 'NAME' AND u.bound_to = '$parentKeys'
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter cp
                      WHERE cp.graph_name = o.graph_name AND cp.coordinate = o.coordinate
                        AND cp.call_kind = 'CONDITION' AND cp.fill = 'SOURCE'
                        AND cp.parameter_name = u.target_name)
     AND (l.coordinate IS NULL OR l.read <> 'COLUMNS' OR l.key_constraint IS NULL
      OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                      WHERE st.graph_name = l.graph_name AND st.coordinate = l.coordinate
                        AND st.table_source_name = l.key_source_name AND st.table_schema = l.key_schema
                        AND st.table_name = l.key_table))
  )
  UNION ALL
  (
  -- The keys in a shape nothing puts a parent's key into: not a Set or a List, or of an element that
  -- is neither a jOOQ table record nor a RowN or RecordN of the key columns. The rule a child
  -- @service's keys are judged by. The detail is the element, the container where there is none.
  SELECT f.graph_name, f.source_name, f.source_line, f.source_column, f.position, 'SERVICE_SOURCES_NOT_KEYS',
         COALESCE(f.element_class, f.erased_class)
    FROM filled f
   WHERE NOT (f.erased_class IN ('java.util.Set', 'java.util.List') AND f.element_class IS NOT NULL
              AND (REGEXP_LIKE(f.element_class, '^org\.jooq\.(Record|Row)[0-9]+$')
                   OR EXISTS (SELECT 1 FROM graphitron_call_parameter_table kt
                               WHERE kt.graph_name = f.graph_name AND kt.source_name = f.method_source_name
                                 AND kt.class_name = f.method_class_name AND kt.method_name = f.method_name
                                 AND kt.descriptor = f.method_descriptor AND kt.position = f.parameter_position
                                 AND kt.fit = 'RECORD')))
  UNION ALL
  -- The parents taken as records of another table than the one the batch is keyed on. The detail
  -- is the record class.
  SELECT f.graph_name, f.source_name, f.source_line, f.source_column, f.position,
         'SERVICE_SOURCES_OTHER_TABLE', f.element_class
    FROM filled f
    JOIN graphitron_call_parameter_table kt
      ON kt.graph_name = f.graph_name AND kt.source_name = f.method_source_name
     AND kt.class_name = f.method_class_name AND kt.method_name = f.method_name
     AND kt.descriptor = f.method_descriptor AND kt.position = f.parameter_position AND kt.fit = 'RECORD'
   WHERE f.erased_class IN ('java.util.Set', 'java.util.List')
     AND NOT (kt.table_source_name = f.key_source_name AND kt.table_schema = f.key_schema
              AND kt.table_name = f.key_table)
  UNION ALL
  -- One field whose occurrences are batched on the keys of different tables: a nesting type reached
  -- under two parents keyed apart. The field has one condition method, and the keys it takes are
  -- typed by the key, so no one method serves both. The detail is the first of the tables.
  SELECT f.graph_name, f.source_name, f.source_line, f.source_column, f.position,
         'CONDITION_PARENT_KEYS_SEVERAL_KEYS_UNSUPPORTED', MIN(f.key_table)
    FROM filled f
   GROUP BY f.graph_name, f.source_name, f.source_line, f.source_column, f.position
  HAVING COUNT(DISTINCT f.key_source_name || '.' || f.key_schema || '.' || f.key_table) > 1
  )
  ) d
 WHERE d.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd
                    WHERE pd.graph_name = ?1 AND pd.source_name = d.source_name
                      AND pd.source_line = d.source_line AND pd.source_column = d.source_column
                      AND pd.code = d.code AND pd.stage = ?2)
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column, d.position, d.code
