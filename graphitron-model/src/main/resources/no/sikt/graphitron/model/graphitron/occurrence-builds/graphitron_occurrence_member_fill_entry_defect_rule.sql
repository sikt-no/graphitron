-- Member fill defect rule: the rows the occurrence-builds stage writes into graphitron_entry_defect.
-- For example two input fields filling one member of one object give one MEMBER_FILLED_TWICE row at
-- the second.
-- The class an input object is built into, where nothing says how to make one: no public
-- constructor the code census can call, or a class no entry of the graph declares. At the argument or
-- input field built into it, the detail the class. A jOOQ record is built on the column axis instead.
-- A list of input objects under a built class it fills no member of: a grouping's fields fill the
-- enclosing object once, and a list has no one value to fill it with. Under a jOOQ record always,
-- its fields writing columns. At the input field, the detail the class.
(
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'GROUPING_LIST' AS code,
       MIN(pr.class_name) AS detail,
       'occurrence-builds' AS stage
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'INPUT_OBJECT'
  JOIN graphitron_occurrence_built_class pr
    ON pr.graph_name = o.graph_name AND pr.coordinate = o.parent_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'INPUT_FIELD' AND f.is_list
   AND (pr.record_table IS NOT NULL
        OR pr.constructible
       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member m
                        WHERE m.graph_name = o.graph_name AND m.coordinate = o.coordinate
                          AND m.class_name = pr.class_name))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- Two input fields filling one member of one object, which nothing says how to choose between: the
-- object being the one both parents' built classes say their fields fill, a grouping's its
-- parent's. Node ids decoding into one record member are one record, and allowed. At the later
-- field by coordinate, the detail the member.
SELECT m1.graph_name, el.source_name, el.source_line, el.source_column,
       'MEMBER_FILLED_TWICE', MIN(m2.bound), 'occurrence-builds'
  FROM graphitron_occurrence_binding_member m1
  JOIN graphitron_occurrence_built_class p1
    ON p1.graph_name = m1.graph_name AND p1.coordinate = m1.parent_coordinate AND p1.class_name = m1.class_name
  JOIN graphitron_occurrence_binding_member m2
    ON m2.graph_name = m1.graph_name AND m2.class_name = m1.class_name
   AND m2.slot_method_name = m1.slot_method_name AND m2.slot_descriptor = m1.slot_descriptor
   AND m2.slot_position = m1.slot_position AND m2.coordinate > m1.coordinate
  JOIN graphitron_occurrence_built_class p2
    ON p2.graph_name = m2.graph_name AND p2.coordinate = m2.parent_coordinate AND p2.class_name = m2.class_name
   AND p2.built_at = p1.built_at
  JOIN graphitron_occurrence o ON o.graph_name = m2.graph_name AND o.coordinate = m2.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE m1.graph_name = ?1 AND NOT (EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n1
                     WHERE n1.graph_name = m1.graph_name AND n1.coordinate = m1.coordinate)
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n2
                         WHERE n2.graph_name = m2.graph_name AND n2.coordinate = m2.coordinate))
 GROUP BY m1.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A component of a record no input field fills: the record is made by its canonical constructor,
-- which takes every component at once, so a component nothing fills has no value to pass. At the
-- occurrence the object is built at, its own value (built_at), the members read across its
-- groupings as MEMBER_FILLED_TWICE reads one object; per use site, one input type building a record
-- at one argument and a bean at another. The detail an unfilled member, Class#component, the least
-- by name; the others wait on a detail relation a reader asks for.
SELECT b.graph_name, el.source_name, el.source_line, el.source_column,
       'MEMBER_UNFILLED', MIN(b.class_name || '#' || ws.slot_name), 'occurrence-builds'
  FROM graphitron_occurrence_built_class b
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN code_construction cc
    ON cc.source_name = b.class_source_ref AND cc.class_name = b.class_name_ref AND cc.shape = 'POSITIONAL'
  JOIN code_write_slot ws
    ON ws.source_name = cc.source_name AND ws.class_name = cc.class_name AND ws.descriptor = cc.descriptor
 WHERE b.graph_name = ?1 AND b.built_at = b.coordinate AND b.constructible AND b.record_table IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member m
                     JOIN graphitron_occurrence_built_class p
                       ON p.graph_name = m.graph_name AND p.coordinate = m.parent_coordinate
                      AND p.class_name = m.class_name
                    WHERE m.graph_name = b.graph_name AND m.class_name = b.class_name
                      AND p.built_at = b.coordinate
                      AND m.slot_source_name = ws.source_name AND m.slot_method_name = ws.method_name
                      AND m.slot_descriptor = ws.descriptor AND m.slot_position = ws.position)
 GROUP BY b.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- Two input fields writing one column of a jOOQ record, neither deprecated, which nothing says how
-- to choose between: a live field is preferred over a deprecated one, and two live ones are this.
-- The record being the one both parents' built classes build, a grouping's its parent's. At the
-- later field by coordinate, the detail the column.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'MEMBER_FILLED_TWICE', MIN(c2.column_name), 'occurrence-builds'
  FROM graphitron_occurrence_column c1
  JOIN graphitron_occurrence o1
    ON o1.graph_name = c1.graph_name AND o1.coordinate = c1.coordinate AND o1.kind = 'INPUT_FIELD'
  JOIN graphitron_occurrence_built_class p1
    ON p1.graph_name = o1.graph_name AND p1.coordinate = o1.parent_coordinate
   AND p1.record_source_name = c1.table_source_name AND p1.record_schema = c1.table_schema
   AND p1.record_table = c1.table_name
  JOIN graphitron_occurrence_column c2
    ON c2.graph_name = c1.graph_name AND c2.table_source_name = c1.table_source_name
   AND c2.table_schema = c1.table_schema AND c2.table_name = c1.table_name
   AND c2.column_name = c1.column_name AND c2.coordinate > c1.coordinate
  JOIN graphitron_occurrence o2
    ON o2.graph_name = c2.graph_name AND o2.coordinate = c2.coordinate AND o2.kind = 'INPUT_FIELD'
  JOIN graphitron_occurrence_built_class p2
    ON p2.graph_name = o2.graph_name AND p2.coordinate = o2.parent_coordinate
   AND p2.record_table = p1.record_table AND p2.built_at = p1.built_at
  JOIN graphql_ast_element_entry el ON el.graph_name = o2.graph_name AND el.coordinate = o2.element_coordinate
 WHERE c1.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_deprecated d
                    WHERE d.graph_name = o1.graph_name AND d.coordinate = o1.element_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_deprecated d
                    WHERE d.graph_name = o2.graph_name AND d.coordinate = o2.element_coordinate)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
)
UNION ALL
(
-- An input field filling a member of the class a service's or a @condition's call builds that what
-- the field delivers does not fit, as graphitron_occurrence_value_slot states it, at the field: a list
-- where the member takes one value or one where it takes many, or a value that does not arrive as the
-- member's class. A node id is the node id rules' to judge, a scalar of no known class and an array
-- member no one's. The detail is the member.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'PARAMETER_MISMATCH', vm.bound, 'occurrence-builds'
  FROM graphitron_occurrence_value_slot_member vm
  JOIN graphitron_occurrence_value_slot vs
    ON vs.graph_name = vm.graph_name AND vs.coordinate = vm.coordinate AND vs.slot = vm.bound
   AND vs.kind = vm.kind AND vs.stated_by = vm.stated_by
  JOIN graphitron_occurrence o ON o.graph_name = vm.graph_name AND o.coordinate = vm.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE vm.graph_name = ?1 AND vm.stated_by IN ('SERVICE', 'CONDITION') AND NOT vs.fits
UNION ALL
-- A parameter of a @condition's call an argument fills that what the argument delivers does not fit,
-- as graphitron_occurrence_value_slot states it, judged as a service's parameter is: at the reference
-- the @condition names its method by, once per written directive, the detail the first such
-- parameter. Its rows are written here, after the condition calls' fills, so the arm is here rather
-- than in the condition parameter defect rule at occurrence-bindings.
SELECT vp.graph_name, COALESCE(r.source_name, da.source_name), COALESCE(r.source_line, da.source_line),
       COALESCE(r.source_column, da.source_column), 'PARAMETER_MISMATCH', MIN(cp.parameter_name),
       'occurrence-builds'
  FROM graphitron_occurrence_value_slot_parameter vp
  JOIN graphitron_occurrence_value_slot vs
    ON vs.graph_name = vp.graph_name AND vs.coordinate = vp.coordinate AND vs.slot = vp.slot
   AND vs.kind = vp.kind AND vs.stated_by = vp.stated_by
  -- The parameter as its call declares it, which names it.
  JOIN graphitron_occurrence_call_declared_parameter cp
    ON cp.graph_name = vp.graph_name AND cp.coordinate = vp.call_coordinate AND cp.call = vp.call
   AND cp.position = vp.position
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = cp.graph_name AND oc.coordinate = cp.coordinate AND oc.call = cp.call
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = oc.graph_name AND da.coordinate = oc.application_coordinate
   AND da.directive_name = oc.application_directive AND da.ordinal = oc.application_ordinal
  -- The call's reference where it resolved, read where it was written.
  LEFT JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = oc.graph_name AND rs.coordinate = oc.application_coordinate
   AND rs.directive_name = oc.application_directive AND rs.ordinal = oc.application_ordinal
   AND rs.owner = oc.application_directive
  LEFT JOIN graphitron_code_reference r
    ON r.graph_name = rs.graph_name AND r.coordinate = rs.coordinate
   AND r.directive_name = rs.directive_name AND r.ordinal = rs.ordinal AND r.owner = rs.owner
 WHERE vp.graph_name = ?1 AND vp.stated_by = 'CONDITION' AND NOT vs.fits AND COALESCE(r.source_name, da.source_name) IS NOT NULL
 GROUP BY vp.graph_name, COALESCE(r.source_name, da.source_name), COALESCE(r.source_line, da.source_line),
          COALESCE(r.source_column, da.source_column)
UNION ALL
-- A list a @condition's parameter takes as a Set, which it fits: the list arrives as a java.util.List
-- and the condition's generated read hands it on as it arrives, so it is deferred until the read
-- copies it into a Set as a @service's does. A list of Java enum constants is copied already. At the
-- argument or input field, the detail the parameter's declared type.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'LIST_INTO_SET_UNSUPPORTED', dc.declared_class, 'occurrence-builds'
  FROM graphitron_occurrence_value_slot_parameter vp
  JOIN graphitron_occurrence_value_slot vs
    ON vs.graph_name = vp.graph_name AND vs.coordinate = vp.coordinate AND vs.slot = vp.slot
   AND vs.kind = vp.kind AND vs.stated_by = vp.stated_by
  JOIN graphitron_occurrence_call_declared_parameter d
    ON d.graph_name = vp.graph_name AND d.coordinate = vp.call_coordinate AND d.call = vp.call
   AND d.position = vp.position
  JOIN graphitron_occurrence_call_declared_parameter_class dc
    ON dc.graph_name = d.graph_name AND dc.coordinate = d.coordinate AND dc.call = d.call
   AND dc.position = d.position
  JOIN graphitron_occurrence o ON o.graph_name = vp.graph_name AND o.coordinate = vp.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE vp.graph_name = ?1 AND vp.stated_by = 'CONDITION' AND vs.fits AND vs.arrives_many
   AND LEFT(dc.declared_class, 14) = 'java.util.Set<' AND d.extraction <> 'ENUM_VALUE_OF'
UNION ALL
-- A list filling a member of the class a service's or a @condition's call builds that takes it as a
-- Set, which it fits: the build reads a list member as a java.util.List, so it is deferred until the
-- build copies it into a Set. At the input field, the detail the member's declared type.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'LIST_INTO_SET_UNSUPPORTED', ws.slot_type, 'occurrence-builds'
  FROM graphitron_occurrence_value_slot_member vm
  JOIN graphitron_occurrence_value_slot vs
    ON vs.graph_name = vm.graph_name AND vs.coordinate = vm.coordinate AND vs.slot = vm.bound
   AND vs.kind = vm.kind AND vs.stated_by = vm.stated_by
  JOIN graphitron_occurrence_binding_member bm
    ON bm.graph_name = vm.graph_name AND bm.coordinate = vm.coordinate AND bm.bound = vm.bound
  JOIN code_write_slot ws
    ON ws.source_name = bm.slot_source_name AND ws.class_name = bm.class_name
   AND ws.method_name = bm.slot_method_name AND ws.descriptor = bm.slot_descriptor
   AND ws.position = bm.slot_position
  JOIN graphitron_occurrence o ON o.graph_name = vm.graph_name AND o.coordinate = vm.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE vm.graph_name = ?1 AND vm.stated_by IN ('SERVICE', 'CONDITION') AND vs.fits AND vs.arrives_many
   AND ws.erased_class = 'java.util.Set'
UNION ALL
-- An input object reached again inside itself under a class a @condition's parameter builds, or as a
-- row input under a field's rows, at the input field that reaches it again: the occurrences stop
-- there, so building the class would drop the nested value, and the filter's leaves stop there too,
-- so it could filter nothing, whatever an override or a bound column says, as the walk refuses it.
-- One row per site, a bean and a row input at the same field being one. The detail is the input
-- type.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'INPUT_CYCLE_EXPANDED', it.type_name, 'occurrence-builds'
  FROM graphitron_occurrence_input_type it
  JOIN graphitron_occurrence_chain ch
    ON ch.graph_name = it.graph_name AND ch.coordinate = it.coordinate AND ch.type_name = it.type_name
  JOIN graphitron_occurrence o ON o.graph_name = it.graph_name AND o.coordinate = it.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE it.graph_name = ?1 AND it.type_kind = 'INPUT_OBJECT'
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                 WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate
                   AND bc.stated_by = 'CONDITION')
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_row_input ri
                    WHERE ri.graph_name = it.graph_name AND ri.coordinate = it.coordinate))
)
