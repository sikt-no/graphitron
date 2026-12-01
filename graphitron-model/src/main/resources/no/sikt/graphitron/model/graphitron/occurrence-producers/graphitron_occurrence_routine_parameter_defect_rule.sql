-- Routine parameter defect rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter_defect.
-- A root routine call's parameter nothing binds, where no pair names it, one an argument or a
-- generated scalar's component fills with what does not fit it, an array one read through a list
-- above the path's last step or taking enum constants, one bound to $source, which a root has no row
-- for, one bound to an input object where the function takes one value, and one bound to an
-- argument or input field carrying @field or @condition, which the call spends and no filter reads.
-- Written by occurrence-producers once the routine calls' fills are.
SELECT oc.graph_name,
       oc.coordinate,
       oc.call,
       oc.call_kind,
       sp.position,
       sp.jooq_name AS parameter_name,
       'PARAMETER_UNFILLED' AS code,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call oc
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = oc.graph_name AND pr.coordinate = oc.coordinate
  JOIN sql_routine_parameter sp
    ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
   AND sp.routine_name = pr.routine_name
 WHERE oc.graph_name = ?1 AND oc.call_kind = 'ROUTINE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c
                    WHERE c.graph_name = oc.graph_name AND c.coordinate = oc.coordinate
                      AND c.call = oc.call AND c.position = sp.position)
   -- A parameter the call's own argMapping names is the entry's to judge, where it lands nowhere.
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pp
                    WHERE pp.graph_name = oc.graph_name AND pp.coordinate = oc.application_coordinate
                      AND pp.directive_name = oc.application_directive
                      AND pp.ordinal = oc.application_ordinal
                      AND pp.target_kind = 'NAME' AND pp.target_name = sp.jooq_name)
UNION ALL
-- A root routine call's parameter its argMapping binds to $source: a root has no row to read a column
-- off, so the call has nothing to pass it.
SELECT DISTINCT oc.graph_name,
       oc.coordinate,
       oc.call,
       oc.call_kind,
       sp.position,
       sp.jooq_name,
       'ROUTINE_SOURCE_AT_ROOT',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call oc
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = oc.graph_name AND pr.coordinate = oc.coordinate
  JOIN sql_routine_parameter sp
    ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
   AND sp.routine_name = pr.routine_name
  JOIN graphitron_argmapping_pair pp
    ON pp.graph_name = oc.graph_name AND pp.coordinate = oc.application_coordinate
   AND pp.directive_name = oc.application_directive AND pp.ordinal = oc.application_ordinal
   AND pp.target_kind = 'NAME' AND pp.target_name = sp.jooq_name
 WHERE oc.graph_name = ?1 AND oc.call_kind = 'ROUTINE'
   AND (pp.bound_to = '$source' OR pp.bound_to LIKE '$source.%')
UNION ALL
-- A root routine call's parameter an argument fills, by name or by a pair's path, that what the
-- argument delivers does not fit, as graphitron_occurrence_value_slot states it: one value where the
-- path reads a list, an array where it reads none, or a value, an array's element or a generated
-- scalar's component that does not arrive as the class the catalog binds the parameter to. A node id
-- decoded onto the parameter is the node id rules' to judge, a scalar of no known class no one's.
SELECT DISTINCT vp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'PARAMETER_MISMATCH',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_value_slot_parameter vp
  JOIN graphitron_occurrence_value_slot vs
    ON vs.graph_name = vp.graph_name AND vs.coordinate = vp.coordinate AND vs.slot = vp.slot
   AND vs.kind = vp.kind AND vs.stated_by = vp.stated_by
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = vp.graph_name AND cp.coordinate = vp.call_coordinate AND cp.call = vp.call
   AND cp.position = vp.position AND cp.landing_coordinate = vp.coordinate
 WHERE vp.graph_name = ?1 AND vp.stated_by = 'ROUTINE' AND NOT vs.fits
UNION ALL
-- A root routine call's parameter taking an array of a Java enum's constants: the call copies a list
-- into the array as it arrives, and reading each element as its constant is not generated yet.
SELECT DISTINCT cp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'ROUTINE_ENUM_ARRAY_UNSUPPORTED',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = cp.graph_name AND pr.coordinate = cp.coordinate
  JOIN sql_routine_parameter sp
    ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
   AND sp.routine_name = pr.routine_name AND sp.position = cp.position
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'ROUTINE' AND cp.fill = 'ARGUMENT' AND sp.delivery = 'MANY'
   AND EXISTS (SELECT 1 FROM code_graph_class g
                 JOIN code_enum_constant k ON k.source_name = g.source_name AND k.class_name = g.class_name
                WHERE g.graph_name = cp.graph_name AND g.class_name = sp.element_class)
UNION ALL
-- A root routine call's array parameter an argument fills along a path reading through a list above
-- its last step: the call copies the list the path ends on into the array, and no other.
SELECT DISTINCT cp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'ROUTINE_ARGUMENT_PATH_UNSUPPORTED',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = cp.graph_name AND pr.coordinate = cp.coordinate
  JOIN sql_routine_parameter sp
    ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
   AND sp.routine_name = pr.routine_name AND sp.position = cp.position
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'ROUTINE' AND cp.fill = 'ARGUMENT' AND sp.delivery = 'MANY'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                WHERE st.graph_name = cp.graph_name AND st.coordinate = cp.landing_coordinate AND st.is_list
                  AND st.depth < (SELECT MAX(st2.depth) FROM graphitron_occurrence_argument_step st2
                                   WHERE st2.graph_name = st.graph_name AND st2.coordinate = st.coordinate))
UNION ALL
-- A root routine call's parameter bound to an input object: the function takes one value of its
-- parameter's type, and an input object is a map of them.
SELECT DISTINCT cp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'PARAMETER_MISMATCH',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_input_type it
    ON it.graph_name = cp.graph_name AND it.coordinate = cp.landing_coordinate
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'ROUTINE' AND cp.fill = 'ARGUMENT' AND it.type_kind = 'INPUT_OBJECT'
UNION ALL
-- A root routine call's parameter bound to an argument or input field carrying @field or
-- @condition: the call spends the value on the parameter, so the filter the directive asks for is
-- never applied.
SELECT DISTINCT cp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'ROUTINE_BOUND_INPUT_FILTERED',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence lo ON lo.graph_name = cp.graph_name AND lo.coordinate = cp.landing_coordinate
  JOIN graphitron_directive_application d
    ON d.graph_name = lo.graph_name AND d.coordinate = lo.element_coordinate
   AND d.directive_name IN ('field', 'condition')
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'ROUTINE' AND cp.fill = 'ARGUMENT'
