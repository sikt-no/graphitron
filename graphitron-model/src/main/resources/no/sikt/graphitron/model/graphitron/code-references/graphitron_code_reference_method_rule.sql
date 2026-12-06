-- Code reference method rule: the rows the code-references stage writes into
-- graphitron_code_reference_method. The methods the graph's code references name: every overload of
-- a class and method name a reference writes, which is how a @condition picks among overloads, and
-- the method a reference resolved to, which is how an @externalField whose method is the field's
-- name is known. An overload is found by its parameters, so one taking none is here only where a
-- reference resolved to it.
SELECT DISTINCT r.graph_name, p.source_name, p.class_name, p.method_name, p.descriptor
  FROM graphitron_ast_code_reference_entry r
  JOIN code_graph_class g ON g.graph_name = r.graph_name AND g.class_name = r.class_name
  JOIN code_method_parameter p
    ON p.source_name = g.source_name AND p.class_name = g.class_name AND p.method_name = r.method
 WHERE r.graph_name = ?1
UNION
SELECT r.graph_name, r.method_source_name, r.method_class_name, r.method_name, r.method_descriptor
  FROM graphitron_code_reference r
 WHERE r.graph_name = ?1 AND (r.method_descriptor IS NOT NULL)
