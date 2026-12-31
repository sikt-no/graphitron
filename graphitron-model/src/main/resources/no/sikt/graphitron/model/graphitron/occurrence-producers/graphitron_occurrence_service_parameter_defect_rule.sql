-- Service parameter defect rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter_defect.
-- A service call's parameter defects: a parameter nothing binds where no pair names it, the pair's
-- defect being its own. Written by occurrence-producers once the service calls' fills are; two written fills for one parameter are raised before the fills, from
-- graphitron_occurrence_service_parameter_filled_twice_rule, and the fills read them.
-- A parameter of a service's call an argument fills, by name or by a pair's path, that what the
-- argument delivers does not fit, as graphitron_occurrence_value_slot states it: a list where the
-- parameter takes one value or one where it takes a list, or a value, or a generated scalar's
-- component, that does not arrive as the parameter's class. A node id decoded onto the parameter is
-- the node id rules' to judge, a scalar of no known class and an array parameter no one's.
SELECT DISTINCT vp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'PARAMETER_MISMATCH' AS code
  FROM graphitron_occurrence_value_slot_parameter vp
  JOIN graphitron_occurrence_value_slot vs
    ON vs.graph_name = vp.graph_name AND vs.coordinate = vp.coordinate AND vs.slot = vp.slot
   AND vs.kind = vp.kind AND vs.stated_by = vp.stated_by
  -- The parameter as its call declares it, which names it.
  JOIN graphitron_occurrence_call_declared_parameter cp
    ON cp.graph_name = vp.graph_name AND cp.coordinate = vp.call_coordinate AND cp.call = vp.call
   AND cp.position = vp.position
 WHERE vp.graph_name = ?1 AND vp.stated_by = 'SERVICE' AND NOT vs.fits
UNION ALL
-- A parameter of a service's call taking a Java array that a pair fills with a generated scalar's
-- component: the component is one value, and an array parameter, whose declaration states no
-- element, has no place in graphitron_occurrence_value_slot until the code family states an array's
-- component, so the fit cannot say it fits and nothing renders it.
SELECT DISTINCT cp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       dp.parameter_name,
       'PARAMETER_MISMATCH'
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_call_declared_parameter dp
    ON dp.graph_name = cp.graph_name AND dp.coordinate = cp.coordinate AND dp.call = cp.call
   AND dp.position = cp.position
  JOIN graphitron_occurrence_call_declared_parameter_class d
    ON d.graph_name = cp.graph_name AND d.coordinate = cp.coordinate AND d.call = cp.call
   AND d.position = cp.position
  JOIN graphitron_occurrence_call_parameter_pair pp
    ON pp.graph_name = cp.graph_name AND pp.coordinate = cp.coordinate AND pp.call = cp.call
   AND pp.position = cp.position
  JOIN graphitron_argmapping_landing_occurrence l
    ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
   AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal AND l.owner = pp.owner
   AND l.target_kind = pp.target_kind AND l.target_name = pp.target_name
   AND l.call_coordinate = pp.coordinate AND l.receives = 'COMPONENT'
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'SERVICE' AND cp.fill = 'ARGUMENT' AND NOT d.element_stated
UNION ALL
-- A parameter of a service's call declared as graphql.schema.DataFetchingEnvironment, whatever fills it:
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
 WHERE dp.graph_name = ?1 AND dp.call_kind = 'SERVICE' AND mp.role = 'ENVIRONMENT'
UNION ALL
-- A parameter of a service's call no fill reaches, where nothing is written for it: a pair that fills
-- nothing is the pair's defect, already reported where it is written, and a context key written once
-- always fills. A value parameter is filled by its name or by what is written for it, never by its
-- type alone. One whose class was compiled without -parameters has no name anything could have
-- bound, so it is the build's to fix, not the binding's.
SELECT s.graph_name,
       s.coordinate,
       s.call,
       s.call_kind,
       p.position,
       p.parameter_name,
       CASE WHEN p.parameter_name IS NULL THEN 'PARAMETER_NAMES_MISSING' ELSE 'PARAMETER_UNFILLED' END
  FROM graphitron_occurrence_call_method s
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = s.graph_name AND oc.coordinate = s.coordinate AND oc.call = s.call
   AND s.call_kind = 'SERVICE'
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = s.graph_name AND p.coordinate = s.coordinate AND p.call = s.call
 WHERE s.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c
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
                      AND cm.call = p.call AND mp.position = p.position AND mp.role = 'ENVIRONMENT')
