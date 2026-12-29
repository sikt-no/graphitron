-- The argMapping entries the occurrence-bindings stage refuses, one row per entry and code: the
-- stage raises the string's defect once per code from these rows, each row's detail a part of that
-- defect's, at the entry's position. The $parentKeys entries first; where the fill rule wrote a
-- SOURCE fill, the pair is judged off graphitron_condition_parent_keys_fill, which the stage stores
-- first. Then a @construct's entries that land nowhere, off the landings the stage stores first, and last,
-- of no argMapping, the slots a @pivot has no token for, gives one token twice or gives one its on:
-- column cannot hold, a part per slot.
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
  UNION ALL
  (
  -- Not an argMapping entry: a slot under a stored pivot that no value of its vocabulary is named as,
  -- so nothing says which rows it picks. At the @pivot, the type being reusable under a pivot whose
  -- vocabulary names it. A part per such slot, in the order the type declares them, the detail the
  -- slot. A slot claiming a value of its own reads that and picks no rows.
  SELECT p.graph_name, d.source_name, d.source_line, d.source_column, s.ordinal,
         'PIVOT_SLOT_NOT_IN_VOCABULARY', s.field_name
    FROM graphitron_occurrence_pivot p
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
    JOIN graphql_directive_application d
      ON d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate AND d.directive_name = 'pivot'
     AND d.ordinal = 0
    JOIN graphitron_ast_pivot_entry a
      ON a.graph_name = d.graph_name AND a.source_name = d.source_name
     AND a.source_line = d.source_line AND a.source_column = d.source_column
    JOIN graphitron_type v
      ON v.graph_name = a.graph_name AND v.type_name = a.vocabulary_ref AND v.kind = 'ENUM'
    JOIN graphitron_field s
      ON s.graph_name = p.graph_name AND s.type_name = p.target_type AND s.is_list = FALSE
   WHERE p.graph_name = ?1
     AND EXISTS (SELECT 1 FROM graphitron_type st
                  WHERE st.graph_name = s.graph_name AND st.type_name = s.named_type AND st.kind = 'SCALAR')
     AND NOT EXISTS (SELECT 1 FROM graphitron_enum_value ev
                      WHERE ev.graph_name = v.graph_name AND ev.type_name = v.type_name
                        AND ev.value_name = s.field_name)
     AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                      WHERE x.graph_name = s.graph_name AND x.coordinate = s.coordinate AND x.kind <> 'COLUMN')
     AND NOT EXISTS (SELECT 1 FROM graphql_directive_application y
                      WHERE y.graph_name = s.graph_name AND y.coordinate = s.coordinate
                        AND y.directive_name IN ('service', 'routine'))
     AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                      WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
  UNION ALL
  -- Slots of one pivot picking their rows by one token, so they would answer the same value: a part per
  -- slot, the detail the slot and the token.
  SELECT p.graph_name, d.source_name, d.source_line, d.source_column, s.ordinal,
         'PIVOT_SLOT_TOKEN_REPEATED', s.field_name || ': ' || sl.token
    FROM graphitron_occurrence_pivot p
    JOIN graphitron_occurrence po ON po.graph_name = p.graph_name AND po.coordinate = p.coordinate
    JOIN graphql_directive_application d
      ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate AND d.directive_name = 'pivot'
     AND d.ordinal = 0
    JOIN graphitron_occurrence o
      ON o.graph_name = p.graph_name AND o.parent_coordinate = p.coordinate AND o.kind = 'FIELD'
    JOIN graphitron_occurrence_pivot_slot sl ON sl.graph_name = o.graph_name AND sl.coordinate = o.coordinate
    JOIN graphitron_field s ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
   WHERE p.graph_name = ?1
     AND EXISTS (SELECT 1 FROM graphitron_occurrence o2
                   JOIN graphitron_occurrence_pivot_slot s2
                     ON s2.graph_name = o2.graph_name AND s2.coordinate = o2.coordinate
                  WHERE o2.graph_name = o.graph_name AND o2.parent_coordinate = o.parent_coordinate
                    AND o2.coordinate <> o.coordinate AND s2.token = sl.token)
     AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                      WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
  UNION ALL
  -- A slot whose token is no value of the column on: names, which jOOQ would compare as null or as
  -- another number. jOOQ reads a token as the type it exchanges with the database, so a column a
  -- converter binds to text is judged by the type behind it. A boolean is one of the common spellings, a
  -- whole number has digits alone and fits its column's class, any other number may have a fraction, and
  -- a database enum's value is one the type declares. A column of any other type is not judged: text
  -- takes any token, and one no token is converted to is PIVOT_ON_TYPE_UNSUPPORTED's. A part per slot,
  -- the detail the slot and its token.
  SELECT p.graph_name, d.source_name, d.source_line, d.source_column, s.ordinal,
         'PIVOT_SLOT_TOKEN_UNREADABLE', s.field_name || ': ' || sl.token
    FROM graphitron_occurrence_pivot p
    JOIN graphitron_occurrence po ON po.graph_name = p.graph_name AND po.coordinate = p.coordinate
    JOIN graphql_directive_application d
      ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate AND d.directive_name = 'pivot'
     AND d.ordinal = 0
    JOIN graphitron_occurrence_pivot_slot sl ON sl.graph_name = p.graph_name AND sl.pivot_coordinate = p.coordinate
    JOIN graphitron_occurrence o ON o.graph_name = sl.graph_name AND o.coordinate = sl.coordinate
    JOIN graphitron_field s ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
   WHERE p.graph_name = ?1
     AND EXISTS (
         SELECT 1 FROM sql_column sc
          WHERE sc.source_name = p.table_source_name AND sc.table_schema = p.table_schema
            AND sc.table_name = p.table_name AND sc.column_name = p.on_column_name
            AND (sc.binding_type = sc.database_type OR sc.binding_type = 'java.lang.String')
            AND (CASE
                 WHEN sc.database_type = 'java.lang.Boolean' THEN
                   CASE WHEN LOWER(sl.token) IN ('true', 't', 'yes', 'y', 'on', '1',
                                                 'false', 'f', 'no', 'n', 'off', '0') THEN 0 ELSE 1 END
                 WHEN sc.database_type IN ('java.lang.Byte', 'java.lang.Short', 'java.lang.Integer', 'java.lang.Long') THEN
                   CASE WHEN NOT REGEXP_LIKE(sl.token, '^[+-]?[0-9]+$') OR CHAR_LENGTH(sl.token) > 30 THEN 1
                        WHEN CAST(sl.token AS NUMERIC(38, 0)) BETWEEN
                             CASE sc.database_type WHEN 'java.lang.Byte' THEN -128 WHEN 'java.lang.Short' THEN -32768
                                  WHEN 'java.lang.Integer' THEN -2147483648 ELSE -9223372036854775808 END
                         AND CASE sc.database_type WHEN 'java.lang.Byte' THEN 127 WHEN 'java.lang.Short' THEN 32767
                                  WHEN 'java.lang.Integer' THEN 2147483647 ELSE 9223372036854775807 END THEN 0
                        ELSE 1 END
                 WHEN sc.database_type = 'java.math.BigInteger' THEN
                   CASE WHEN REGEXP_LIKE(sl.token, '^[+-]?[0-9]+$') THEN 0 ELSE 1 END
                 WHEN sc.database_type IN ('java.math.BigDecimal', 'java.lang.Double', 'java.lang.Float') THEN
                   CASE WHEN REGEXP_LIKE(sl.token, '^[+-]?[0-9]+(\.[0-9]+)?$') THEN 0 ELSE 1 END
                 ELSE 0 END = 1
                 OR EXISTS (SELECT 1 FROM sql_enum_binding eb
                             WHERE eb.source_name = sc.source_name AND eb.class_fqn = sc.database_type
                               AND eb.type_name IS NOT NULL
                               AND NOT EXISTS (SELECT 1 FROM sql_enum_binding_literal l
                                                WHERE l.source_name = eb.source_name AND l.class_fqn = eb.class_fqn
                                                  AND l.literal = sl.token))))
     AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                      WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
  )
  ) d
 WHERE d.graph_name = ?1
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column, d.position, d.code
