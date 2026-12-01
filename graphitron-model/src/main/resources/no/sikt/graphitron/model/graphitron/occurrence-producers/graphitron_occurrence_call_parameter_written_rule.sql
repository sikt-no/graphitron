-- Written fill rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter_written.
WITH call_parameter (graph_name, coordinate, call, method_source_name, method_class_name, method_name,
                     method_descriptor, element_coordinate, position, parameter_name) AS (
  SELECT s.graph_name, s.coordinate, s.call, s.method_source_name, s.method_class_name, s.method_name,
         s.method_descriptor, o.element_coordinate, p.position, p.parameter_name
    FROM graphitron_occurrence_call_candidate s
    JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
    JOIN code_method_parameter p
      ON p.source_name = s.method_source_name AND p.class_name = s.method_class_name
     AND p.method_name = s.method_name AND p.descriptor = s.method_descriptor
   WHERE s.graph_name = ?1 AND s.call_kind = 'SERVICE'
)
-- $session, or one member of it, named by a pair.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       c.position,
       c.parameter_name,
       CASE WHEN pr.bound_to = '$session' THEN 'SESSION' ELSE 'SESSION_MEMBER' END AS fill,
       CASE WHEN pr.bound_to = '$session' THEN pr.bound_to ELSE SUBSTRING(pr.bound_to, 10) END AS fill_value,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM call_parameter c
  JOIN graphitron_argmapping_pair pr
    ON pr.graph_name = c.graph_name AND pr.coordinate = c.element_coordinate
   AND pr.directive_name = 'service' AND pr.owner = 'service'
   AND pr.target_name = c.parameter_name AND pr.target_kind = 'NAME'
 WHERE c.graph_name = ?1 AND (pr.bound_to = '$session' OR pr.bound_to LIKE '$session.%')
UNION
-- An argument path a pair names, where it lands under this occurrence of the call.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       c.position,
       c.parameter_name,
       'ARGUMENT',
       l.landing_coordinate,
       CAST(?2 AS TIMESTAMP)
  FROM call_parameter c
  JOIN graphitron_argmapping_landing l
    ON l.graph_name = c.graph_name AND l.coordinate = c.element_coordinate
   AND l.directive_name = 'service' AND l.owner = 'service'
   AND l.target_name = c.parameter_name AND l.target_kind = 'NAME' AND l.call_coordinate = c.coordinate
 WHERE c.graph_name = ?1
UNION
-- A context key, from a $context pair or a contextArguments element.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       c.position,
       c.parameter_name,
       'CONTEXT_KEY',
       k.context_key,
       CAST(?2 AS TIMESTAMP)
  FROM call_parameter c
  JOIN graphitron_call_context_key k
    ON k.graph_name = c.graph_name AND k.coordinate = c.element_coordinate
   AND k.directive_name = 'service' AND k.owner = 'service'
   AND k.parameter_name = c.parameter_name AND k.written_once
 WHERE c.graph_name = ?1
