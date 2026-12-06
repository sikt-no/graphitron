-- Call-parameter rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter.
-- A service call's parameters and what fills each one: the fills an author wrote, the rule over
-- them and the inferred fills, the stored answer, an argument's fill naming the occurrence it takes,
-- and the parameters no fill or two fills reach.
-- What fills each parameter of each service call, the method it pinned: the candidate fill of that
-- method, and, on ARGUMENT, the table in the graph's catalog whose generated jOOQ record the
-- parameter takes, itself or as its element type, and how the argument is coerced, the declared
-- parameter's.
SELECT f.graph_name,
       f.coordinate,
       f.call,
       m.call_kind,
       f.position,
       f.parameter_name,
       f.fill,
       f.landing_coordinate,
       f.context_key,
       f.session_member,
       rt.table_source_name AS record_source_name,
       rt.table_schema AS record_schema,
       rt.table_name AS record_table,
       rt.table_source_name AS record_source_ref,
       rt.table_schema AS record_schema_ref,
       rt.table_name AS record_table_ref,
       d.extraction,
       d.element_class AS value_class
  FROM graphitron_occurrence_call_candidate_fill f
  JOIN graphitron_occurrence_call_method m
    ON m.graph_name = f.graph_name AND m.coordinate = f.coordinate AND m.call = f.call
   AND m.method_source_name = f.method_source_name AND m.method_class_name = f.method_class_name
   AND m.method_name = f.method_name AND m.method_descriptor = f.method_descriptor
  LEFT JOIN graphitron_occurrence_call_declared_parameter d
    ON d.graph_name = f.graph_name AND d.coordinate = f.coordinate AND d.call = f.call
   AND d.position = f.position AND f.fill = 'ARGUMENT'
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = f.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = m.method_source_name AND rt.class_name = m.method_class_name
   AND rt.method_name = m.method_name AND rt.descriptor = m.method_descriptor
   AND rt.position = d.position
 WHERE f.graph_name = ?1
