-- A @condition call's parameter nothing binds, where no pair names it. Written by
-- occurrence-bindings once the condition calls' fills are.
-- A parameter of a @condition's call no fill reaches, where no pair names it, on the same terms:
-- by type pairs only where nothing else could be meant, so a parameter it leaves is unfilled, or,
-- read without a name, the build's to fix.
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
  JOIN code_method_parameter p
    ON p.source_name = s.method_source_name AND p.class_name = s.method_class_name
   AND p.method_name = s.method_name AND p.descriptor = s.method_descriptor
 WHERE s.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c
                    WHERE c.graph_name = s.graph_name AND c.coordinate = s.coordinate
                      AND c.call = s.call AND c.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pr
                    WHERE pr.graph_name = oc.graph_name AND pr.coordinate = oc.application_coordinate
                      AND pr.directive_name = oc.application_directive AND pr.ordinal = oc.application_ordinal
                      AND pr.owner = oc.application_owner
                      AND pr.target_name = p.parameter_name AND pr.target_kind = 'NAME'))
UNION ALL
-- A parameter whose declared type is a member of a parameterised class, Outer<A>.Inner, which the
-- condition's local cannot be spelled as yet.
SELECT DISTINCT cp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'PARAMETER_TYPE_UNSPELLED' AS code
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor AND mp.position = cp.position
 WHERE cp.graph_name = ?1 AND (cp.call_kind = 'CONDITION' AND (mp.parameter_type LIKE '%>$%' OR mp.parameter_type LIKE '%>.%'))
