-- The voucher markers: each @issue or @accept applied to a type. One applied anywhere else is no
-- marker.
SELECT d.graph_name,
       d.coordinate,
       d.directive_name,
       d.ordinal
  FROM graphql_directive_application d
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE d.graph_name = ?1 AND (d.directive_name IN ('issue', 'accept'))
