-- Record class rule: the classes a graph meets that are jOOQ records, and whether a table of its catalogs
-- has the class for its record. jOOQ's own record types, by the store's vocabulary, whether or not the
-- classpath read holds jOOQ itself: none is one table's, though a table generated without records names
-- org.jooq.Record for its own.
SELECT g.graph_name, j.class_name, FALSE AS of_table
  FROM store_graph g
  JOIN code_jooq_class j ON j.accepts = 'RECORD'
 WHERE g.graph_name = ?1
UNION ALL
SELECT g.graph_name, tc.class_name, FALSE
  FROM store_graph g
  JOIN code_tuple_class tc ON tc.kind = 'RECORD'
 WHERE g.graph_name = ?1
UNION ALL
-- Every other class of the classpath whose chain of supertypes reaches org.jooq.Record.
SELECT cp.graph_name, k.class_name,
       EXISTS (SELECT 1 FROM sql_table t
                 JOIN store_graph_source gs ON gs.source_name = t.source_name AND gs.graph_name = cp.graph_name
                WHERE t.record_class_fqn = k.class_name)
  FROM code_graph_classpath cp
  JOIN code_classpath_class k ON k.classpath_id = cp.classpath_id AND k.is_jooq_record = TRUE
 WHERE cp.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM code_jooq_class j WHERE j.class_name = k.class_name)
   AND NOT EXISTS (SELECT 1 FROM code_tuple_class tc WHERE tc.class_name = k.class_name)
UNION ALL
-- A table's record the classpath read does not state to be one, which the catalog does.
SELECT DISTINCT gs.graph_name, t.record_class_fqn, TRUE
  FROM store_graph_source gs
  JOIN sql_table t ON t.source_name = gs.source_name
 WHERE gs.graph_name = ?1 AND t.record_class_fqn IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM code_jooq_class j WHERE j.class_name = t.record_class_fqn)
   AND NOT EXISTS (SELECT 1 FROM code_tuple_class tc WHERE tc.class_name = t.record_class_fqn)
   AND NOT EXISTS (SELECT 1 FROM code_graph_classpath cp
                     JOIN code_classpath_class k
                       ON k.classpath_id = cp.classpath_id AND k.class_name = t.record_class_fqn
                      AND k.is_jooq_record = TRUE
                    WHERE cp.graph_name = gs.graph_name)
