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
       rs.source_name AS method_source_name,
       rs.class_name AS method_class_name,
       rs.method_name,
       rs.descriptor AS method_descriptor
  FROM graphitron_producer p
  JOIN graphitron_code_reference cr
    ON cr.graph_name = p.graph_name AND cr.type_name = p.type_name
   AND cr.field_name = p.field_name AND cr.directive_name = 'service'
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = cr.graph_name AND rs.coordinate = cr.coordinate
   AND rs.directive_name = cr.directive_name AND rs.ordinal = cr.ordinal AND rs.owner = cr.owner
 WHERE p.graph_name = ?1 AND (p.kind = 'SERVICE')
