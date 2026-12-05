-- Written fill rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter_written.
-- Each arm reads a service call's candidate methods, c, and each candidate's parameters, p, and finds
-- what the author wrote for a parameter by the key of the application the call came from, which the
-- candidate carries.
-- $session, or one member of it, named by a pair.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       p.position,
       p.parameter_name,
       CASE WHEN pr.bound_to = '$session' THEN 'SESSION' ELSE 'SESSION_MEMBER' END AS fill,
       CASE WHEN pr.bound_to = '$session' THEN pr.bound_to ELSE SUBSTRING(pr.bound_to, 10) END AS fill_value
  FROM graphitron_occurrence_call_candidate c
  JOIN code_method_parameter p
    ON p.source_name = c.method_source_name AND p.class_name = c.method_class_name
   AND p.method_name = c.method_name AND p.descriptor = c.method_descriptor
  JOIN graphitron_argmapping_pair pr
    ON pr.graph_name = c.graph_name AND pr.coordinate = c.application_coordinate
   AND pr.directive_name = c.application_directive AND pr.ordinal = c.application_ordinal
   AND pr.owner = c.application_owner
   AND pr.target_name = p.parameter_name AND pr.target_kind = 'NAME'
 WHERE c.graph_name = ?1 AND c.call_kind = 'SERVICE' AND (pr.bound_to = '$session' OR pr.bound_to LIKE '$session.%')
UNION
-- An argument path a pair names, where it lands under this occurrence of the call.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       p.position,
       p.parameter_name,
       'ARGUMENT',
       l.landing_coordinate
  FROM graphitron_occurrence_call_candidate c
  JOIN code_method_parameter p
    ON p.source_name = c.method_source_name AND p.class_name = c.method_class_name
   AND p.method_name = c.method_name AND p.descriptor = c.method_descriptor
  JOIN graphitron_argmapping_landing l
    ON l.graph_name = c.graph_name AND l.coordinate = c.application_coordinate
   AND l.directive_name = c.application_directive AND l.ordinal = c.application_ordinal
   AND l.owner = c.application_owner
   AND l.target_name = p.parameter_name AND l.target_kind = 'NAME' AND l.call_coordinate = c.coordinate
 WHERE c.graph_name = ?1 AND c.call_kind = 'SERVICE'
UNION
-- A context key, from a $context pair or a contextArguments element.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       p.position,
       p.parameter_name,
       'CONTEXT_KEY',
       k.context_key
  FROM graphitron_occurrence_call_candidate c
  JOIN code_method_parameter p
    ON p.source_name = c.method_source_name AND p.class_name = c.method_class_name
   AND p.method_name = c.method_name AND p.descriptor = c.method_descriptor
  JOIN graphitron_call_context_key k
    ON k.graph_name = c.graph_name AND k.coordinate = c.application_coordinate
   AND k.directive_name = c.application_directive AND k.ordinal = c.application_ordinal
   AND k.owner = c.application_owner
   AND k.parameter_name = p.parameter_name AND k.written_once
 WHERE c.graph_name = ?1 AND c.call_kind = 'SERVICE'
