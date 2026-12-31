-- Code reference overload rule: the rows the code-references stage writes into
-- graphitron_code_reference_overload. Each method a written reference's name denotes: every method
-- of that name on the class the graph resolves the reference's class to, the first entry on its
-- classpath declaring it, one row per descriptor. A reference naming a class only names no method.
-- A method the class inherits is offered on its objects and named by no reference to the class, so
-- only the methods the class declares are denoted.
SELECT r.graph_name,
       r.coordinate,
       r.directive_name,
       r.ordinal,
       r.owner,
       m.descriptor,
       m.source_name,
       m.class_name,
       m.method_name
  FROM graphitron_code_reference r
  JOIN code_classpath_class k ON k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND k.class_name = r.class_name
  JOIN code_method m
    ON m.source_name = k.source_name AND m.class_name = k.class_name AND m.method_name = r.named_method
   AND m.declaring_class = m.class_name
 WHERE r.graph_name = ?1
