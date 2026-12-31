-- A scalar nothing gives a Java type, at its declaration: it carries neither @scalarType nor
-- @generatedScalar, and is neither one of the five GraphQL itself defines nor one of the federation
-- specification's, which graphitron registers itself. A value of it has no class to arrive as. A
-- scalar only extended is declared elsewhere and judged there.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'SCALAR_TYPE_MISSING' AS code, d.type_name AS detail, 'anchor' AS stage
  FROM graphql_type_declaration d
 WHERE d.graph_name = ?1 AND (d.kind = 'SCALAR' AND NOT d.is_extension
   AND d.type_name NOT IN ('Int', 'Float', 'String', 'Boolean', 'ID',
                           'federation__FieldSet', 'federation__Scope', 'federation__Policy',
                           'federation__ContextFieldValue', '_FieldSet', 'link__Import', 'link__Purpose')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application a
                    WHERE a.graph_name = d.graph_name AND a.coordinate = d.type_name
                      AND a.directive_name IN ('scalarType', 'generatedScalar')))
UNION ALL
-- A @scalarType naming a constant whose scalar has no one Java type to arrive as, at the @scalarType:
-- the constant is there, its input type is not. The detail names the constant and says why, as
-- code_scalar_constant.unresolved tells the reasons apart. The five GraphQL defines are SCALAR_BUILT_IN_REDEFINED's.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column,
       'SCALAR_TYPE_INPUT_UNRESOLVED',
       e.scalar_ref || CASE
         WHEN c.unresolved = 'NULL_CONSTANT' THEN ' is null'
         WHEN c.declared_input IS NOT NULL THEN ' has a Coercing of ' || c.declared_input
         WHEN c.unresolved = 'ERASED' THEN ' has a Coercing that names no input type'
         ELSE ' could not be read: its class does not load or its initialiser throws' END, 'anchor'
  FROM graphql_directive_application a
  JOIN graphitron_ast_scalar_type_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
  JOIN code_classpath_class k
    ON k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND k.class_name = e.scalar_ref_class_part
  JOIN code_scalar_constant c
    ON c.source_name = k.source_name AND c.class_name = k.class_name
   AND c.field_name = e.scalar_ref_field_part
 WHERE a.graph_name = ?1 AND (a.directive_name = 'scalarType' AND a.ordinal = 0
   AND c.input_type IS NULL
   AND a.coordinate NOT IN ('Int', 'Float', 'String', 'Boolean', 'ID'))
