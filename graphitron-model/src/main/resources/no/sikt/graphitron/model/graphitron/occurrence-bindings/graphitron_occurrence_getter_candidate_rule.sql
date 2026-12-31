-- The getters a field with arguments could be read by, off the object its parent holds, and those a
-- field without them could be where its class offers no member taking nothing: the field's getter, by its own name or the one @field(name:) gives it, on the class the object is, taking at
-- least one parameter. Named on the read slots' terms: a record's component name, overloaded, and any
-- other class's get<Name>, or is<Name> returning a boolean; a method the class inherits is offered on
-- its objects too, so code_method's rows under the class are read whatever class declares them. Only
-- fields the parent's object is read for, as MEMBER_UNRESOLVED judges them: not an errors field, a
-- field under a @construct or a pivot, nor one read off a jOOQ class, a tuple or a jOOQ record, which
-- the Record API reads. No directive writes a getter, so the candidate names no application.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       'getter' AS call,
       'GETTER' AS call_kind,
       m.source_name AS method_source_name,
       m.class_name AS method_class_name,
       m.method_name,
       m.descriptor AS method_descriptor,
       CAST(NULL AS VARCHAR) AS application_coordinate,
       CAST(NULL AS VARCHAR) AS application_directive,
       CAST(NULL AS INT) AS application_ordinal,
       CAST(NULL AS VARCHAR) AS application_owner
  FROM graphitron_path_need_object n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN code_classpath_class gs
    ON gs.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND gs.class_name = n.start_class
  JOIN code_method m
    ON m.source_name = gs.source_name AND m.class_name = gs.class_name AND NOT m.is_static
 WHERE n.graph_name = ?1 AND o.kind = 'FIELD' AND CHAR_LENGTH(f.bound_name) > 0
   -- A field without arguments reads the member taking nothing where the class offers one; where it
   -- offers only getters taking parameters, those are what it would be read by, and are judged so.
   AND (EXISTS (SELECT 1 FROM graphitron_argument a
                 WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                   AND a.field_name = f.field_name)
        OR NOT EXISTS (SELECT 1 FROM code_read_slot s
                        WHERE s.source_name = gs.source_name AND s.class_name = gs.class_name
                          AND s.slot_name = f.bound_name))
   AND EXISTS (SELECT 1 FROM code_method_parameter p
                WHERE p.source_name = m.source_name AND p.class_name = m.class_name
                  AND p.method_name = m.method_name AND p.descriptor = m.descriptor)
   AND (EXISTS (SELECT 1 FROM code_read_slot c
                 WHERE c.source_name = gs.source_name AND c.class_name = gs.class_name
                   AND c.origin = 'RECORD_COMPONENT' AND c.slot_name = f.bound_name
                   AND c.method_name = m.method_name)
        OR NOT EXISTS (SELECT 1 FROM code_read_slot c
                        WHERE c.source_name = gs.source_name AND c.class_name = gs.class_name
                          AND c.origin = 'RECORD_COMPONENT')
           AND (m.method_name = 'get' || UPPER(LEFT(f.bound_name, 1)) || SUBSTRING(f.bound_name, 2)
                OR m.method_name = 'is' || UPPER(LEFT(f.bound_name, 1)) || SUBSTRING(f.bound_name, 2)
                   AND m.result_type IN ('boolean', 'java.lang.Boolean')))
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
