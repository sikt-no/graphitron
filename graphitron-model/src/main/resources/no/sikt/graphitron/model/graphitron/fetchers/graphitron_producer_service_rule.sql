-- The method a service producer calls: the reference its @service wrote, as the classpath
-- resolved it. Only a settled resolution carries a method, so an overload or a missing method is no
-- row here.
-- The method a service producer calls: the reference its @service wrote, as the classpath
-- resolved it. Only a settled resolution carries a method, so an overload or a missing method is no
-- row here.
SELECT p.graph_name,
       p.type_name,
       p.field_name,
       p.kind,
       cr.coordinate AS reference_coordinate,
       cr.directive_name AS reference_directive,
       cr.ordinal AS reference_ordinal,
       cr.owner AS reference_owner,
       cr.method_source_name,
       cr.method_class_name,
       cr.method_name,
       cr.method_descriptor, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_producer p
  JOIN graphitron_code_reference cr
    ON cr.graph_name = p.graph_name AND cr.type_name = p.type_name
   AND cr.field_name = p.field_name AND cr.directive_name = 'service'
 WHERE p.graph_name = ?1 AND (p.kind = 'SERVICE' AND cr.method_descriptor IS NOT NULL)
