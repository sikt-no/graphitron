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
  FROM graphitron_occurrence_binding_parameter cp
  JOIN graphitron_occurrence_call_method s
    ON s.graph_name = cp.graph_name AND s.coordinate = cp.call_coordinate AND s.call = cp.call
   AND s.call_kind = 'SERVICE'
  JOIN code_method_parameter mp
    ON mp.source_name = s.method_source_name AND mp.class_name = s.method_class_name
   AND mp.method_name = s.method_name AND mp.descriptor = s.method_descriptor
   AND mp.position = cp.position
  JOIN graphitron_occurrence o ON o.graph_name = cp.graph_name AND o.coordinate = cp.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  -- The occurrence's element is an argument or an input field, never both, so at most one of these
  -- matches; the type it names must be an input object. Joined rather than tested in a correlated
  -- EXISTS over a union, which H2 re-ran per candidate pair once the stage's graph filter was pushed in.
  LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = o.graph_name AND t.type_name = COALESCE(a.named_type, f.named_type)
   AND t.kind = 'INPUT_OBJECT'
 WHERE cp.graph_name = ?1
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
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_binding_parameter cp
                 JOIN graphitron_occurrence_call_method s
                   ON s.graph_name = cp.graph_name AND s.coordinate = cp.call_coordinate AND s.call = cp.call
                  AND s.call_kind = 'CONDITION'
                WHERE cp.graph_name = b.graph_name AND cp.coordinate = b.coordinate
                 )
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A validating root @service whose call takes a jOOQ record one of whose written columns the record
-- reads through no public getter, at the field: the VALIDATION pre-step checks a record one written
-- column at a time through the getter's Bean Validation property, so a column with none goes
-- unchecked. A warning, once per field, each field being a place the check does not run; the
-- columns are graphitron_entry_defect_column's, the detail the first.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'VALIDATION_COLUMN_UNCHECKED', MIN(oc.column_name), 'occurrence-builds'
  FROM graphitron_occurrence_binding_parameter cp
  JOIN graphitron_occurrence_call_declared_parameter dp
    ON dp.graph_name = cp.graph_name AND dp.coordinate = cp.call_coordinate AND dp.call = cp.call
   AND dp.position = cp.position AND dp.record_table IS NOT NULL
  JOIN graphitron_occurrence fo ON fo.graph_name = cp.graph_name AND fo.coordinate = cp.call_coordinate
  JOIN graphql_ast_element_entry el
    ON el.graph_name = fo.graph_name AND el.coordinate = fo.element_coordinate
  JOIN graphitron_occurrence w
    ON w.graph_name = cp.graph_name AND w.parent_coordinate = cp.coordinate
  JOIN graphitron_occurrence_column oc
    ON oc.graph_name = w.graph_name AND oc.coordinate = w.coordinate
   AND oc.table_source_name = dp.record_source_name AND oc.table_schema = dp.record_schema
   AND oc.table_name = dp.record_table
 WHERE cp.graph_name = ?1
   -- A call at a validating root service's field.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_service v
                 JOIN graphitron_occurrence_producer p
                   ON p.graph_name = v.graph_name AND p.coordinate = v.coordinate AND p.start = 'ROOT'
                WHERE v.graph_name = cp.graph_name AND v.coordinate = cp.call_coordinate AND v.validates)
   AND NOT EXISTS (SELECT 1 FROM sql_column_record_accessor a
                    WHERE a.source_name = oc.table_source_name AND a.table_schema = oc.table_schema
                      AND a.table_name = oc.table_name AND a.column_name = oc.column_name)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A primitive parameter bound to a value the client may leave out or send as null: an argument or input
-- field whose type, or that of an input object above it, is nullable, reaching a parameter declared
-- int, boolean or another primitive, which has no null to take. A generated scalar's component is the
-- decoded scalar's to state. At the argument or input field, the detail the parameter's type.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'PRIMITIVE_BOUND_TO_NULLABLE', MIN(dc.declared_class), 'occurrence-builds'
  FROM graphitron_occurrence_binding_parameter cp
  JOIN graphitron_occurrence_binding_extraction e
    ON e.graph_name = cp.graph_name AND e.coordinate = cp.coordinate AND e.bound = cp.bound
  JOIN graphitron_occurrence_call_declared_parameter_class dc
    ON dc.graph_name = cp.graph_name AND dc.coordinate = cp.call_coordinate AND dc.call = cp.call
   AND dc.position = cp.position
  JOIN graphitron_occurrence o ON o.graph_name = cp.graph_name AND o.coordinate = cp.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE cp.graph_name = ?1 AND e.extraction <> 'SCALAR_COMPONENT'
   AND dc.declared_class IN ('boolean', 'byte', 'char', 'short', 'int', 'long', 'float', 'double')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                WHERE st.graph_name = cp.graph_name AND st.coordinate = cp.coordinate AND NOT st.non_null)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- The same at a member of the class an input object is built into: an input field of a nullable type
-- filling a primitive record component or setter, or one read through a nullable grouping inside the
-- object, any step below the occurrence the object is built at. A step above it leaves the whole
-- object absent, which a primitive member never meets. At the input field, the detail the member's
-- type.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'PRIMITIVE_BOUND_TO_NULLABLE', MIN(ws.slot_type), 'occurrence-builds'
  FROM graphitron_occurrence_binding_member bm
  JOIN code_write_slot ws
    ON ws.source_name = bm.slot_source_name AND ws.class_name = bm.class_name
   AND ws.method_name = bm.slot_method_name AND ws.descriptor = bm.slot_descriptor
   AND ws.position = bm.slot_position
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = bm.graph_name AND bc.coordinate = bm.parent_coordinate AND bc.class_name = bm.class_name
  JOIN graphitron_occurrence o ON o.graph_name = bm.graph_name AND o.coordinate = bm.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE bm.graph_name = ?1
   AND ws.slot_type IN ('boolean', 'byte', 'char', 'short', 'int', 'long', 'float', 'double')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                 JOIN graphitron_occurrence_argument_step b0
                   ON b0.graph_name = st.graph_name AND b0.coordinate = st.coordinate
                  AND b0.step_coordinate = bc.built_at
                WHERE st.graph_name = bm.graph_name AND st.coordinate = bm.coordinate
                  AND st.depth > b0.depth AND NOT st.non_null)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
