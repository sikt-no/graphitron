-- The getter a field with arguments is read by, among its candidates: the one whose parameters each
-- take an argument of the field by its name, as a @service method's are filled, where exactly one
-- does; or, where none does, the field's one candidate, so what it takes that nothing fills is its
-- parameters' defect. A parameter taking the request's DataFetchingEnvironment is filled by nothing,
-- graphitron handing code of yours no GraphQL. Two candidates that both fit are GETTER_AMBIGUOUS and
-- several of which none fits MEMBER_UNRESOLVED, and neither is read by any of them.
SELECT k.graph_name,
       k.coordinate,
       k.call,
       k.call_kind,
       k.method_source_name,
       k.method_class_name,
       k.method_name,
       k.method_descriptor
  FROM (SELECT c.*,
               NOT EXISTS (SELECT 1 FROM code_method_parameter p
                            WHERE p.source_name = c.method_source_name AND p.class_name = c.method_class_name
                              AND p.method_name = c.method_name AND p.descriptor = c.method_descriptor
                              AND (p.parameter_name IS NULL
                                   OR p.role = 'ENVIRONMENT'
                                   OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence a
                                                   WHERE a.graph_name = c.graph_name
                                                     AND a.parent_coordinate = c.coordinate
                                                     AND a.kind = 'FIELD_ARGUMENT'
                                                     AND a.name = p.parameter_name))) AS fits,
               NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate o
                            WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                              AND o.call_kind = 'GETTER' AND o.method_descriptor <> c.method_descriptor) AS sole
          FROM graphitron_occurrence_call_candidate c
         WHERE c.graph_name = ?1 AND c.call_kind = 'GETTER') k
 WHERE k.fits AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate c2
                              WHERE c2.graph_name = k.graph_name AND c2.coordinate = k.coordinate
                                AND c2.call_kind = 'GETTER'
                                AND (c2.method_source_name <> k.method_source_name
                                     OR c2.method_class_name <> k.method_class_name
                                     OR c2.method_name <> k.method_name
                                     OR c2.method_descriptor <> k.method_descriptor)
                                AND NOT EXISTS (SELECT 1 FROM code_method_parameter p
                                                 WHERE p.source_name = c2.method_source_name
                                                   AND p.class_name = c2.method_class_name
                                                   AND p.method_name = c2.method_name
                                                   AND p.descriptor = c2.method_descriptor
                                                   AND (p.parameter_name IS NULL
                                                        OR p.role = 'ENVIRONMENT'
                                                        OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence a
                                                                        WHERE a.graph_name = c2.graph_name
                                                                          AND a.parent_coordinate = c2.coordinate
                                                                          AND a.kind = 'FIELD_ARGUMENT'
                                                                          AND a.name = p.parameter_name))))
    OR NOT k.fits AND k.sole
