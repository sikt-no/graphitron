-- A @condition call's parameter nothing binds, where nothing is written for it. Written by
-- occurrence-bindings once the condition calls' fills are.
-- A parameter of a @condition's call declared as graphql.schema.DataFetchingEnvironment, whatever fills it:
-- graphitron hands code of yours values, never the request's GraphQL environment.
SELECT dp.graph_name,
       dp.coordinate,
       dp.call,
       dp.call_kind,
       dp.position,
       dp.parameter_name,
       'DATA_FETCHING_ENVIRONMENT_PARAMETER' AS code
  FROM graphitron_occurrence_call_declared_parameter dp
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = dp.graph_name AND cm.coordinate = dp.coordinate AND cm.call = dp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
   AND mp.position = dp.position
 WHERE dp.graph_name = ?1 AND dp.call_kind = 'CONDITION' AND mp.role = 'ENVIRONMENT'
UNION ALL
-- A parameter of a @condition's call no fill reaches, where no pair names it: a value parameter is
-- filled by its name or by what is written for it, never by its type alone, so a parameter neither
-- reaches is unfilled, or, read without a name, the build's to fix.
SELECT s.graph_name,
       s.coordinate,
       s.call,
       s.call_kind,
       p.position,
       p.parameter_name,
       CASE WHEN p.parameter_name IS NULL THEN 'PARAMETER_NAMES_MISSING' ELSE 'PARAMETER_UNFILLED' END AS code
  FROM graphitron_occurrence_call_method s
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = s.graph_name AND oc.coordinate = s.coordinate AND oc.call = s.call
   AND s.call_kind = 'CONDITION'
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = s.graph_name AND p.coordinate = s.coordinate AND p.call = s.call
 WHERE s.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c
                    WHERE c.graph_name = s.graph_name AND c.coordinate = s.coordinate
                      AND c.call = s.call AND c.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_written_parameter w
                    WHERE w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
                      AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
                      AND w.owner = oc.application_owner AND w.parameter_name = p.parameter_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_method cm
                      JOIN code_method_parameter mp
                        ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
                       AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
                    WHERE cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate
                      AND cm.call = p.call AND mp.position = p.position AND mp.role = 'ENVIRONMENT'))
UNION ALL
-- A parameter whose declared type is a member of a parameterised class, Outer<A>.Inner, which the
-- condition's local cannot be spelled as yet.
SELECT DISTINCT cp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       dp.parameter_name,
       'PARAMETER_TYPE_UNSPELLED' AS code
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_call_declared_parameter dp
    ON dp.graph_name = cp.graph_name AND dp.coordinate = cp.coordinate AND dp.call = cp.call
   AND dp.position = cp.position
  JOIN graphitron_occurrence_call_declared_parameter_class d
    ON d.graph_name = cp.graph_name AND d.coordinate = cp.coordinate AND d.call = cp.call
   AND d.position = cp.position
 WHERE cp.graph_name = ?1 AND (cp.call_kind = 'CONDITION' AND (POSITION('>$' IN d.declared_class) > 0 OR POSITION('>.' IN d.declared_class) > 0))
