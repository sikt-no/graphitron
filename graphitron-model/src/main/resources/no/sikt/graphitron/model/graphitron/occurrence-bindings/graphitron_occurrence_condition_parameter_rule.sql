-- The named rungs of the manual's @condition reference, How the method's parameters are bound: the
-- table parameter takes the table the call is applied to; any other takes, first that applies, a
-- $session pair, a pair's path, an element of its name, then a contextArguments key of its name. The
-- by-type steps that follow are rule files of their own, staged after this one into the same relation
-- for the parameters graphitron_occurrence_condition_open_parameter leaves open, which no arm here
-- fills. Each arm reads the method each CONDITION call pinned, m, the call itself, oc, whose
-- application's key finds what the author wrote, and that method's parameters, p; an argument's fill
-- carries the table whose generated record the parameter takes, graphitron_call_parameter_table's
-- RECORD fit, and how the argument is coerced.
-- The arms of its union are bracketed as a balanced tree, about log2 n deep rather than one level
-- an arm: H2 keeps a parsed copy of a union at every level of its nesting.
(
(
-- A table parameter takes the table the condition is applied to, the call's bound table.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name, 'TABLE' AS fill,
       CAST(NULL AS VARCHAR) AS landing_coordinate, CAST(NULL AS VARCHAR) AS context_key,
       CAST(NULL AS VARCHAR) AS session_member, CAST(NULL AS VARCHAR) AS record_source_name,
       CAST(NULL AS VARCHAR) AS record_schema, CAST(NULL AS VARCHAR) AS record_table,
       CAST(NULL AS VARCHAR) AS record_source_ref, CAST(NULL AS VARCHAR) AS record_schema_ref,
       CAST(NULL AS VARCHAR) AS record_table_ref, CAST(NULL AS VARCHAR) AS extraction,
       CAST(NULL AS VARCHAR) AS value_class
  FROM graphitron_occurrence_call_method m
  JOIN code_method_parameter p
    ON p.source_name = m.method_source_name AND p.class_name = m.method_class_name
   AND p.method_name = m.method_name AND p.descriptor = m.method_descriptor
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                WHERE pt.graph_name = m.graph_name AND pt.fit <> 'RECORD'
                  AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                  AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                  AND pt.position = p.position)
UNION ALL
-- $session, or one member of it, named by a pair.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name,
       CASE WHEN w.bound_to = '$session' THEN 'SESSION' ELSE 'SESSION_MEMBER' END,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CASE WHEN w.bound_to <> '$session' THEN SUBSTRING(w.bound_to, 10) END,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN code_method_parameter p
    ON p.source_name = m.method_source_name AND p.class_name = m.method_class_name
   AND p.method_name = m.method_name AND p.descriptor = m.method_descriptor
  JOIN graphitron_argmapping_pair w
    ON w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
   AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
   AND w.owner = oc.application_owner AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND (w.bound_to = '$session' OR w.bound_to LIKE '$session.%')
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                    WHERE pt.graph_name = m.graph_name AND pt.fit <> 'RECORD'
                      AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                      AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                      AND pt.position = p.position)
)
UNION ALL
(
-- The argument path a pair names, where it lands under this occurrence of the condition.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name, 'ARGUMENT',
       l.landing_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       rt.table_source_name, rt.table_schema, rt.table_name, rt.table_source_name, rt.table_schema,
       rt.table_name, p.extraction, COALESCE(p.element_class, p.erased_class, p.parameter_type)
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN code_method_parameter p
    ON p.source_name = m.method_source_name AND p.class_name = m.method_class_name
   AND p.method_name = m.method_name AND p.descriptor = m.method_descriptor
  JOIN graphitron_argmapping_landing l
    ON l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
   AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
   AND l.owner = oc.application_owner
   AND l.target_name = p.parameter_name AND l.target_kind = 'NAME' AND l.call_coordinate = oc.coordinate
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = m.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = p.source_name AND rt.class_name = p.class_name
   AND rt.method_name = p.method_name AND rt.descriptor = p.descriptor AND rt.position = p.position
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                    WHERE pt.graph_name = m.graph_name AND pt.fit <> 'RECORD'
                      AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                      AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                      AND pt.position = p.position)
UNION ALL
-- An element of the parameter's name, where nothing is written for it.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name, 'ARGUMENT',
       e.slot_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       rt.table_source_name, rt.table_schema, rt.table_name, rt.table_source_name, rt.table_schema,
       rt.table_name, p.extraction, COALESCE(p.element_class, p.erased_class, p.parameter_type)
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN code_method_parameter p
    ON p.source_name = m.method_source_name AND p.class_name = m.method_class_name
   AND p.method_name = m.method_name AND p.descriptor = m.method_descriptor
  JOIN graphitron_occurrence_condition_slot e ON e.graph_name = m.graph_name AND e.coordinate = m.coordinate
  JOIN graphitron_occurrence eo
    ON eo.graph_name = e.graph_name AND eo.coordinate = e.slot_coordinate AND eo.name = p.parameter_name
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = m.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = p.source_name AND rt.class_name = p.class_name
   AND rt.method_name = p.method_name AND rt.descriptor = p.descriptor AND rt.position = p.position
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                    WHERE pt.graph_name = m.graph_name AND pt.fit <> 'RECORD'
                      AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                      AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                      AND pt.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair w
                    WHERE w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
                      AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
                      AND w.owner = oc.application_owner
                      AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name)
)
)
UNION ALL
(
-- A contextArguments key of its name, where nothing is written for it and no element has its name.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name, 'CONTEXT_KEY',
       CAST(NULL AS VARCHAR), k.context_key, CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN code_method_parameter p
    ON p.source_name = m.method_source_name AND p.class_name = m.method_class_name
   AND p.method_name = m.method_name AND p.descriptor = m.method_descriptor
  JOIN graphitron_call_context_key k
    ON k.graph_name = oc.graph_name AND k.coordinate = oc.application_coordinate
   AND k.directive_name = oc.application_directive AND k.ordinal = oc.application_ordinal
   AND k.owner = oc.application_owner AND k.written_once
   AND k.parameter_name = p.parameter_name
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                    WHERE pt.graph_name = m.graph_name AND pt.fit <> 'RECORD'
                      AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                      AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                      AND pt.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair w
                    WHERE w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
                      AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
                      AND w.owner = oc.application_owner
                      AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_condition_slot e
                     JOIN graphitron_occurrence eo ON eo.graph_name = e.graph_name AND eo.coordinate = e.slot_coordinate
                    WHERE e.graph_name = m.graph_name AND e.coordinate = m.coordinate
                      AND eo.name = p.parameter_name)
)
