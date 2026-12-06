-- The class and method as written, among the condition methods of the class the graph resolves the
-- name to; an element naming no class or no method names nothing.
SELECT c.graph_name,
       c.source_name,
       c.source_line,
       c.source_column,
       cm.source_name AS method_source_name,
       cm.class_name AS method_class_name,
       cm.method_name,
       cm.descriptor AS method_descriptor
  FROM graphitron_ast_reference_condition_step_entry c
  JOIN code_classpath_class m ON m.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND m.class_name = c.class_name
  JOIN code_condition_method cm
    ON cm.source_name = m.source_name AND cm.class_name = m.class_name AND cm.method_name = c.method
 WHERE c.graph_name = ?1
