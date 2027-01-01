-- Held class supertype step rule: one step up from the supertypes at the depth ?2 binds, those they
-- declare themselves and no depth so far reached, each on the copy of the class the graph's classpath sees.
SELECT n.graph_name, n.class_name, u.supertype_name, n.depth + 1 AS depth
  FROM graphitron_held_class_supertype n
  JOIN code_classpath_class c
    ON c.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
   AND c.class_name = n.supertype_name
  JOIN code_class_declared_supertype u ON u.source_name = c.source_name AND u.class_name = c.class_name
 WHERE n.graph_name = ?1 AND n.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_held_class_supertype a
                    WHERE a.graph_name = n.graph_name AND a.class_name = n.class_name
                      AND a.supertype_name = u.supertype_name AND a.depth <= ?2)
 GROUP BY n.graph_name, n.class_name, u.supertype_name, n.depth
