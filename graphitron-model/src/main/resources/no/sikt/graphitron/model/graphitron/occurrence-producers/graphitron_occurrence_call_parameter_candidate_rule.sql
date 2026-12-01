-- By-type candidate rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter_candidate.
-- A parameter no written fill, no type, no name and no source fills, paired with each argument of
-- the call no pair has taken and no parameter is named after, where the two agree on type: the
-- same list-ness, and an element the argument's value can arrive as, which graphitron_type_arrival
-- states. A primitive erases to no class, so its element is the declared type, int for int. Where one named parameter and one argument are all
-- that is left of the call, they pair whenever their list-ness agrees and type cannot tell them
-- apart: an input object, or a scalar no Java type is known for.
-- Whether a value fits is graphitron_occurrence_value_slot's to state once the fills are written, and
-- this pairing decides the fills, so it judges agreement by type here itself.
WITH open_parameter (graph_name, coordinate, call, method_source_name, method_class_name, method_name,
                     method_descriptor, position, parameter_name, element, many) AS (
  SELECT s.graph_name, s.coordinate, s.call, s.method_source_name, s.method_class_name, s.method_name,
         s.method_descriptor, p.position, p.parameter_name,
         COALESCE(p.element_class, p.erased_class, p.parameter_type), COALESCE(p.delivery, '') = 'MANY'
    FROM graphitron_occurrence_call_candidate s
    JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
    JOIN code_method_parameter p
      ON p.source_name = s.method_source_name AND p.class_name = s.method_class_name
     AND p.method_name = s.method_name AND p.descriptor = s.method_descriptor
   WHERE s.graph_name = ?1 AND s.call_kind = 'SERVICE' AND p.role NOT IN ('DSL_CONTEXT', 'CONFIGURATION')
     AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pr
                      WHERE pr.graph_name = s.graph_name AND pr.coordinate = o.element_coordinate
                        AND pr.directive_name = 'service' AND pr.owner = 'service'
                        AND pr.target_name = p.parameter_name AND pr.target_kind = 'NAME')
     AND NOT EXISTS (SELECT 1 FROM graphitron_call_context_key k
                      WHERE k.graph_name = s.graph_name AND k.coordinate = o.element_coordinate
                        AND k.directive_name = 'service' AND k.owner = 'service'
                        AND k.parameter_name = p.parameter_name AND k.written_once)
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence a
                      WHERE a.graph_name = s.graph_name AND a.parent_coordinate = s.coordinate
                        AND a.name = p.parameter_name AND a.kind = 'FIELD_ARGUMENT')
     -- A child producer's call has a source, whose keys fill a collection.
     AND NOT (COALESCE(p.delivery, '') = 'MANY'
              AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                           WHERE pp.graph_name = s.graph_name AND pp.coordinate = s.coordinate
                             AND s.call = 'producer' AND pp.start = 'CHILD'))
),
open_argument (graph_name, call_coordinate, call, method_source_name, method_class_name, method_name,
               method_descriptor, coordinate, kind, named_type, is_list, java_class) AS (
  SELECT s.graph_name, s.coordinate, s.call, s.method_source_name, s.method_class_name,
         s.method_name, s.method_descriptor, a.coordinate, i.type_kind, i.type_name, i.is_list,
         i.java_class
    FROM graphitron_occurrence a
    JOIN graphitron_occurrence_call_candidate s
      ON s.graph_name = a.graph_name AND s.coordinate = a.parent_coordinate AND s.call_kind = 'SERVICE'
    JOIN graphitron_occurrence_input_type i ON i.graph_name = a.graph_name AND i.coordinate = a.coordinate
   WHERE a.graph_name = ?1 AND a.kind = 'FIELD_ARGUMENT'
     AND NOT EXISTS (SELECT 1 FROM code_method_parameter p
                      WHERE p.source_name = s.method_source_name AND p.class_name = s.method_class_name
                        AND p.method_name = s.method_name AND p.descriptor = s.method_descriptor
                        AND p.parameter_name = a.name)
     -- A pair's path landing on the argument or under it takes the argument.
     AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                      JOIN graphitron_occurrence lo
                        ON lo.graph_name = l.graph_name AND lo.coordinate = l.landing_coordinate
                     WHERE l.graph_name = a.graph_name AND l.call_coordinate = a.parent_coordinate
                       AND l.directive_name = 'service' AND l.owner = 'service'
                       AND lo.argument_coordinate = a.coordinate)
)
SELECT p.graph_name,
       p.coordinate,
       p.call,
       p.method_source_name,
       p.method_class_name,
       p.method_name,
       p.method_descriptor,
       p.position,
       p.parameter_name,
       a.coordinate AS argument_coordinate,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM open_parameter p
  JOIN open_argument a ON a.graph_name = p.graph_name AND a.call_coordinate = p.coordinate
   AND a.call = p.call AND a.method_source_name = p.method_source_name
   AND a.method_class_name = p.method_class_name AND a.method_name = p.method_name
   AND a.method_descriptor = p.method_descriptor
 WHERE p.graph_name = ?1 AND a.is_list = p.many
   AND (EXISTS (SELECT 1 FROM graphitron_type_arrival ar
                 WHERE ar.graph_name = a.graph_name AND ar.type_name = a.named_type
                   AND (ar.arrival_kind = 'EXACT' AND ar.arrival_class = p.element
                        OR ar.arrival_kind = 'ANY_NON_JDK'
                           AND POSITION('.' IN p.element) > 0 AND p.element NOT LIKE 'java.%'))
        OR (p.parameter_name IS NOT NULL
            AND (a.kind = 'INPUT_OBJECT'
                 OR (a.kind = 'SCALAR' AND a.java_class IS NULL))
            AND NOT EXISTS (SELECT 1 FROM open_parameter p2
                             WHERE p2.graph_name = p.graph_name AND p2.coordinate = p.coordinate
                               AND p2.call = p.call AND p2.method_source_name = p.method_source_name
                               AND p2.method_class_name = p.method_class_name
                               AND p2.method_name = p.method_name
                               AND p2.method_descriptor = p.method_descriptor
                               AND p2.position <> p.position AND p2.parameter_name IS NOT NULL)
            AND NOT EXISTS (SELECT 1 FROM open_argument a2
                             WHERE a2.graph_name = a.graph_name
                               AND a2.call_coordinate = a.call_coordinate
                               AND a2.call = a.call AND a2.method_source_name = a.method_source_name
                               AND a2.method_class_name = a.method_class_name
                               AND a2.method_name = a.method_name
                               AND a2.method_descriptor = a.method_descriptor
                               AND a2.coordinate <> a.coordinate)))
