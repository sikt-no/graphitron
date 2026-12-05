-- Each key filling a parameter, with the type the parameter is declared as on the method its call's
-- reference resolved to. Silent where the reference resolved to no single method or the method was
-- compiled without parameter names, which the reference's own defects and PARAMETER_NAMES_MISSING
-- report, and on a parameter written twice, which fills nothing.
SELECT k.graph_name,
       k.coordinate,
       k.directive_name,
       k.ordinal,
       k.owner,
       k.parameter_name,
       k.origin_line,
       k.origin_column,
       k.origin_position,
       cp.parameter_type
  FROM graphitron_call_context_key k
  JOIN graphitron_code_reference r
    ON r.graph_name = k.graph_name AND r.coordinate = k.coordinate
   AND r.directive_name = k.directive_name AND r.ordinal = k.ordinal AND r.owner = k.owner
   AND r.method_descriptor IS NOT NULL
  JOIN code_method_parameter cp
    ON cp.source_name = r.method_source_name AND cp.class_name = r.method_class_name
   AND cp.method_name = r.method_name AND cp.descriptor = r.method_descriptor
   AND cp.parameter_name = k.parameter_name
 WHERE k.graph_name = ?1 AND (k.written_once)
