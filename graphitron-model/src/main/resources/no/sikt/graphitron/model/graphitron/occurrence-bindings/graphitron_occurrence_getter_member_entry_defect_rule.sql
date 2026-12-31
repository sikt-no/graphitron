-- Getter member defect rule: the rows the occurrence-bindings stage writes into graphitron_entry_defect
-- for a field with arguments read off the object its parent holds that no getter is taken for. No
-- directive writes a getter, so each is reported at the field's @field where one is written, since
-- that is the name to fix, and at the field otherwise; a declaration reached at several occurrences
-- is one site, reported once. Apart from the getter defect rule, whose rows judge a getter taken.
-- A field whose class offers several getters that each take only arguments of the field by their
-- names, so nothing says which it is read by: the detail the class.
SELECT k.graph_name,
       COALESCE(da.source_name, gf.source_name) AS source_name,
       COALESCE(da.source_line, gf.source_line) AS source_line,
       COALESCE(da.source_column, gf.source_column) AS source_column,
       'GETTER_AMBIGUOUS' AS code,
       MIN(k.method_class_name) AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_occurrence_call_candidate k
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.coordinate = k.coordinate
  JOIN graphql_field_element fe ON fe.graph_name = o.graph_name AND fe.coordinate = o.element_coordinate
  JOIN graphql_field gf
    ON gf.graph_name = fe.graph_name AND gf.type_name = fe.type_name AND gf.field_name = fe.field_name
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate AND da.directive_name = 'field'
 WHERE k.graph_name = ?1 AND k.call_kind = 'GETTER' AND COALESCE(da.source_line, gf.source_line) IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM code_method_parameter p
                    WHERE p.source_name = k.method_source_name AND p.class_name = k.method_class_name
                      AND p.method_name = k.method_name AND p.descriptor = k.method_descriptor
                      AND (p.parameter_name IS NULL
                           OR p.role = 'ENVIRONMENT'
                           OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence a
                                           WHERE a.graph_name = k.graph_name AND a.parent_coordinate = k.coordinate
                                             AND a.kind = 'FIELD_ARGUMENT' AND a.name = p.parameter_name)))
 GROUP BY k.graph_name, COALESCE(da.source_name, gf.source_name), COALESCE(da.source_line, gf.source_line),
          COALESCE(da.source_column, gf.source_column)
HAVING COUNT(DISTINCT k.method_descriptor) > 1
UNION ALL
-- A field with arguments read off an object whose class offers no getter of its name that the
-- getter rule could take: none taking parameters, or several of which none takes only arguments of
-- the field. A getter taking nothing takes none of the field's arguments, so it reads no such field.
-- The fields judged are the ones MEMBER_UNRESOLVED judges for a field without arguments, on a class
-- the graph resolves; several getters that fit are GETTER_AMBIGUOUS instead. The detail the class.
SELECT n.graph_name, COALESCE(da.source_name, gf.source_name),
       COALESCE(da.source_line, gf.source_line), COALESCE(da.source_column, gf.source_column),
       'MEMBER_UNRESOLVED', MIN(n.start_class), 'occurrence-bindings'
  FROM graphitron_path_need_object n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN code_classpath_class gs
    ON gs.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND gs.class_name = n.start_class
  JOIN graphql_field_element fe ON fe.graph_name = o.graph_name AND fe.coordinate = o.element_coordinate
  JOIN graphql_field gf
    ON gf.graph_name = fe.graph_name AND gf.type_name = fe.type_name AND gf.field_name = fe.field_name
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate AND da.directive_name = 'field'
 WHERE n.graph_name = ?1 AND o.kind = 'FIELD' AND COALESCE(da.source_line, gf.source_line) IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_argument a
                WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                  AND a.field_name = f.field_name)
   -- No getter is taken: none of the candidates fits and there is not exactly one, which the take
   -- rule would read the field by to judge its parameters. Two that fit are GETTER_AMBIGUOUS's.
   AND 1 <> (SELECT COUNT(*) FROM graphitron_occurrence_call_candidate k
              WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate AND k.call_kind = 'GETTER')
   AND 0 = (SELECT COUNT(*) FROM graphitron_occurrence_call_candidate k
              WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate AND k.call_kind = 'GETTER'
                AND NOT EXISTS (SELECT 1 FROM code_method_parameter p
                                 WHERE p.source_name = k.method_source_name AND p.class_name = k.method_class_name
                                   AND p.method_name = k.method_name AND p.descriptor = k.method_descriptor
                                   AND (p.parameter_name IS NULL
                                        OR p.role = 'ENVIRONMENT'
                                        OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence a
                                                        WHERE a.graph_name = k.graph_name
                                                          AND a.parent_coordinate = k.coordinate
                                                          AND a.kind = 'FIELD_ARGUMENT'
                                                          AND a.name = p.parameter_name))))
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                    WHERE ef.graph_name = f.graph_name AND ef.type_name = f.type_name
                      AND ef.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM code_jooq_class j WHERE j.class_name = n.start_class)
   AND NOT EXISTS (SELECT 1 FROM code_tuple_class t WHERE t.class_name = n.start_class)
   AND gs.is_jooq_record = FALSE
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('PIVOT', 'CONSTRUCT'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_construct_bound cb
                    WHERE cb.graph_name = o.graph_name AND cb.coordinate = o.coordinate)
   AND NOT (LEFT(f.bound_name, 1) = '$')
   AND NOT (EXISTS (SELECT 1 FROM graphitron_result rr
                     WHERE rr.graph_name = f.graph_name AND rr.type_name = f.type_name
                       AND rr.shape = 'ROW')
            AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                             WHERE rc.graph_name = f.graph_name AND rc.type_name = f.type_name))
 GROUP BY n.graph_name, COALESCE(da.source_name, gf.source_name),
          COALESCE(da.source_line, gf.source_line), COALESCE(da.source_column, gf.source_column)
