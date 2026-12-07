-- Each @requiresVoucher application, at the type or field it marks. The directive is not repeatable, so
-- one application marks one element.
SELECT d.graph_name,
       d.coordinate
  FROM graphql_directive_application d
  JOIN graphitron_element e ON e.graph_name = d.graph_name AND e.coordinate = d.coordinate
 WHERE d.graph_name = ?1 AND (d.directive_name = 'requiresVoucher' AND d.ordinal = 0)
