-- Every tag and @shareable a minted type inherits, on an emitted type, in a graph where a document
-- defines the directive itself rather than a link bringing it in.
SELECT i.graph_name,
       i.type_name AS coordinate,
       i.directive_name,
       i.ordinal,
       i.directive_name AS inherited_name,
       'AUTHORED' AS definition_origin
  FROM graphitron_inherited_directive i
  JOIN graphitron_element e ON e.graph_name = i.graph_name AND e.coordinate = i.type_name
  JOIN graphitron_directive g
    ON g.graph_name = i.graph_name AND g.directive_name = i.directive_name AND g.origin = 'AUTHORED'
 WHERE i.graph_name = ?1
