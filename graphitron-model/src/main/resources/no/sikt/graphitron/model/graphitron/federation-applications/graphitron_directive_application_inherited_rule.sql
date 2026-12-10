-- Every tag and @shareable a minted type inherits, on an emitted type, under the name the link binds
-- the directive to.
SELECT i.graph_name,
       i.type_name AS coordinate,
       df.directive_name,
       i.ordinal,
       i.directive_name AS inherited_name,
       'FEDERATION' AS definition_origin
  FROM graphitron_inherited_directive i
  JOIN graphitron_element e ON e.graph_name = i.graph_name AND e.coordinate = i.type_name
  JOIN graphitron_federation_definition f
    ON f.graph_name = i.graph_name AND f.name = '@' || i.directive_name AND f.kind = 'DIRECTIVE'
  JOIN graphitron_directive df
    ON df.graph_name = f.graph_name AND df.directive_name = SUBSTRING(f.local_name, 2)
   AND df.origin = 'FEDERATION'
 WHERE i.graph_name = ?1
