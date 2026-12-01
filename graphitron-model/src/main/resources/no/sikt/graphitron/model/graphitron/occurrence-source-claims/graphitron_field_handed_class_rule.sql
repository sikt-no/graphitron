-- Handed class rule: the rows the occurrence-source-claims stage writes into
-- graphitron_field_handed_class, the class a field's service or external field hands back.
SELECT DISTINCT pf.graph_name, pf.type_name, pf.field_name,
       COALESCE(m.result_element_class, xm.result_first_argument_class) AS class_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field pf
  LEFT JOIN graphitron_producer_service ps
    ON ps.graph_name = pf.graph_name AND ps.type_name = pf.type_name AND ps.field_name = pf.field_name
  LEFT JOIN code_method m
    ON m.source_name = ps.method_source_name AND m.class_name = ps.method_class_name
   AND m.method_name = ps.method_name AND m.descriptor = ps.method_descriptor
  LEFT JOIN graphitron_code_reference xr
    ON xr.graph_name = pf.graph_name AND xr.coordinate = pf.coordinate
   AND xr.directive_name = 'externalField' AND xr.kind = 'ROOT'
  LEFT JOIN code_method xm
    ON xm.source_name = xr.method_source_name AND xm.class_name = xr.method_class_name
   AND xm.method_name = xr.method_name AND xm.descriptor = xr.method_descriptor
 WHERE pf.graph_name = ?1 AND COALESCE(m.result_element_class, xm.result_first_argument_class) IS NOT NULL
