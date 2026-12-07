-- Parameter build defect rule: the rows the occurrence-builds stage writes into
-- graphitron_entry_defect. For example a @service parameter taking an input object as the map graphql-
-- java delivers gives one SERVICE_INPUT_AS_MAP row at the parameter.
-- A @service parameter taking an input object as the map graphql-java delivers, or as Object, or a
-- list of either: a map at the service boundary is a permanent anti-pattern, the service taking a
-- typed bean, or, for open-ended JSON, a custom scalar. A @condition takes the map. At the argument or
-- input field, the detail the parameter's type as declared.
SELECT cp.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_INPUT_AS_MAP' AS code,
       MIN(mp.parameter_type) AS detail,
       'occurrence-builds' AS stage
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_call_method s
    ON s.graph_name = cp.graph_name AND s.coordinate = cp.coordinate AND s.call = cp.call
   AND s.call_kind = 'SERVICE'
  JOIN code_method_parameter mp
    ON mp.source_name = s.method_source_name AND mp.class_name = s.method_class_name
   AND mp.method_name = s.method_name AND mp.descriptor = s.method_descriptor
   AND mp.position = cp.position
  JOIN graphitron_occurrence o ON o.graph_name = cp.graph_name AND o.coordinate = cp.landing_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  -- The occurrence's element is an argument or an input field, never both, so at most one of these
  -- matches; the type it names must be an input object. Joined rather than tested in a correlated
  -- EXISTS over a union, which H2 re-ran per candidate pair once the stage's graph filter was pushed in.
  LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = o.graph_name AND t.type_name = COALESCE(a.named_type, f.named_type)
   AND t.kind = 'INPUT_OBJECT'
 WHERE cp.graph_name = ?1 AND cp.fill = 'ARGUMENT'
   -- The map or Object itself, whatever it holds, or a list of either.
   AND (mp.erased_class IN ('java.util.Map', 'java.lang.Object')
        OR mp.element_class IN ('java.util.Map', 'java.lang.Object'))
 GROUP BY cp.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A @condition's parameter taking a jOOQ record, built from an input object: a condition takes the
-- delivered map or a bean, a record being a row to write rather than a filter's values. At the
-- argument, the detail the record class.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'CONDITION_PARAMETER_RECORD', MIN(b.class_name), 'occurrence-builds'
  FROM graphitron_occurrence_built_class b
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE b.graph_name = ?1 AND b.declared_via = 'PARAMETER'
   AND b.record_table IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter cp
                 JOIN graphitron_occurrence_call_method s
                   ON s.graph_name = cp.graph_name AND s.coordinate = cp.coordinate AND s.call = cp.call
                  AND s.call_kind = 'CONDITION'
                WHERE cp.graph_name = b.graph_name AND cp.landing_coordinate = b.coordinate
                  AND cp.fill = 'ARGUMENT')
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A validating root @service whose call takes a jOOQ record one of whose written columns the record
-- reads through no public getter, at the field: the VALIDATION pre-step checks a record one written
-- column at a time through the getter's Bean Validation property, so a column with none goes
-- unchecked. A warning, once per field, each field being a place the check does not run; the
-- columns are graphitron_entry_defect_column's, the detail the first.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'VALIDATION_COLUMN_UNCHECKED', MIN(oc.column_name), 'occurrence-builds'
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_call_declared_parameter dp
    ON dp.graph_name = cp.graph_name AND dp.coordinate = cp.coordinate AND dp.call = cp.call
   AND dp.position = cp.position AND dp.record_table IS NOT NULL
  JOIN graphitron_occurrence fo ON fo.graph_name = cp.graph_name AND fo.coordinate = cp.coordinate
  JOIN graphql_ast_element_entry el
    ON el.graph_name = fo.graph_name AND el.coordinate = fo.element_coordinate
  JOIN graphitron_occurrence w
    ON w.graph_name = cp.graph_name AND w.parent_coordinate = cp.landing_coordinate
  JOIN graphitron_occurrence_column oc
    ON oc.graph_name = w.graph_name AND oc.coordinate = w.coordinate
   AND oc.table_source_name = dp.record_source_name AND oc.table_schema = dp.record_schema
   AND oc.table_name = dp.record_table
 WHERE cp.graph_name = ?1 AND cp.fill = 'ARGUMENT'
   -- A call at a validating root service's field.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_service v
                 JOIN graphitron_occurrence_producer p
                   ON p.graph_name = v.graph_name AND p.coordinate = v.coordinate AND p.start = 'ROOT'
                WHERE v.graph_name = cp.graph_name AND v.coordinate = cp.coordinate AND v.validates)
   AND NOT EXISTS (SELECT 1 FROM sql_column_record_accessor a
                    WHERE a.source_name = oc.table_source_name AND a.table_schema = oc.table_schema
                      AND a.table_name = oc.table_name AND a.column_name = oc.column_name)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
