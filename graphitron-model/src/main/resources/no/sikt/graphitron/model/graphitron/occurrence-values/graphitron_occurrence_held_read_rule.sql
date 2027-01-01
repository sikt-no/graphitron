-- Held read rule: what answers each field occurrence read off what its parent holds.
--
-- Under a producer, on a type standing for no table, the field is of the producer's whole value: its
-- errors, or the node id of each record handed over, a node the occurrence encodes being over the
-- table those records are rows of. An id over another table is no read of what was handed.
SELECT o.graph_name, o.coordinate,
       CASE WHEN ef.field_name IS NOT NULL THEN 'ERRORS' ELSE 'HANDED_NODE_ID' END AS answered_by,
       CAST(NULL AS VARCHAR) AS name_answers
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_producer pp
    ON pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  LEFT JOIN graphitron_errors_field ef
    ON ef.graph_name = f.graph_name AND ef.type_name = f.type_name AND ef.field_name = f.field_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                    WHERE ts.graph_name = f.graph_name AND ts.type_name = f.type_name)
   AND (ef.field_name IS NOT NULL
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_type_over_table n
                     JOIN graphitron_occurrence_source_table st
                       ON st.graph_name = n.graph_name AND st.coordinate = n.coordinate
                      AND st.table_source_name = n.table_source_name AND st.table_schema = n.table_schema
                      AND st.table_name = n.table_name
                    WHERE n.graph_name = o.graph_name AND n.coordinate = o.coordinate))
UNION ALL
-- Off an object: the getter taking the field's arguments, the member bound, or the object itself where
-- the path to what the field needs is empty. What is held passes through to a @construct too, which
-- builds the field's value off it, so its field has no read here.
SELECT o.graph_name, o.coordinate,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_call_method cm
                          WHERE cm.graph_name = o.graph_name AND cm.coordinate = o.coordinate
                            AND cm.call_kind = 'GETTER') THEN 'GETTER'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_binding_value v
                          WHERE v.graph_name = o.graph_name AND v.coordinate = o.coordinate
                            AND v.slot_method_name IS NOT NULL) THEN 'MEMBER'
            ELSE 'OBJECT' END, CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_call_method cm
                 WHERE cm.graph_name = o.graph_name AND cm.coordinate = o.coordinate
                   AND cm.call_kind = 'GETTER')
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_value v
                    WHERE v.graph_name = o.graph_name AND v.coordinate = o.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim c
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.element_coordinate
                      AND c.kind = 'CONSTRUCT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                     JOIN graphitron_occurrence_producer pp
                       ON pp.graph_name = ef.graph_name AND pp.coordinate = o.parent_coordinate
                    WHERE ef.graph_name = f.graph_name AND ef.type_name = f.type_name
                      AND ef.field_name = f.field_name)
UNION ALL
-- Off one handed record: where the path is empty, so what is read is the record's own, a column, its node
-- id, or the record itself for a nested object; and where a path reaches a node, the node's id, if the
-- record holds its every key column (graphitron_occurrence_node_id_carried). A node id of the records a
-- producer hands over whole is the first arm's.
SELECT o.graph_name, o.coordinate,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_column_read cr
                          WHERE cr.graph_name = o.graph_name AND cr.coordinate = o.coordinate) THEN 'COLUMN'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_nesting ns
                          WHERE ns.graph_name = o.graph_name AND ns.coordinate = o.coordinate) THEN 'RECORD'
            ELSE 'NODE_ID' END, CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN graphitron_occurrence_source s
    ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate AND s.tables = 'ONE'
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate AND st.basis = 'HANDED'
 WHERE o.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim c
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.element_coordinate
                      AND c.kind = 'CONSTRUCT')
   AND (EXISTS (SELECT 1 FROM graphitron_path p
                 WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate AND p.origin = 'EMPTY')
        AND (EXISTS (SELECT 1 FROM graphitron_occurrence_column_read cr
                      WHERE cr.graph_name = o.graph_name AND cr.coordinate = o.coordinate)
             OR EXISTS (SELECT 1 FROM graphitron_occurrence_nesting ns
                         WHERE ns.graph_name = o.graph_name AND ns.coordinate = o.coordinate)
             OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_type_over_table n
                         WHERE n.graph_name = o.graph_name AND n.coordinate = o.coordinate
                           AND n.table_source_name = st.table_source_name AND n.table_schema = st.table_schema
                           AND n.table_name = st.table_name)
                AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                                 WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate))
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried nc
                    WHERE nc.graph_name = o.graph_name AND nc.coordinate = o.coordinate)
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                            WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate
                              AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried nc
                                               WHERE nc.graph_name = ni.graph_name AND nc.coordinate = ni.coordinate
                                                 AND nc.node_type_name = ni.node_type_name
                                                 AND nc.position = ni.position))
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                            WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate))
UNION ALL
-- Off an object that is a jOOQ record of no table of the graph's, org.jooq.Record itself among them: the
-- value it holds under the field's bound name, such a record being read through the Record API and never
-- by its getters. No column says what the value is, so the field's own type does;
-- a node id is encoded from the value as it is.
SELECT o.graph_name, o.coordinate, 'NAME',
       CASE WHEN f.is_list
                 OR EXISTS (SELECT 1 FROM graphitron_binding_claim nid
                             WHERE nid.graph_name = f.graph_name AND nid.coordinate = f.coordinate
                               AND nid.kind = 'NODE_ID') THEN 'VALUE'
            WHEN t.kind = 'ENUM' THEN 'KNOWN_NAME'
            WHEN EXISTS (SELECT 1 FROM graphitron_scalar_enum_literal l
                          WHERE l.graph_name = f.graph_name AND l.type_name = f.named_type) THEN 'DATABASE_LITERAL'
            ELSE 'VALUE' END
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN graphitron_occurrence_source_object so ON so.graph_name = o.graph_name AND so.coordinate = o.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind IN ('SCALAR', 'ENUM')
 WHERE o.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM code_jooq_class j WHERE j.class_name = so.class_name)
        OR EXISTS (SELECT 1 FROM code_tuple_class tc WHERE tc.class_name = so.class_name)
        OR EXISTS (SELECT 1 FROM code_classpath_class k
                    WHERE k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                      AND k.class_name = so.class_name AND k.is_jooq_record = TRUE))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_value v
                    WHERE v.graph_name = o.graph_name AND v.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_method cm
                    WHERE cm.graph_name = o.graph_name AND cm.coordinate = o.coordinate
                      AND cm.call_kind = 'GETTER')
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim c
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.element_coordinate
                      AND c.kind IN ('CONSTRUCT', 'PIVOT'))
