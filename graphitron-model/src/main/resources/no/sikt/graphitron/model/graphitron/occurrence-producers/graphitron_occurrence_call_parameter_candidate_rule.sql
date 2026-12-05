-- By-type candidate rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter_candidate.
-- A parameter no written fill, no type, no name and no source fills, paired with each argument of
-- the call no pair has taken and no parameter is named after, where the two agree on type: the
-- same list-ness, and an element the argument's value can arrive as, which graphitron_type_arrival
-- states. A primitive erases to no class, so its element is the declared type, int for int. Where one named parameter and one argument are all
-- that is left of the call, they pair whenever their list-ness agrees and type cannot tell them
-- apart: an input object, or a scalar no Java type is known for.
-- Whether a value fits is graphitron_occurrence_value_slot's to state once the fills are written, and
-- this pairing decides the fills, so it judges agreement by type here itself.
-- The parameter is p, of the call s; the argument is a, of the same call read again as sa.
SELECT s.graph_name,
       s.coordinate,
       s.call,
       s.method_source_name,
       s.method_class_name,
       s.method_name,
       s.method_descriptor,
       p.position,
       p.parameter_name,
       a.coordinate AS argument_coordinate
  FROM graphitron_occurrence_call_candidate s
  JOIN code_method_parameter p
    ON p.source_name = s.method_source_name AND p.class_name = s.method_class_name
   AND p.method_name = s.method_name AND p.descriptor = s.method_descriptor
  JOIN graphitron_occurrence_call_candidate sa
    ON sa.graph_name = s.graph_name AND sa.coordinate = s.coordinate AND sa.call = s.call
   AND sa.method_source_name = s.method_source_name AND sa.method_class_name = s.method_class_name
   AND sa.method_name = s.method_name AND sa.method_descriptor = s.method_descriptor
   AND sa.call_kind = 'SERVICE'
  JOIN graphitron_occurrence a
    ON a.graph_name = sa.graph_name AND a.parent_coordinate = sa.coordinate AND a.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_occurrence_input_type i ON i.graph_name = a.graph_name AND i.coordinate = a.coordinate
 WHERE s.graph_name = ?1 AND s.call_kind = 'SERVICE' AND p.role NOT IN ('DSL_CONTEXT', 'CONFIGURATION')
   -- The parameter is open: no pair, context key or argument named after it fills it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pr
                    WHERE pr.graph_name = s.graph_name AND pr.coordinate = s.application_coordinate
                      AND pr.directive_name = s.application_directive AND pr.ordinal = s.application_ordinal
                      AND pr.owner = s.application_owner
                      AND pr.target_name = p.parameter_name AND pr.target_kind = 'NAME')
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_context_key k
                    WHERE k.graph_name = s.graph_name AND k.coordinate = s.application_coordinate
                      AND k.directive_name = s.application_directive AND k.ordinal = s.application_ordinal
                      AND k.owner = s.application_owner
                      AND k.parameter_name = p.parameter_name AND k.written_once)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence na
                    WHERE na.graph_name = s.graph_name AND na.parent_coordinate = s.coordinate
                      AND na.name = p.parameter_name AND na.kind = 'FIELD_ARGUMENT')
   -- A child producer's call has a source, whose keys fill a collection.
   AND NOT (COALESCE(p.delivery, '') = 'MANY'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                         WHERE pp.graph_name = s.graph_name AND pp.coordinate = s.coordinate
                           AND s.call = 'producer' AND pp.start = 'CHILD'))
   -- The argument is open: no parameter is named after it.
   AND NOT EXISTS (SELECT 1 FROM code_method_parameter np
                    WHERE np.source_name = sa.method_source_name AND np.class_name = sa.method_class_name
                      AND np.method_name = sa.method_name AND np.descriptor = sa.method_descriptor
                      AND np.parameter_name = a.name)
   -- A pair's path landing on the argument or under it takes the argument.
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    JOIN graphitron_occurrence lo
                      ON lo.graph_name = l.graph_name AND lo.coordinate = l.landing_coordinate
                   WHERE l.graph_name = sa.graph_name AND l.coordinate = sa.application_coordinate
                     AND l.directive_name = sa.application_directive AND l.ordinal = sa.application_ordinal
                     AND l.owner = sa.application_owner AND l.call_coordinate = a.parent_coordinate
                     AND lo.argument_coordinate = a.coordinate)
   AND i.is_list = (COALESCE(p.delivery, '') = 'MANY')
   AND (EXISTS (SELECT 1 FROM graphitron_type_arrival ar
                 WHERE ar.graph_name = a.graph_name AND ar.type_name = i.type_name
                   AND (ar.arrival_kind = 'EXACT'
                        AND ar.arrival_class = COALESCE(p.element_class, p.erased_class, p.parameter_type)
                        OR ar.arrival_kind = 'ANY_NON_JDK'
                           AND POSITION('.' IN COALESCE(p.element_class, p.erased_class, p.parameter_type)) > 0
                           AND COALESCE(p.element_class, p.erased_class, p.parameter_type) NOT LIKE 'java.%'))
        OR (p.parameter_name IS NOT NULL
            AND (i.type_kind = 'INPUT_OBJECT'
                 OR (i.type_kind = 'SCALAR' AND i.java_class IS NULL))
            -- No other open, named parameter of the call.
            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate s2
                              JOIN code_method_parameter p2
                                ON p2.source_name = s2.method_source_name AND p2.class_name = s2.method_class_name
                               AND p2.method_name = s2.method_name AND p2.descriptor = s2.method_descriptor
                             WHERE s2.graph_name = s.graph_name AND s2.coordinate = s.coordinate
                               AND s2.call = s.call AND s2.method_source_name = s.method_source_name
                               AND s2.method_class_name = s.method_class_name
                               AND s2.method_name = s.method_name
                               AND s2.method_descriptor = s.method_descriptor
                               AND p2.position <> p.position AND p2.parameter_name IS NOT NULL
                               AND s2.call_kind = 'SERVICE' AND p2.role NOT IN ('DSL_CONTEXT', 'CONFIGURATION')
                               AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pr
                                                WHERE pr.graph_name = s2.graph_name
                                                  AND pr.coordinate = s2.application_coordinate
                                                  AND pr.directive_name = s2.application_directive
                                                  AND pr.ordinal = s2.application_ordinal
                                                  AND pr.owner = s2.application_owner
                                                  AND pr.target_name = p2.parameter_name
                                                  AND pr.target_kind = 'NAME')
                               AND NOT EXISTS (SELECT 1 FROM graphitron_call_context_key k
                                                WHERE k.graph_name = s2.graph_name
                                                  AND k.coordinate = s2.application_coordinate
                                                  AND k.directive_name = s2.application_directive
                                                  AND k.ordinal = s2.application_ordinal
                                                  AND k.owner = s2.application_owner
                                                  AND k.parameter_name = p2.parameter_name AND k.written_once)
                               AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence na
                                                WHERE na.graph_name = s2.graph_name
                                                  AND na.parent_coordinate = s2.coordinate
                                                  AND na.name = p2.parameter_name AND na.kind = 'FIELD_ARGUMENT')
                               AND NOT (COALESCE(p2.delivery, '') = 'MANY'
                                        AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                                                     WHERE pp.graph_name = s2.graph_name
                                                       AND pp.coordinate = s2.coordinate
                                                       AND s2.call = 'producer' AND pp.start = 'CHILD')))
            -- No other open argument of the call.
            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence a2
                              JOIN graphitron_occurrence_call_candidate s3
                                ON s3.graph_name = a2.graph_name AND s3.coordinate = a2.parent_coordinate
                               AND s3.call_kind = 'SERVICE'
                              JOIN graphitron_occurrence_input_type i2
                                ON i2.graph_name = a2.graph_name AND i2.coordinate = a2.coordinate
                             WHERE a2.graph_name = a.graph_name AND a2.kind = 'FIELD_ARGUMENT'
                               AND s3.graph_name = sa.graph_name AND s3.coordinate = sa.coordinate
                               AND s3.call = sa.call AND s3.method_source_name = sa.method_source_name
                               AND s3.method_class_name = sa.method_class_name
                               AND s3.method_name = sa.method_name
                               AND s3.method_descriptor = sa.method_descriptor
                               AND a2.coordinate <> a.coordinate
                               AND NOT EXISTS (SELECT 1 FROM code_method_parameter np
                                                WHERE np.source_name = s3.method_source_name
                                                  AND np.class_name = s3.method_class_name
                                                  AND np.method_name = s3.method_name
                                                  AND np.descriptor = s3.method_descriptor
                                                  AND np.parameter_name = a2.name)
                               AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                                                 JOIN graphitron_occurrence lo
                                                   ON lo.graph_name = l.graph_name
                                                  AND lo.coordinate = l.landing_coordinate
                                                WHERE l.graph_name = s3.graph_name
                                                  AND l.coordinate = s3.application_coordinate
                                                  AND l.directive_name = s3.application_directive
                                                  AND l.ordinal = s3.application_ordinal
                                                  AND l.owner = s3.application_owner
                                                  AND l.call_coordinate = a2.parent_coordinate
                                                  AND lo.argument_coordinate = a2.coordinate))))
