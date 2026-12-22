-- The text scalars against the enum classes jOOQ generated for a database enum type in the graph's
-- own catalog sources. A built-in arriving as java.lang.String is String and ID; a @scalarType or
-- @generatedScalar scalar delivering a String has its own coercion and no row. A class with no
-- type_name is a converter-bound Java enum, which has no database literal.
SELECT sc.graph_name, sc.type_name, eb.source_name, eb.class_fqn
  FROM graphitron_scalar_class sc
  JOIN store_graph_source gs ON gs.graph_name = sc.graph_name
  JOIN sql_enum_binding eb ON eb.source_name = gs.source_name
 WHERE sc.graph_name = ?1 AND sc.source = 'BUILT_IN' AND sc.java_class = 'java.lang.String'
   AND eb.type_name IS NOT NULL
