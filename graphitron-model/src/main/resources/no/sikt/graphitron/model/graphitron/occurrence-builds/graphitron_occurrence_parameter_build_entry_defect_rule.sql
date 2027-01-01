-- Parameter build defect rule: the rows the occurrence-builds stage writes into
-- graphitron_entry_defect. For example a @service, a @condition or a getter's parameter taking an input object as
-- the map graphql-java delivers gives one INPUT_AS_MAP row at the argument.
-- A parameter of a @service's, a @condition's or a getter's call, or a member of a class either builds, taking an
-- input object as the map graphql-java delivers, as Object, or as a list or set of either: what
-- arrives is judged by graphitron_occurrence_value_slot, whose element class is the place's with its
-- container peeled off, and a map has no members to check against the input object, so the place
-- takes a record or a bean mirroring it. A root @routine's parameter bound to an input object is
-- PARAMETER_MISMATCH whatever its type. At the argument or input field, the detail the parameter's
-- or the member's type as declared.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'INPUT_AS_MAP' AS code,
       MIN(dc.declared_class) AS detail,
       'occurrence-builds' AS stage
  FROM graphitron_occurrence_value_slot vs
  JOIN graphitron_occurrence_value_slot_parameter vp
    ON vp.graph_name = vs.graph_name AND vp.coordinate = vs.coordinate AND vp.slot = vs.slot
  JOIN graphitron_occurrence_call_declared_parameter_class dc
    ON dc.graph_name = vp.graph_name AND dc.coordinate = vp.call_coordinate AND dc.call = vp.call
   AND dc.position = vp.position
  JOIN graphitron_occurrence_input_type it
    ON it.graph_name = vs.graph_name AND it.coordinate = vs.coordinate AND it.type_kind = 'INPUT_OBJECT'
  JOIN graphitron_occurrence o ON o.graph_name = vs.graph_name AND o.coordinate = vs.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE vs.graph_name = ?1 AND vs.kind = 'PARAMETER' AND vs.stated_by IN ('SERVICE', 'CONDITION', 'GETTER')
   AND vs.element_class IN ('java.util.Map', 'java.lang.Object')
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- The same at a member of a built class, an input field filling it with an input object.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'INPUT_AS_MAP', MIN(ws.slot_type), 'occurrence-builds'
  FROM graphitron_occurrence_value_slot vs
  JOIN graphitron_occurrence_binding_member bm
    ON bm.graph_name = vs.graph_name AND bm.coordinate = vs.coordinate AND bm.bound = vs.slot
  JOIN code_write_slot ws
    ON ws.source_name = bm.slot_source_name AND ws.class_name = bm.class_name
   AND ws.method_name = bm.slot_method_name AND ws.descriptor = bm.slot_descriptor
   AND ws.position = bm.slot_position
  JOIN graphitron_occurrence_input_type it
    ON it.graph_name = vs.graph_name AND it.coordinate = vs.coordinate AND it.type_kind = 'INPUT_OBJECT'
  JOIN graphitron_occurrence o ON o.graph_name = vs.graph_name AND o.coordinate = vs.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE vs.graph_name = ?1 AND vs.kind = 'MEMBER' AND vs.stated_by IN ('SERVICE', 'CONDITION')
   AND vs.element_class IN ('java.util.Map', 'java.lang.Object')
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A @condition's parameter taking a jOOQ record, built from an input object: a condition takes a
-- record or a bean, a jOOQ record being a row to write rather than a filter's values. At the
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
UNION ALL
-- A GraphQL enum value a @condition's parameter, or a member of a class a condition builds, takes as a
-- constant of a Java enum that declares none of its name, at the argument or input field: the value is
-- handed Enum.valueOf of its bound name, its @field(name:) or else its own, which throws. Judged where
-- the binding states ENUM_VALUE_OF and the graph read the enum class with its constants, as at a
-- service. The detail is the first such value, by coordinate.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'ENUM_CONSTANT_MISSING',
       MIN(v.coordinate),
       'occurrence-builds'
  FROM graphitron_occurrence_value_slot vs
  JOIN graphitron_occurrence_input_type it
    ON it.graph_name = vs.graph_name AND it.coordinate = vs.coordinate AND it.type_kind = 'ENUM'
  JOIN graphitron_enum_value v ON v.graph_name = it.graph_name AND v.type_name = it.type_name
  JOIN graphitron_occurrence o ON o.graph_name = vs.graph_name AND o.coordinate = vs.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE vs.graph_name = ?1 AND vs.stated_by = 'CONDITION'
   -- Handed Enum.valueOf, as the binding states.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_binding_extraction be
                WHERE be.graph_name = vs.graph_name AND be.coordinate = vs.coordinate
                  AND be.kind = vs.kind AND be.extraction = 'ENUM_VALUE_OF')
   AND EXISTS (SELECT 1 FROM code_classpath_class g
                 JOIN code_enum_constant k0 ON k0.source_name = g.source_name AND k0.class_name = g.class_name
                WHERE g.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                  AND g.class_name = vs.element_class
                  AND NOT EXISTS (SELECT 1 FROM code_enum_constant k
                                   WHERE k.source_name = g.source_name AND k.class_name = g.class_name
                                     AND k.constant_name = v.runtime_name))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
