-- What fills each parameter of the getter a field with arguments is read by: the argument of the
-- field of the parameter's name, as a @service method's value parameter is filled, never one paired
-- by its type alone. A parameter taking the request's DataFetchingEnvironment takes nothing, and a
-- parameter no argument names nothing either; both are the getter's parameter defects.
SELECT m.graph_name,
       m.coordinate,
       m.call,
       m.call_kind,
       p.position,
       'ARGUMENT' AS fill,
       a.coordinate AS landing_coordinate
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_occurrence a
    ON a.graph_name = m.graph_name AND a.parent_coordinate = m.coordinate
   AND a.kind = 'FIELD_ARGUMENT' AND a.name = p.parameter_name
 WHERE m.graph_name = ?1 AND m.call_kind = 'GETTER'
   AND NOT EXISTS (SELECT 1 FROM code_method_parameter mp
                    WHERE mp.source_name = m.method_source_name AND mp.class_name = m.method_class_name
                      AND mp.method_name = m.method_name AND mp.descriptor = m.method_descriptor
                      AND mp.position = p.position AND mp.role = 'ENVIRONMENT')
