-- A type is a member of a container where the union lists it, as graphql_union_member holds it, or
-- where the type implements the interface, as graphql_implements_interface holds it. A union and an
-- interface are never one type, so a container is read from the one relation that holds it.
-- A @discriminator on a type that is a member of no container writing @discriminate, so there is no
-- column for the value to match.
SELECT v.graph_name, v.source_name, v.source_line, v.source_column, 'DISCRIMINATOR_WITHOUT_DISCRIMINATE' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'anchor' AS stage
  FROM graphitron_ast_discriminator_entry v
  JOIN graphql_directive_application va
    ON va.graph_name = v.graph_name AND va.source_name = v.source_name
   AND va.source_line = v.source_line AND va.source_column = v.source_column
 WHERE v.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphql_union_member u
                     JOIN graphql_directive_application ca
                       ON ca.graph_name = u.graph_name AND ca.coordinate = u.union_name
                      AND ca.directive_name = 'discriminate'
                    WHERE u.graph_name = va.graph_name AND u.member_type_name = va.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphql_implements_interface i
                     JOIN graphql_directive_application ca
                       ON ca.graph_name = i.graph_name AND ca.coordinate = i.interface_name
                      AND ca.directive_name = 'discriminate'
                    WHERE i.graph_name = va.graph_name AND i.type_name = va.coordinate)
UNION ALL
-- A @discriminator value another member of the same discriminated union also writes, at each
-- application, the detail being the union.
SELECT DISTINCT v.graph_name, v.source_name, v.source_line, v.source_column, 'DISCRIMINATOR_DUPLICATE' AS code,
       u.union_name AS detail, 'anchor' AS stage
  FROM graphitron_ast_discriminator_entry v
  JOIN graphql_directive_application va
    ON va.graph_name = v.graph_name AND va.source_name = v.source_name
   AND va.source_line = v.source_line AND va.source_column = v.source_column
  JOIN graphql_union_member u ON u.graph_name = va.graph_name AND u.member_type_name = va.coordinate
  JOIN graphql_directive_application ca
    ON ca.graph_name = u.graph_name AND ca.coordinate = u.union_name AND ca.directive_name = 'discriminate'
  JOIN graphql_union_member u2
    ON u2.graph_name = u.graph_name AND u2.union_name = u.union_name
   AND u2.member_type_name <> u.member_type_name
  JOIN graphql_directive_application va2
    ON va2.graph_name = u2.graph_name AND va2.coordinate = u2.member_type_name
   AND va2.directive_name = 'discriminator'
  JOIN graphitron_ast_discriminator_entry v2
    ON v2.graph_name = va2.graph_name AND v2.source_name = va2.source_name
   AND v2.source_line = va2.source_line AND v2.source_column = va2.source_column
 WHERE v.graph_name = ?1 AND (v2.discriminator_value = v.discriminator_value)
UNION ALL
-- The same at an interface writing @discriminate, among the types implementing it.
SELECT DISTINCT v.graph_name, v.source_name, v.source_line, v.source_column, 'DISCRIMINATOR_DUPLICATE' AS code,
       i.interface_name AS detail, 'anchor' AS stage
  FROM graphitron_ast_discriminator_entry v
  JOIN graphql_directive_application va
    ON va.graph_name = v.graph_name AND va.source_name = v.source_name
   AND va.source_line = v.source_line AND va.source_column = v.source_column
  JOIN graphql_implements_interface i ON i.graph_name = va.graph_name AND i.type_name = va.coordinate
  JOIN graphql_directive_application ca
    ON ca.graph_name = i.graph_name AND ca.coordinate = i.interface_name AND ca.directive_name = 'discriminate'
  JOIN graphql_implements_interface i2
    ON i2.graph_name = i.graph_name AND i2.interface_name = i.interface_name
   AND i2.type_name <> i.type_name
  JOIN graphql_directive_application va2
    ON va2.graph_name = i2.graph_name AND va2.coordinate = i2.type_name
   AND va2.directive_name = 'discriminator'
  JOIN graphitron_ast_discriminator_entry v2
    ON v2.graph_name = va2.graph_name AND v2.source_name = va2.source_name
   AND v2.source_line = va2.source_line AND v2.source_column = va2.source_column
 WHERE v.graph_name = ?1 AND (v2.discriminator_value = v.discriminator_value)
