-- Service return defect rule: the rows the occurrence-producers stage writes into graphitron_entry_defect.
-- A @service whose payload's data field encodes the records it hands back into ids of a node,
-- @nodeId(typeName:) written, and the records are another table's than the node's: an id is encoded
-- from the node table's own record, so the keys read off another table's would name rows of the wrong
-- type. At a root, too, one record for a list of ids or many for one id: each id is encoded from one
-- record the call hands back. A jOOQ record of no table, org.jooq.Record itself among them, says nothing
-- of whose row it is, and the id is encoded from the value it holds under the field's name, one payload
-- per record. Read off the payload's data field and the @nodeId as written, which an earlier stage states
-- than the node id this stage would otherwise wait for. The detail is the declared result type.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_RETURN_MISMATCH' AS code,
       m.result_type AS detail,
       'occurrence-producers' AS stage
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_call_method cm ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
  JOIN graphitron_payload_data_field d
    ON d.graph_name = f.graph_name AND d.type_name = f.named_type AND d.kind = 'NODE_ID'
  JOIN graphitron_field df
    ON df.graph_name = d.graph_name AND df.type_name = d.type_name AND df.field_name = d.field_name
  JOIN graphql_directive_application na
    ON na.graph_name = df.graph_name AND na.coordinate = df.coordinate AND na.directive_name = 'nodeId'
  JOIN graphitron_ast_node_id_entry ne
    ON ne.graph_name = na.graph_name AND ne.source_name = na.source_name
   AND ne.source_line = na.source_line AND ne.source_column = na.source_column
  JOIN graphitron_tabletype nt ON nt.graph_name = ne.graph_name AND nt.type_name = ne.node_type_ref
  JOIN sql_table st
    ON st.source_name = nt.table_source_name AND st.table_schema = nt.table_schema
   AND st.table_name = nt.table_name
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND m.result_element_class IS NOT NULL
   AND (m.result_element_class <> st.record_class_fqn
        OR p.start = 'ROOT'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_cardinality pc
                        WHERE pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate
                          AND df.is_list <> (pc.cardinality = 'MANY')))
   AND NOT ((EXISTS (SELECT 1 FROM code_jooq_class j WHERE j.class_name = m.result_element_class)
             OR EXISTS (SELECT 1 FROM code_tuple_class tc WHERE tc.class_name = m.result_element_class)
             OR EXISTS (SELECT 1 FROM code_classpath_class k
                         WHERE k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                           AND k.class_name = m.result_element_class AND k.is_jooq_record = TRUE)
                AND NOT EXISTS (SELECT 1 FROM sql_table rt WHERE rt.record_class_fqn = m.result_element_class))
            AND (f.is_list
                 OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_cardinality pc
                                 WHERE pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate
                                   AND pc.cardinality = 'MANY')))
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_outcome po
                    WHERE po.graph_name = f.graph_name AND po.type_name = f.type_name
                      AND po.field_name = f.field_name)
UNION ALL
-- A @service whose result names no class once its containers are peeled, a type variable, a raw
-- container, an array, a primitive or void, at a field whose type is bound to a table: the records it
-- hands back are lifted by their table's key off the class they arrive as, and such a result states
-- none, so nothing says which records a lift would read. Under an object, too, a Map or a List in the
-- keys' order naming no value class at an enum field or a scalar of no known class, raw, a type
-- variable or Object, which the peel leaves at the container itself or at Object: the batch hands
-- each key's answer to the field as the class it states, and it states none. An answer the batch cannot read at all is
-- SERVICE_BATCH_SHAPE_UNSUPPORTED's. An outcome and a connection are not checked here, as below. The
-- detail is the declared result type.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_RETURN_MISMATCH',
       m.result_type,
       'occurrence-producers'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence_call_method cm ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND COALESCE(r.shape, '') <> 'CONNECTION'
   AND (m.result_element_class IS NULL
        AND EXISTS (SELECT 1 FROM graphitron_type_backing b
                     WHERE b.graph_name = f.graph_name AND b.type_name = f.named_type
                       AND b.declared_via = 'BOUND_TABLE')
        OR p.start = 'CHILD' AND m.result_erased_class IN ('java.util.Map', 'java.util.List', 'org.jooq.Result')
           AND COALESCE(m.result_element_class, m.result_erased_class)
               IN (m.result_erased_class, 'java.lang.Object')
           AND EXISTS (SELECT 1 FROM graphitron_type t
                        WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type
                          AND t.kind IN ('SCALAR', 'ENUM'))
           -- A scalar whose class is known compares its class below, which refuses these too.
           AND NOT EXISTS (SELECT 1 FROM graphitron_scalar_class sc
                            WHERE sc.graph_name = f.graph_name AND sc.type_name = f.named_type))
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_outcome po
                    WHERE po.graph_name = f.graph_name AND po.type_name = f.type_name
                      AND po.field_name = f.field_name)
UNION ALL
-- A @service whose answer does not match its field, at the field: the records it answers are not the
-- record of the table the field's type is bound to, the values it answers are not of the class the
-- field's scalar arrives as, or it answers many where the field is one table
-- record, scalar or enum, or a List or Result in the keys' order hands each key one where the field
-- is a list. What one field is handed is the element the result peels to; under an object a Map
-- answers it per key, and a List or Result in the keys' order hands each key the answer's own
-- element, many only where that element is a container delivering many. One delivered where the
-- field is a list is otherwise LIST_OVER_ONE_VALUE's, and many under one object with no table is a
-- payload the records are lifted into, refused below where its data field holds one object. A
-- scalar is compared where its class is known, exactly, as graphql-java would otherwise coerce a
-- value the author meant as another. An outcome, a connection,
-- refused for a service of its own, and a result naming no class, a primitive or an array
-- graphql-java reads as it is, which the arm above refuses at a field bound to a table, are not
-- checked here, and neither is a child answer the batch cannot read. The detail is the declared
-- result type.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_RETURN_MISMATCH',
       m.result_type,
       'occurrence-producers'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_producer_result r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence_call_method cm ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
  JOIN graphitron_occurrence_producer_cardinality pc
    ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND r.shape <> 'CONNECTION' AND m.result_element_class IS NOT NULL
   AND (p.start = 'ROOT' OR m.result_erased_class IN ('java.util.Map', 'java.util.List', 'org.jooq.Result'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_outcome po
                    WHERE po.graph_name = f.graph_name AND po.type_name = f.type_name
                      AND po.field_name = f.field_name)
   AND ((EXISTS (SELECT 1 FROM graphitron_type_backing b
                  WHERE b.graph_name = f.graph_name AND b.type_name = f.named_type
                    AND b.declared_via = 'BOUND_TABLE')
         AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing b
                          WHERE b.graph_name = f.graph_name AND b.type_name = f.named_type
                            AND b.declared_via = 'BOUND_TABLE' AND b.class_name = m.result_element_class))
        OR EXISTS (SELECT 1 FROM graphitron_scalar_class sc
                    WHERE sc.graph_name = f.graph_name AND sc.type_name = f.named_type
                      AND sc.java_class <> m.result_element_class)
        OR NOT f.is_list
           AND pc.cardinality = 'MANY'
           AND (EXISTS (SELECT 1 FROM graphitron_type t
                         WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type
                           AND t.kind IN ('SCALAR', 'ENUM'))
                OR EXISTS (SELECT 1 FROM graphitron_type_backing b
                            WHERE b.graph_name = f.graph_name AND b.type_name = f.named_type
                              AND b.declared_via = 'BOUND_TABLE'))
        OR f.is_list AND p.start = 'CHILD' AND m.result_erased_class IN ('java.util.List', 'org.jooq.Result')
           AND pc.cardinality = 'ONE')
UNION ALL
-- A @service under an object answering a Map keyed by another class than the records or rows its
-- source parameter collects, at the field: the batch looks each parent's answer up by the key it
-- handed in, and a key of another class finds none. Only where the parameter collects keys, a table's
-- record or a jOOQ Record or Row of the key columns; one collecting anything else is
-- SERVICE_SOURCES_NOT_KEYS's. The detail is the declared result type.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_RETURN_MISMATCH',
       m.result_type,
       'occurrence-producers'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = p.graph_name AND cp.coordinate = p.coordinate AND cp.fill = 'SOURCE' AND cp.call_kind = 'SERVICE'
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor AND mp.position = cp.position
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'CHILD' AND m.result_erased_class = 'java.util.Map'
   AND m.result_first_argument_class <> mp.element_class
   AND (REGEXP_LIKE(mp.element_class, '^org\.jooq\.(Record|Row)[0-9]+$')
        OR EXISTS (SELECT 1 FROM sql_table st WHERE st.record_class_fqn = mp.element_class))
UNION ALL
-- A @service answering many into one payload whose data field holds one object, at the field: the
-- payload's object passes through to that field, as its OBJECT data field states, and the field's
-- type is backed by the class the method hands back, so each element would be the one object and a
-- list of them has no one to give. Many is read as the arm above reads it, a List or Result in the
-- keys' order handing each key its own element. A list of payloads, one element each, is coherent, and
-- a payload's data field that is a list holds them all. The detail is the declared result type.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_RETURN_MISMATCH',
       m.result_type,
       'occurrence-producers'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_call_method cm ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
  JOIN graphitron_occurrence_producer_cardinality pc
    ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate
  JOIN graphitron_payload_data_field d
    ON d.graph_name = f.graph_name AND d.type_name = f.named_type AND d.kind = 'OBJECT'
  JOIN graphitron_field df
    ON df.graph_name = d.graph_name AND df.type_name = d.type_name AND df.field_name = d.field_name
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND NOT f.is_list AND NOT df.is_list AND m.result_element_class IS NOT NULL
   AND (p.start = 'ROOT' OR m.result_erased_class IN ('java.util.Map', 'java.util.List', 'org.jooq.Result'))
   AND pc.cardinality = 'MANY'
   AND EXISTS (SELECT 1 FROM graphitron_type_backing b
                WHERE b.graph_name = df.graph_name AND b.type_name = df.named_type
                  AND b.class_name = m.result_element_class)
