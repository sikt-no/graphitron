-- The argMapping entries the occurrence-bindings stage refuses, one row per entry and code: the
-- stage raises the string's defect once per code from these rows, each row's detail a part of that
-- defect's, at the entry's position. The $parentKeys entries first; where the fill rule wrote a
-- SOURCE fill, the pair is judged off graphitron_condition_parent_keys_fill, which the stage stores
-- first. Last a @construct's entries that land nowhere, off the landings the stage stores first.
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
  -- a key other than the parent's primary key: a load or lift whose key table is not the one the
  -- field's values are read from, one read through a member, one keyed on a unique key a one-hop path
  -- leaves the parent by, or none stated at all. The detail is the table the batch is keyed on,
  -- none where no load or lift is stated.
  SELECT u.graph_name, u.source_name, u.source_line, u.source_column, u.position,
         'CONDITION_PARENT_KEYS_NOT_PARENT_KEY', l.key_table
    FROM graphitron_argmapping_pair u
    JOIN graphitron_occurrence o ON o.graph_name = u.graph_name AND o.element_coordinate = u.coordinate
    JOIN graphitron_occurrence_producer p
      ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
     AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
    LEFT JOIN graphitron_occurrence_source_key l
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
      OR NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                      WHERE pk.source_name = l.key_source_name AND pk.table_schema = l.key_schema
                        AND pk.table_name = l.key_table AND pk.constraint_name = l.key_constraint)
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
  -- A @construct's entry landing nowhere in the parent of an occurrence of its field, as
  -- graphitron_argmapping_landing states where each entry lands: the construct entries' slice of the
  -- refusal argmapping-landings makes of an argument path, judged here because a construct's landings
  -- are written here, once the depths have said what each parent is. Judged where the parent is one
  -- table's row or an object of a class the graph reads: no source or an unknown class is
  -- CONSTRUCT_SOURCE_UNSUPPORTED's, and a row of several tables is not judged. The detail is the
  -- right-hand side as written, and under an object the object's class. Where the path stops at a
  -- name several members of the class it is looked up on answer, its lookup says so, and the detail
  -- names the name and that class; a path stops at the first such name, so an entry has at most one.
  SELECT c.graph_name, p.source_name, p.source_line, p.source_column, p.position,
         'ARGMAPPING_PATH_UNRESOLVED',
         p.bound_to || COALESCE(' on ' || so.class_name, '')
           || COALESCE(', where ' || al.slot_name || ' names several members of ' || al.class_name, '')
    FROM graphitron_argmapping_entry_call c
    JOIN graphitron_argmapping_pair p
      ON p.graph_name = c.graph_name AND p.coordinate = c.coordinate AND p.directive_name = c.directive_name
     AND p.ordinal = c.ordinal AND p.owner = c.owner AND p.target_kind = c.target_kind
     AND p.target_name = c.target_name
    JOIN graphitron_occurrence_source s
      ON s.graph_name = c.graph_name AND s.coordinate = c.call_coordinate
    LEFT JOIN graphitron_occurrence_source_object so
      ON so.graph_name = s.graph_name AND so.coordinate = s.coordinate
    LEFT JOIN graphitron_argmapping_landing_accessor_lookup al
      ON al.graph_name = c.graph_name AND al.coordinate = c.coordinate AND al.directive_name = c.directive_name
     AND al.ordinal = c.ordinal AND al.owner = c.owner AND al.target_kind = c.target_kind
     AND al.target_name = c.target_name AND al.call_coordinate = c.call_coordinate AND al.reach > 1
   WHERE c.graph_name = ?1 AND c.directive_name = 'construct'
     AND (so.class_name IS NOT NULL OR s.tables = 'ONE')
     AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                      WHERE l.graph_name = c.graph_name AND l.coordinate = c.coordinate
                        AND l.directive_name = c.directive_name AND l.ordinal = c.ordinal
                        AND l.owner = c.owner AND l.target_kind = c.target_kind
                        AND l.target_name = c.target_name AND l.call_coordinate = c.call_coordinate)
  )
  ) d
 WHERE d.graph_name = ?1
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column, d.position, d.code
