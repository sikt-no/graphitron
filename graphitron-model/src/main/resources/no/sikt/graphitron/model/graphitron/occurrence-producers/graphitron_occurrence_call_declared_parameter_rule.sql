-- Declared parameter rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_call_declared_parameter for the calls of the kind ?2, once they pin what they
-- make: the parameter list every rule binding the call reads. A service's is the Java method its call
-- pinned, with the table whose record each parameter takes, graphitron_call_parameter_table's RECORD
-- fit; a root routine's is the routine its producer calls, as jOOQ's generated method takes it, and
-- takes no record. A write's arguments are its own file's. The
-- occurrence-bindings stage writes the @condition and @externalField calls' lists from a file of its
-- own, the same way.
SELECT m.graph_name,
       m.coordinate,
       m.call,
       m.call_kind,
       p.position,
       'JAVA' AS declared_in,
       p.parameter_name,
       p.parameter_type AS declared_class,
       COALESCE(p.element_class, p.erased_class, p.parameter_type) AS element_class,
       COALESCE(p.delivery, '') = 'MANY' AS takes_many,
       -- What it gathers its values in, its declared type's, stated once at capture.
       t.container,
       -- A Java array states no element of its own until the code family peels it: where the
       -- capture found the position to be one, the element class is the array's own type.
       NOT EXISTS (SELECT 1 FROM code_method_parameter_array pa
                    WHERE pa.source_name = p.source_name AND pa.class_name = p.class_name
                      AND pa.method_name = p.method_name AND pa.descriptor = p.descriptor
                      AND pa.position = p.position) AS element_stated,
       TRUE AS takes_input_object,
       -- Whether it takes values of a Java enum, one or many, as the census decides it by loading the
       -- class its values land as.
       p.extraction,
       EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                WHERE pt.graph_name = m.graph_name AND pt.fit <> 'RECORD'
                  AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                  AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                  AND pt.position = p.position) AS takes_table,
       rt.table_source_name AS record_source_name,
       rt.table_schema AS record_schema,
       rt.table_name AS record_table,
       rt.table_source_name AS record_source_ref,
       rt.table_schema AS record_schema_ref,
       rt.table_name AS record_table_ref
  FROM graphitron_occurrence_call_method m
  JOIN code_method_parameter p
    ON p.source_name = m.method_source_name AND p.class_name = m.method_class_name
   AND p.method_name = m.method_name AND p.descriptor = m.method_descriptor
  JOIN code_type t ON t.source_name = p.source_name AND t.type_name = p.parameter_type
  -- The table whose generated record the parameter takes, itself or as its element type.
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = m.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = p.source_name AND rt.class_name = p.class_name
   AND rt.method_name = p.method_name AND rt.descriptor = p.descriptor AND rt.position = p.position
 WHERE m.graph_name = ?1 AND m.call_kind = ?2
UNION ALL
-- A routine's parameter taking one value, or an array, of a class the graph read that declares enum
-- constants takes values of a Java enum, as a Java parameter does; any other takes them as sent.
SELECT oc.graph_name,
       oc.coordinate,
       oc.call,
       oc.call_kind,
       sp.position,
       'SQL',
       sp.jooq_name,
       sp.binding_type,
       sp.element_class,
       sp.delivery = 'MANY',
       sp.container,
       TRUE,
       FALSE,
       CASE WHEN EXISTS (SELECT 1 FROM code_classpath_class g
                           JOIN code_enum_constant k
                             ON k.source_name = g.source_name AND k.class_name = g.class_name
                          WHERE g.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND g.class_name = sp.element_class)
            THEN 'ENUM_VALUE_OF' ELSE 'DIRECT' END,
       FALSE,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_call oc
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = oc.graph_name AND pr.coordinate = oc.coordinate
  JOIN sql_routine_parameter sp
    ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
   AND sp.routine_name = pr.routine_name
 WHERE oc.graph_name = ?1 AND oc.call_kind = ?2 AND oc.call = 'producer'
