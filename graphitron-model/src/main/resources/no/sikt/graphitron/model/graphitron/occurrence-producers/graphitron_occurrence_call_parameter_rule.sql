-- Call-parameter rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter.
-- A service call's parameters and what fills each one: the fills an author wrote, the rule over
-- them and the inferred fills, the stored answer, an argument's fill naming the occurrence it takes,
-- and the parameters no fill or two fills reach.
-- What fills each parameter of each service call, the method it pinned: the candidate fill of that
-- method, and, on ARGUMENT, the table in the graph's catalog whose generated jOOQ record the
-- parameter takes, itself or as its element type.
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
       mp.extraction,
       COALESCE(mp.element_class, mp.erased_class, mp.parameter_type) AS value_class,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_candidate_fill f
  JOIN graphitron_occurrence_call_method m
    ON m.graph_name = f.graph_name AND m.coordinate = f.coordinate AND m.call = f.call
   AND m.method_source_name = f.method_source_name AND m.method_class_name = f.method_class_name
   AND m.method_name = f.method_name AND m.method_descriptor = f.method_descriptor
  LEFT JOIN code_method_parameter mp
    ON mp.source_name = f.method_source_name AND mp.class_name = f.method_class_name
   AND mp.method_name = f.method_name AND mp.descriptor = f.method_descriptor
   AND mp.position = f.position AND f.fill = 'ARGUMENT'
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = f.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = mp.source_name AND rt.class_name = mp.class_name
   AND rt.method_name = mp.method_name AND rt.descriptor = mp.descriptor
   AND rt.position = mp.position
 WHERE f.graph_name = ?1
