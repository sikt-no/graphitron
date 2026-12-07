-- Routine parameter rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter.
-- What a root @routine's parameters take: the argument its argMapping entry lands on, else the
-- argument the call sees named exactly as the parameter, an unmentioned parameter binding as if
-- mapped to its own name. A parameter an entry names but lands nowhere is the entry's defect, so it
-- falls back to no name; only the call's own application can name it, a pair under another
-- @routine on the field binding that routine's parameter and not this one's. A root has no row for
-- $source, so an argument is all a parameter can take.
-- How the argument is coerced, and into what, is the declared parameter's.
SELECT oc.graph_name,
       oc.coordinate,
       oc.call,
       oc.call_kind,
       d.position,
       d.parameter_name,
       'ARGUMENT' AS fill,
       COALESCE(l.landing_coordinate, a.argument_coordinate) AS landing_coordinate,
       CAST(NULL AS VARCHAR) AS context_key,
       CAST(NULL AS VARCHAR) AS session_member,
       CAST(NULL AS VARCHAR) AS record_source_name,
       CAST(NULL AS VARCHAR) AS record_schema,
       CAST(NULL AS VARCHAR) AS record_table,
       CAST(NULL AS VARCHAR) AS record_source_ref,
       CAST(NULL AS VARCHAR) AS record_schema_ref,
       CAST(NULL AS VARCHAR) AS record_table_ref,
       d.extraction,
       d.element_class AS value_class
  FROM graphitron_occurrence_call oc
  JOIN graphitron_occurrence_call_declared_parameter d
    ON d.graph_name = oc.graph_name AND d.coordinate = oc.coordinate AND d.call = oc.call
  LEFT JOIN graphitron_argmapping_landing l
    ON l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
   AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
   AND l.owner = oc.application_owner
   AND l.target_kind = 'NAME' AND l.target_name = d.parameter_name AND l.call_coordinate = oc.coordinate
  LEFT JOIN graphitron_occurrence_call_argument a
    ON a.graph_name = oc.graph_name AND a.coordinate = oc.coordinate AND a.call_kind = oc.call_kind
   AND EXISTS (SELECT 1 FROM graphitron_occurrence ao
                WHERE ao.graph_name = a.graph_name AND ao.coordinate = a.argument_coordinate
                  AND ao.name = d.parameter_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pp
                    WHERE pp.graph_name = oc.graph_name AND pp.coordinate = oc.application_coordinate
                      AND pp.directive_name = oc.application_directive
                      AND pp.ordinal = oc.application_ordinal AND pp.owner = oc.application_owner
                      AND pp.target_kind = 'NAME' AND pp.target_name = d.parameter_name)
 WHERE oc.graph_name = ?1 AND oc.call_kind = 'ROUTINE'
   AND COALESCE(l.landing_coordinate, a.argument_coordinate) IS NOT NULL
