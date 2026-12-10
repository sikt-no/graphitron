-- The issuing side's voucher field is kept from the client schema, after every authored @inaccessible
-- on it. The accepting side's is @external, which composition refuses @inaccessible on: the issuing
-- side's hides the field from the supergraph.
SELECT v.graph_name,
       v.coordinate,
       df.directive_name,
       CAST((SELECT COUNT(*) FROM graphql_directive_application d
              WHERE d.graph_name = v.graph_name AND d.coordinate = v.coordinate
                AND d.directive_name = df.directive_name) AS INT) AS ordinal
  FROM graphitron_voucher_field v
  JOIN graphitron_element e ON e.graph_name = v.graph_name AND e.coordinate = v.coordinate
  JOIN graphitron_federation_definition f
    ON f.graph_name = v.graph_name AND f.name = '@inaccessible' AND f.kind = 'DIRECTIVE'
  JOIN graphitron_directive df
    ON df.graph_name = f.graph_name AND df.directive_name = SUBSTRING(f.local_name, 2)
   AND df.origin = 'FEDERATION'
 WHERE v.graph_name = ?1 AND v.role = 'ISSUE'
