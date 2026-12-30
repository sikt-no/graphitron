-- Producer count rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_producer_cardinality, off graphitron_occurrence_producer_write and the service calls'
-- methods, staged before it.
--
-- A write answers a list, MANY, where its input argument is a list or it is written
-- @mutation(multiRow: true), whatever key its input covers, and at most one row, ONE, otherwise. A
-- write takes one input object argument, WRITE_INPUT_NOT_ONE_OBJECT refusing any other, so a list
-- among its field's arguments is its input's.
SELECT w.graph_name,
       w.coordinate,
       w.kind,
       CASE WHEN w.matches = 'MANY'
                 OR EXISTS (SELECT 1 FROM graphitron_argument a
                             WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                               AND a.field_name = f.field_name AND a.is_list)
            THEN 'MANY' ELSE 'ONE' END AS cardinality
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1
UNION ALL
-- A service answers its field what its method's result peels to, per parent under an object: MANY where
-- a container delivers several, ONE where the result is one value or an Optional of one. A child
-- answering a List or Result in the keys' order hands each key one element of it, so there the element
-- says: MANY only where it is a container of several itself. A void, a
-- primitive, an array and a type variable name no class and have no row.
SELECT p.graph_name,
       p.coordinate,
       p.kind,
       CASE WHEN CASE WHEN p.start = 'CHILD' AND m.result_erased_class IN ('java.util.List', 'org.jooq.Result')
                      THEN EXISTS (SELECT 1 FROM code_delivery_container c
                                    WHERE c.container_class = m.result_first_argument_class AND c.multiplies)
                      ELSE m.result_delivery = 'MANY' END
            THEN 'MANY' ELSE 'ONE' END
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate AND cm.call = 'producer'
   AND cm.call_kind = 'SERVICE'
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND m.result_delivery IS NOT NULL
