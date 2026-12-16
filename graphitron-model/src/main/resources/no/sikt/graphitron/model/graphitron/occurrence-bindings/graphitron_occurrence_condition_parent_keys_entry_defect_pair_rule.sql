-- The argMapping entries the occurrence-bindings stage refuses, one row per entry and code: the
-- stage raises the string's defect once per code from these rows, each row's detail a part of that
-- defect's, at the entry's position. The $parentKeys entries first; where the fill rule wrote a
-- SOURCE fill, the pair is judged off graphitron_condition_parent_keys_fill, which the stage stores
-- first. Last a @construct's entries, each path looked up on the table its occurrence's row is read
-- from, beside the bindings that resolve it the same way, or as a chain of accessors on the object a
-- service hands back, off the value fills the stage stores first.
-- One row per entry and code, the detail the least of the code's at the entry.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, d.position, d.code,
       'occurrence-bindings' AS stage, MIN(d.detail) AS detail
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
                       JOIN graphitron_occurrence_call_declared_parameter dp
                         ON dp.graph_name = cp.graph_name AND dp.coordinate = cp.coordinate
                        AND dp.call = cp.call AND dp.position = cp.position
                      WHERE cp.graph_name = o.graph_name AND cp.coordinate = o.coordinate
                        AND cp.call_kind = 'CONDITION' AND cp.fill = 'SOURCE'
                        AND dp.parameter_name = u.target_name)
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
                       JOIN graphitron_occurrence_call_declared_parameter dp
                         ON dp.graph_name = cp.graph_name AND dp.coordinate = cp.coordinate
                        AND dp.call = cp.call AND dp.position = cp.position
                      WHERE cp.graph_name = o.graph_name AND cp.coordinate = o.coordinate
                        AND cp.call_kind = 'CONDITION' AND cp.fill = 'SOURCE'
                        AND dp.parameter_name = u.target_name)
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
         COALESCE(mp.element_class, mp.erased_class)
    FROM graphitron_condition_parent_keys_fill f
    JOIN code_method_parameter mp
      ON mp.source_name = f.method_source_name AND mp.class_name = f.method_class_name
     AND mp.method_name = f.method_name AND mp.descriptor = f.method_descriptor
     AND mp.position = f.parameter_position
   WHERE f.graph_name = ?1
     AND NOT (mp.erased_class IN ('java.util.Set', 'java.util.List') AND mp.element_class IS NOT NULL
              AND (REGEXP_LIKE(mp.element_class, '^org\.jooq\.(Record|Row)[0-9]+$')
                   OR EXISTS (SELECT 1 FROM graphitron_call_parameter_table kt
                               WHERE kt.graph_name = f.graph_name AND kt.source_name = f.method_source_name
                                 AND kt.class_name = f.method_class_name AND kt.method_name = f.method_name
                                 AND kt.descriptor = f.method_descriptor AND kt.position = f.parameter_position
                                 AND kt.fit = 'RECORD')))
  UNION ALL
  -- The parents taken as records of another table than the one the batch is keyed on. The detail
  -- is the record class.
  SELECT f.graph_name, f.source_name, f.source_line, f.source_column, f.position,
         'SERVICE_SOURCES_OTHER_TABLE', mp.element_class
    FROM graphitron_condition_parent_keys_fill f
    JOIN code_method_parameter mp
      ON mp.source_name = f.method_source_name AND mp.class_name = f.method_class_name
     AND mp.method_name = f.method_name AND mp.descriptor = f.method_descriptor
     AND mp.position = f.parameter_position
    JOIN graphitron_call_parameter_table kt
      ON kt.graph_name = f.graph_name AND kt.source_name = f.method_source_name
     AND kt.class_name = f.method_class_name AND kt.method_name = f.method_name
     AND kt.descriptor = f.method_descriptor AND kt.position = f.parameter_position AND kt.fit = 'RECORD'
   WHERE f.graph_name = ?1 AND mp.erased_class IN ('java.util.Set', 'java.util.List')
     AND NOT (kt.table_source_name = f.key_source_name AND kt.table_schema = f.key_schema
              AND kt.table_name = f.key_table)
  UNION ALL
  -- One field whose occurrences are batched on the keys of different tables: a nesting type reached
  -- under two parents keyed apart. The field has one condition method, and the keys it takes are
  -- typed by the key, so no one method serves both. The detail is the first of the tables.
  SELECT f.graph_name, f.source_name, f.source_line, f.source_column, f.position,
         'CONDITION_PARENT_KEYS_SEVERAL_KEYS_UNSUPPORTED', MIN(f.key_table)
    FROM graphitron_condition_parent_keys_fill f
   WHERE f.graph_name = ?1
   GROUP BY f.graph_name, f.source_name, f.source_line, f.source_column, f.position
  HAVING COUNT(DISTINCT f.key_source_name || '.' || f.key_schema || '.' || f.key_table) > 1
  )
  UNION ALL
  (
  -- A @construct's right-hand side naming no column of the table its occurrence's row is read from:
  -- the path is looked up in the parent's row, where one name is a column and anything else names
  -- nothing. Judged only where the occurrence reads a table row, the arm below judging an object and
  -- CONSTRUCT_SOURCE_UNSUPPORTED the rest. The detail is the right-hand side as written.
  SELECT p.graph_name, p.source_name, p.source_line, p.source_column, p.position,
         'ARGMAPPING_PATH_UNRESOLVED', p.bound_to
    FROM graphitron_argmapping_pair p
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.element_coordinate = p.coordinate
    JOIN graphitron_occurrence_source_table st ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
   WHERE p.graph_name = ?1 AND p.directive_name = 'construct' AND p.context = 'ROW'
     AND NOT (COALESCE(p.path_segments, 0) = 1
              AND EXISTS (SELECT 1 FROM sql_column_spelling c
                           WHERE c.source_name = st.table_source_name AND c.table_schema = st.table_schema
                             AND c.table_name = st.table_name AND c.spelling_upper = UPPER(p.path_head)))
  UNION ALL
  -- A @construct's right-hand side naming no chain of accessors on the object its occurrence reads:
  -- under a service's object each name is a member of the class the one before delivers, the first of
  -- the object's own class, which graphitron_occurrence_slot_fill_value states wherever it resolves.
  -- Judged at the slots a field under the construct reads, where a fill would sit; a pair no field
  -- reads fills nothing. The detail is the right-hand side as written and the object's class.
  SELECT p.graph_name, p.source_name, p.source_line, p.source_column, p.position,
         'ARGMAPPING_PATH_UNRESOLVED', p.bound_to || ' on ' || so.class_name
    FROM graphitron_argmapping_pair p
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.element_coordinate = p.coordinate
    JOIN graphitron_occurrence_source_object so ON so.graph_name = o.graph_name AND so.coordinate = o.coordinate
    JOIN graphitron_construct_slot cs
      ON cs.graph_name = p.graph_name AND cs.coordinate = p.coordinate AND cs.directive_name = p.directive_name
     AND cs.ordinal = p.ordinal AND cs.owner = p.owner AND cs.target_kind = p.target_kind
     AND cs.target_name = p.target_name
    JOIN graphitron_occurrence m
      ON m.graph_name = o.graph_name AND m.parent_coordinate = o.coordinate
     AND m.element_coordinate = cs.element_coordinate
   WHERE p.graph_name = ?1 AND p.directive_name = 'construct' AND p.context = 'ROW'
     AND so.class_name IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_slot_fill_value v
                      WHERE v.graph_name = m.graph_name AND v.coordinate = m.coordinate
                        AND v.position = cs.position)
  )
  ) d
 WHERE d.graph_name = ?1
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column, d.position, d.code
