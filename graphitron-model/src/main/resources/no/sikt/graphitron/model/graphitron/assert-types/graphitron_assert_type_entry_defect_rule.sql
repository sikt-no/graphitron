-- The assert-types stage's own defects, over the requirements it has just stored: what a requirement
-- names that its element or this subgraph does not have.
-- The first two arms read each requirement at its application, with the type of the element it is
-- on and, where that type is a generated scalar, its kind.
-- A requirement on an element whose type Graphitron does not generate: there is no value decoded
-- into components for it to judge. The detail is the element's type.
SELECT a.graph_name, da.source_name, da.source_line, da.source_column,
       'ASSERT_TYPE_ELEMENT_NOT_GENERATED' AS code, COALESCE(ga.named_type, gf.named_type) AS detail,
       'assert-types' AS stage
  FROM graphitron_assert_type a
  JOIN graphql_directive_application da
    ON da.graph_name = a.graph_name AND da.coordinate = a.coordinate
   AND da.directive_name = 'assertType' AND da.ordinal = a.ordinal
  LEFT JOIN graphitron_argument ga ON ga.graph_name = a.graph_name AND ga.coordinate = a.coordinate
  LEFT JOIN graphitron_field gf ON gf.graph_name = a.graph_name AND gf.coordinate = a.coordinate
  LEFT JOIN (SELECT gd.graph_name, gd.coordinate, ge.kind
               FROM graphql_directive_application gd
               JOIN graphitron_ast_generated_scalar_entry ge
                 ON ge.graph_name = gd.graph_name AND ge.source_name = gd.source_name
                AND ge.source_line = gd.source_line AND ge.source_column = gd.source_column
              WHERE gd.directive_name = 'generatedScalar' AND gd.ordinal = 0) g
    ON g.graph_name = a.graph_name AND g.coordinate = COALESCE(ga.named_type, gf.named_type)
 WHERE a.graph_name = ?1 AND g.kind IS NULL
UNION ALL
-- A component its scalar's kind does not decode a value into. The detail is the component as
-- written.
SELECT a.graph_name, da.source_name, da.source_line, da.source_column,
       'ASSERT_TYPE_COMPONENT_UNKNOWN' AS code, a.component AS detail, 'assert-types' AS stage
  FROM graphitron_assert_type a
  JOIN graphql_directive_application da
    ON da.graph_name = a.graph_name AND da.coordinate = a.coordinate
   AND da.directive_name = 'assertType' AND da.ordinal = a.ordinal
  LEFT JOIN graphitron_argument ga ON ga.graph_name = a.graph_name AND ga.coordinate = a.coordinate
  LEFT JOIN graphitron_field gf ON gf.graph_name = a.graph_name AND gf.coordinate = a.coordinate
  LEFT JOIN (SELECT gd.graph_name, gd.coordinate, ge.kind
               FROM graphql_directive_application gd
               JOIN graphitron_ast_generated_scalar_entry ge
                 ON ge.graph_name = gd.graph_name AND ge.source_name = gd.source_name
                AND ge.source_line = gd.source_line AND ge.source_column = gd.source_column
              WHERE gd.directive_name = 'generatedScalar' AND gd.ordinal = 0) g
    ON g.graph_name = a.graph_name AND g.coordinate = COALESCE(ga.named_type, gf.named_type)
 WHERE a.graph_name = ?1 AND g.kind IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_generated_scalar_component c
                    WHERE c.kind = g.kind AND c.component = a.component)
UNION ALL
-- An is naming no object, interface or union of this subgraph, or nothing at all, at the condition
-- that names it. The detail is the name as written, NULL for {is: null}.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column,
       'ASSERT_TYPE_IS_UNKNOWN' AS code, n.type_name AS detail, 'assert-types' AS stage
  FROM graphitron_assert_type_node n
 WHERE n.graph_name = ?1 AND (n.operator = 'IS'
   AND NOT EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = n.graph_name AND t.type_name = n.type_name
                      AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION')))
UNION ALL
-- An implements naming no interface of this subgraph, or nothing at all, on the same terms.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column,
       'ASSERT_TYPE_IMPLEMENTS_UNKNOWN' AS code, n.type_name AS detail, 'assert-types' AS stage
  FROM graphitron_assert_type_node n
 WHERE n.graph_name = ?1 AND (n.operator = 'IMPLEMENTS'
   AND NOT EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = n.graph_name AND t.type_name = n.type_name
                      AND t.kind = 'INTERFACE'))
