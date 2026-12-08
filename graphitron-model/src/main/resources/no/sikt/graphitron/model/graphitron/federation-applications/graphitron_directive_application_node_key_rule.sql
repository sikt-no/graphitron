-- Every key graphitron_minted_key states, on an emitted type, at the ordinal it states, under the name
-- the link binds @key to: an import aliasing @key names the key the alias.
SELECT k.graph_name,
       k.type_name AS coordinate,
       df.directive_name,
       k.ordinal
  FROM graphitron_minted_key k
  JOIN graphitron_element e ON e.graph_name = k.graph_name AND e.coordinate = k.type_name
  JOIN graphitron_federation_definition f
    ON f.graph_name = k.graph_name AND f.name = '@key' AND f.kind = 'DIRECTIVE'
  JOIN graphitron_directive_federation df
    ON df.graph_name = f.graph_name AND df.local_name = f.local_name
 WHERE k.graph_name = ?1
