-- The getters a field of an object could be read by with its arguments, at the classes the depth ?2 of
-- the accessor closure backs its type with, and which of them it is read by. A field with arguments
-- has one where the class offers a method of the field's name, its own or the one @field(name:) gives
-- it, taking at least one parameter; a field without them where its class offers such methods and no
-- member taking nothing, those being what it would be read by, and judged so. Named on the read slots'
-- terms: a record's component name, overloaded, and any other class's get<Name>, or is<Name> returning
-- a boolean; a method the class inherits is offered on its objects too, so code_method's rows under
-- the class are read whatever class declares them. Not for a pivot, which reads rows, or a field a
-- @construct fills, nor on a jOOQ class, a tuple or a jOOQ record, which the Record API reads.
-- A getter fits where its parameters each take an argument of the field by its name, as a @service
-- method's are filled. A parameter taking the request's DataFetchingEnvironment is filled by nothing,
-- graphitron handing code of yours no GraphQL, and one whose class was compiled without names has none
-- to be filled by. The field is read by the one that fits, or, where none does, by its one getter.
SELECT x.graph_name, x.type_name, x.field_name, x.method_source_name, x.method_class_name,
       x.method_name, x.method_descriptor, x.declared_via, x.fits,
       CASE WHEN SUM(CASE WHEN x.fits THEN 1 ELSE 0 END)
                   OVER (PARTITION BY x.type_name, x.field_name, x.method_class_name) = 0
            THEN COUNT(*) OVER (PARTITION BY x.type_name, x.field_name, x.method_class_name) = 1
            ELSE x.fits AND SUM(CASE WHEN x.fits THEN 1 ELSE 0 END)
                              OVER (PARTITION BY x.type_name, x.field_name, x.method_class_name) = 1
       END AS taken
  FROM (SELECT f.graph_name, f.type_name, f.field_name,
               m.source_name AS method_source_name,
               m.class_name AS method_class_name,
               m.method_name,
               m.descriptor AS method_descriptor,
               b.declared_via,
               NOT EXISTS (SELECT 1 FROM code_method_parameter p
                            WHERE p.source_name = m.source_name AND p.class_name = m.class_name
                              AND p.method_name = m.method_name AND p.descriptor = m.descriptor
                              AND (p.parameter_name IS NULL
                                   OR p.role = 'ENVIRONMENT'
                                   OR NOT EXISTS (SELECT 1 FROM graphitron_argument a
                                                   WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                                                     AND a.field_name = f.field_name
                                                     AND a.argument_name = p.parameter_name))) AS fits
          FROM graphitron_type_backing b
          JOIN graphitron_type t
            ON t.graph_name = b.graph_name AND t.type_name = b.type_name AND t.kind IN ('OBJECT', 'INTERFACE')
          JOIN graphitron_field f ON f.graph_name = b.graph_name AND f.type_name = b.type_name
          JOIN code_classpath_class gs
            ON gs.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
           AND gs.class_name = b.class_name
          JOIN code_method m
            ON m.source_name = gs.source_name AND m.class_name = gs.class_name AND NOT m.is_static
         WHERE b.graph_name = ?1 AND b.depth = ?2 AND b.declared_via IN ('PRODUCER', 'ACCESSOR')
           AND CHAR_LENGTH(f.bound_name) > 0
           AND gs.is_jooq_record = FALSE
           AND NOT EXISTS (SELECT 1 FROM code_jooq_class j WHERE j.class_name = b.class_name)
           AND NOT EXISTS (SELECT 1 FROM code_tuple_class tc WHERE tc.class_name = b.class_name)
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
           AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                            WHERE x.graph_name = f.graph_name AND x.coordinate = f.coordinate
                              AND x.kind IN ('PIVOT', 'CONSTRUCT'))) x
