-- The anchor stage's own defects: the rules the documents and the gatherers ahead of this one
-- decide alone, raised as the graphitron anchor phase's first stage ends, no later stage's facts
-- being read.
-- A @node on a type that does not implement Node. The interface is the contract @node publishes to
-- clients, so a type cannot be promoted to a node without it, a node this subgraph does not resolve
-- included: resolvability is a fact of its own, and Query.node answers such a node's id with null.
-- Reported at the @node, which is where an author decides between adding the interface and dropping
-- the directive. A @node on a root operation type is ROOT_OPERATION_TYPE_TABLE_BOUND below and
-- nothing else. The interface also holds the type to an id field, so a node without one is a schema
-- problem rather than a defect.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column,
       'NODE_WITHOUT_NODE_INTERFACE' AS code, CAST(NULL AS VARCHAR) AS detail, 'anchor' AS stage
  FROM graphql_directive_application n
 WHERE n.graph_name = ?1 AND (n.directive_name = 'node' AND n.ordinal = 0
   AND NOT EXISTS (SELECT 1 FROM graphql_implements_interface i
                    WHERE i.graph_name = n.graph_name AND i.type_name = n.coordinate
                      AND i.interface_name = 'Node')
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation r
                    WHERE r.graph_name = n.graph_name AND r.type_name = n.coordinate))
UNION ALL
-- A @table or a @node on a root operation type, at each. A root operation type is where an operation
-- starts: nothing is read before it, so it has no row for a table to bind or a node id to identify.
-- Which types are roots is what the schema says, read off graphql_root_operation and never off a
-- type's name, so a type named Mutation beside a schema definition binding none is not one. A type
-- serving two operations is one row per application.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'ROOT_OPERATION_TYPE_TABLE_BOUND' AS code, CAST(NULL AS VARCHAR) AS detail, 'anchor' AS stage
  FROM graphql_directive_application a
 WHERE a.graph_name = ?1 AND (a.directive_name IN ('table', 'node') AND a.ordinal = 0
   AND a.source_name IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphql_root_operation r
                WHERE r.graph_name = a.graph_name AND r.type_name = a.coordinate))
UNION ALL
-- A @scalarType reference ConstantReferenceGrammar cannot split into a class and a constant: no
-- period, or nothing on one side of the last one. Reported with the reference as written.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column,
       'SCALAR_TYPE_REFERENCE_MALFORMED' AS code, e.scalar_ref AS detail, 'anchor' AS stage
  FROM graphql_directive_application a
  JOIN graphitron_ast_scalar_type_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
 WHERE a.graph_name = ?1 AND (a.directive_name = 'scalarType' AND a.ordinal = 0
   AND (e.scalar_ref_class_part IS NULL OR e.scalar_ref_field_part IS NULL))
UNION ALL
-- A @scalarType naming a class the graph's classpath resolves to a reactor module this module declares
-- no dependency on, on the code-reference arm's terms: the copy the graph sees, judged by the graph's
-- own dependency row. The detail is the class and the module to declare.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column,
       'CODE_CLASS_IN_UNDECLARED_MODULE' AS code,
       e.scalar_ref_class_part || ' in ' || (SELECT COALESCE(d.coordinate, d.source_name) FROM store_graph_dependency d WHERE d.graph_name = e.graph_name AND d.source_name = k.source_name) AS detail,
       'anchor' AS stage
  FROM graphql_directive_application a
  JOIN graphitron_ast_scalar_type_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
  JOIN code_graph_classpath gc ON gc.graph_name = e.graph_name
  JOIN code_classpath_class k ON k.classpath_id = gc.classpath_id AND k.class_name = e.scalar_ref_class_part
 WHERE a.graph_name = ?1 AND (a.directive_name = 'scalarType' AND a.ordinal = 0
   AND e.scalar_ref_field_part IS NOT NULL
   AND EXISTS (SELECT 1 FROM store_graph_dependency d
                WHERE d.graph_name = e.graph_name AND d.source_name = k.source_name
                  AND d.origin = 'SIBLING'))
UNION ALL
-- A @scalarType naming a class the classpath reading did not read: misspelt, or in an entry the
-- build does not hand the generator, which is the walk's not-found and not-nameable cases at once.
-- Only a reading that read something can say a class is absent, on the code-reference arm's terms.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column,
       'SCALAR_TYPE_CLASS_NOT_READ' AS code, e.scalar_ref_class_part AS detail, 'anchor' AS stage
  FROM graphql_directive_application a
  JOIN graphitron_ast_scalar_type_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
 WHERE a.graph_name = ?1 AND (a.directive_name = 'scalarType' AND a.ordinal = 0
   AND e.scalar_ref_class_part IS NOT NULL AND e.scalar_ref_field_part IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM store_graph_source g
                     JOIN code_class k ON k.source_name = g.source_name
                    WHERE g.graph_name = e.graph_name AND k.class_name = e.scalar_ref_class_part)
   AND EXISTS (SELECT 1 FROM code_classpath_class k WHERE k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)))
UNION ALL
-- A @scalarType naming a class the reading read and a constant it does not declare as a public
-- static GraphQLScalarType, which code_scalar_constant is exactly: absent, not public static, or
-- declared as some other type are one refusal, and the reference is what the author edits.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column,
       'SCALAR_TYPE_CONSTANT_NOT_FOUND' AS code, e.scalar_ref AS detail, 'anchor' AS stage
  FROM graphql_directive_application a
  JOIN graphitron_ast_scalar_type_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
 WHERE a.graph_name = ?1 AND (a.directive_name = 'scalarType' AND a.ordinal = 0
   AND e.scalar_ref_class_part IS NOT NULL AND e.scalar_ref_field_part IS NOT NULL
   AND EXISTS (SELECT 1 FROM store_graph_source g
                 JOIN code_class k ON k.source_name = g.source_name
                WHERE g.graph_name = e.graph_name AND k.class_name = e.scalar_ref_class_part)
   AND NOT EXISTS (SELECT 1 FROM code_classpath_class k
                     JOIN code_scalar_constant c
                       ON c.source_name = k.source_name AND c.class_name = k.class_name
                    WHERE k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                      AND k.class_name = e.scalar_ref_class_part
                      AND c.field_name = e.scalar_ref_field_part))
UNION ALL
-- A @referenceFor naming a type an earlier @referenceFor on the same declaration already names, at
-- each application after the first written. Read off the entries within one file, a declaration and
-- what is applied to it being written together, reaching the siblings through the parent position;
-- the first is the anchor kept. The detail is the type.
SELECT DISTINCT r.graph_name, r.source_name, r.source_line, r.source_column,
       'REFERENCE_FOR_DUPLICATE_TYPE' AS code, r.participant_type_ref AS detail, 'anchor' AS stage
  FROM graphitron_ast_reference_for_entry r
  JOIN graphql_ast_entry e
    ON e.graph_name = r.graph_name AND e.source_name = r.source_name
   AND e.source_line = r.source_line AND e.source_column = r.source_column
  JOIN graphql_ast_entry e2
    ON e2.graph_name = e.graph_name AND e2.source_name = e.source_name
   AND e2.parent_line = e.parent_line AND e2.parent_column = e.parent_column
  JOIN graphitron_ast_reference_for_entry r2
    ON r2.graph_name = e2.graph_name AND r2.source_name = e2.source_name
   AND r2.source_line = e2.source_line AND r2.source_column = e2.source_column
 WHERE r.graph_name = ?1 AND (r2.participant_type_ref = r.participant_type_ref
   AND (e2.source_line < e.source_line
        OR (e2.source_line = e.source_line AND e2.source_column < e.source_column)))
UNION ALL
-- A @scalarType or @generatedScalar on one of the specification's own five scalars, at the
-- application: GraphQL says what each of them is, and graphql-java registers its own, so a class or a
-- kind bound to one would be read by nothing. The detail is the scalar.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'SCALAR_BUILT_IN_REDEFINED' AS code, a.coordinate AS detail, 'anchor' AS stage
  FROM graphql_directive_application a
 WHERE a.graph_name = ?1 AND (a.directive_name IN ('scalarType', 'generatedScalar') AND a.ordinal = 0
   AND a.source_name IS NOT NULL
   AND a.coordinate IN ('Int', 'Float', 'String', 'Boolean', 'ID'))
