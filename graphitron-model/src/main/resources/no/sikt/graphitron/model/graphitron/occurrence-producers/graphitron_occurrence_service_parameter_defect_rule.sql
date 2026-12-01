-- Service parameter defect rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter_defect.
-- A service call's parameter defects: two written fills for one parameter, candidates by type that
-- did not bind, and a parameter nothing binds where no pair names it, the pair's defect being its
-- own. Written by occurrence-producers once the service calls' fills are.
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
       'PARAMETER_MISMATCH' AS code,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_value_slot_parameter vp
  JOIN graphitron_occurrence_value_slot vs
    ON vs.graph_name = vp.graph_name AND vs.coordinate = vp.coordinate AND vs.slot = vp.slot
   AND vs.kind = vp.kind AND vs.stated_by = vp.stated_by
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = vp.graph_name AND cp.coordinate = vp.call_coordinate AND cp.call = vp.call
   AND cp.position = vp.position AND cp.landing_coordinate = vp.coordinate
 WHERE vp.graph_name = ?1 AND vp.stated_by = 'SERVICE' AND NOT vs.fits
UNION ALL
-- A parameter of a service's call taking a Java array that a pair fills with a generated scalar's
-- component: the component is one value, and an array parameter has no place in
-- graphitron_occurrence_value_slot until the code family states an array's component, so the fit
-- cannot say it fits and nothing renders it.
SELECT DISTINCT cp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'PARAMETER_MISMATCH',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor AND mp.position = cp.position
  JOIN graphitron_occurrence_call_parameter_pair pp
    ON pp.graph_name = cp.graph_name AND pp.coordinate = cp.coordinate AND pp.call = cp.call
   AND pp.position = cp.position
  JOIN graphitron_argmapping_landing l
    ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
   AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal AND l.owner = pp.owner
   AND l.target_kind = pp.target_kind AND l.target_name = pp.target_name
   AND l.call_coordinate = pp.coordinate AND l.receives = 'COMPONENT'
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'SERVICE' AND cp.fill = 'ARGUMENT' AND mp.parameter_type LIKE '%[]'
UNION ALL
-- Two written fills for one parameter of a service's call: nothing says which, so the rule takes
-- neither.
SELECT DISTINCT w.graph_name,
       w.coordinate,
       w.call,
       ps.call_kind,
       w.position,
       w.parameter_name,
       'PARAMETER_FILLED_TWICE',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_parameter_written w
  JOIN graphitron_occurrence_call_method ps
    ON ps.graph_name = w.graph_name AND ps.coordinate = w.coordinate AND ps.call = w.call
   AND ps.call_kind = 'SERVICE' AND ps.method_source_name = w.method_source_name
   AND ps.method_class_name = w.method_class_name AND ps.method_name = w.method_name
   AND ps.method_descriptor = w.method_descriptor
 WHERE w.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c
                    WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate
                      AND c.call = 'producer' AND c.position = w.position)
UNION ALL
-- A parameter of a service's call with candidates by type that did not bind: it could take more
-- than one argument, or an argument it could take could go to another parameter, so nothing says
-- which.
SELECT DISTINCT c.graph_name,
       c.coordinate,
       c.call,
       ps.call_kind,
       c.position,
       c.parameter_name,
       'PARAMETER_AMBIGUOUS',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_parameter_candidate c
  JOIN graphitron_occurrence_call_method ps
    ON ps.graph_name = c.graph_name AND ps.coordinate = c.coordinate AND ps.call = c.call
   AND ps.call_kind = 'SERVICE' AND ps.method_source_name = c.method_source_name
   AND ps.method_class_name = c.method_class_name AND ps.method_name = c.method_name
   AND ps.method_descriptor = c.method_descriptor
 WHERE c.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter s
                    WHERE s.graph_name = c.graph_name AND s.coordinate = c.coordinate
                      AND s.call = 'producer' AND s.position = c.position)
UNION ALL
-- A parameter of a service's call no fill reaches and no argument could fill by type, where no
-- pair names it: a pair that fills nothing is the pair's defect, already reported where it is
-- written. One whose class was compiled without -parameters has no name anything could have bound,
-- so it is the build's to fix, not the binding's.
SELECT s.graph_name,
       s.coordinate,
       s.call,
       s.call_kind,
       p.position,
       p.parameter_name,
       CASE WHEN p.parameter_name IS NULL THEN 'PARAMETER_NAMES_MISSING' ELSE 'PARAMETER_UNFILLED' END,
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_method s
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
   AND s.call_kind = 'SERVICE'
  JOIN code_method_parameter p
    ON p.source_name = s.method_source_name AND p.class_name = s.method_class_name
   AND p.method_name = s.method_name AND p.descriptor = s.method_descriptor
 WHERE s.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c
                    WHERE c.graph_name = s.graph_name AND c.coordinate = s.coordinate
                      AND c.call = s.call AND c.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_written w
                    WHERE w.graph_name = s.graph_name AND w.coordinate = s.coordinate
                      AND w.call = s.call AND w.method_source_name = s.method_source_name
                      AND w.method_class_name = s.method_class_name AND w.method_name = s.method_name
                      AND w.method_descriptor = s.method_descriptor AND w.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pr
                    WHERE pr.graph_name = s.graph_name AND pr.coordinate = o.element_coordinate
                      AND pr.directive_name = 'service' AND pr.owner = 'service'
                      AND pr.target_name = p.parameter_name AND pr.target_kind = 'NAME')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_candidate c
                    WHERE c.graph_name = s.graph_name AND c.coordinate = s.coordinate
                      AND c.call = s.call AND c.method_source_name = s.method_source_name
                      AND c.method_class_name = s.method_class_name AND c.method_name = s.method_name
                      AND c.method_descriptor = s.method_descriptor AND c.position = p.position)
