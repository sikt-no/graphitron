-- Held class supertype start rule: the supertypes each class a held read delivers declares itself, on the
-- copy of the class the graph's classpath sees.
SELECT v.graph_name, v.value_class AS class_name, u.supertype_name, 1 AS depth
  FROM graphitron_occurrence_held_value v
  JOIN code_classpath_class c
    ON c.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND c.class_name = v.value_class
  JOIN code_class_declared_supertype u ON u.source_name = c.source_name AND u.class_name = c.class_name
 WHERE v.graph_name = ?1
 GROUP BY v.graph_name, v.value_class, u.supertype_name
