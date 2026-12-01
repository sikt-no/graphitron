-- Which catalog tables a parameter of a method a call in the graph names can be handed: its own
-- generated class, or one of jOOQ's table types whose record argument, where it names one, the
-- table's record is. The methods are the ones the graph's code references name: every overload of a
-- class and method name a reference writes, which is how a @condition picks among overloads, and the
-- method a reference resolved to, which is how an @externalField whose method is the field's name is
-- known. Every table of the graph's catalogs is offered each, since a reader asks whether a position
-- takes a table at all, whichever. A parameter taking a table's generated records, itself or as the
-- element its containers deliver, fits that table too, as RECORD: the parameter a service's source
-- fills, or the argument a record is handed to. org.jooq.Record names no table and fits none.
WITH named (graph_name, source_name, class_name, method_name, descriptor) AS (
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
)
SELECT n.graph_name,
       p.source_name,
       p.class_name,
       p.method_name,
       p.descriptor,
       p.position,
       t.source_name AS table_source_name,
       t.table_schema,
       t.table_name,
       'CLASS' AS fit,
       p.delivery, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM named n
  JOIN code_method_parameter p
    ON p.source_name = n.source_name AND p.class_name = n.class_name
   AND p.method_name = n.method_name AND p.descriptor = n.descriptor
  JOIN store_graph_source ts ON ts.graph_name = n.graph_name
  JOIN sql_table t ON t.source_name = ts.source_name AND t.class_fqn = p.erased_class
 WHERE n.graph_name = ?1
UNION ALL
SELECT n.graph_name,
       p.source_name,
       p.class_name,
       p.method_name,
       p.descriptor,
       p.position,
       t.source_name AS table_source_name,
       t.table_schema,
       t.table_name,
       'JOOQ_TYPE' AS fit,
       p.delivery, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM named n
  JOIN code_method_parameter p
    ON p.source_name = n.source_name AND p.class_name = n.class_name
   AND p.method_name = n.method_name AND p.descriptor = n.descriptor
  JOIN code_jooq_class j ON j.class_name = p.erased_class AND j.accepts = 'TABLE'
  JOIN store_graph_source ts ON ts.graph_name = n.graph_name
  JOIN sql_table t ON t.source_name = ts.source_name
 WHERE n.graph_name = ?1 AND (p.first_argument_class IS NULL OR p.first_argument_class = t.record_class_fqn
    OR EXISTS (SELECT 1 FROM code_jooq_class r
                WHERE r.class_name = p.first_argument_class AND r.accepts = 'RECORD'
                  AND (NOT r.needs_primary_key
                       OR EXISTS (SELECT 1 FROM sql_primary_key k
                                   WHERE k.source_name = t.source_name
                                     AND k.table_schema = t.table_schema
                                     AND k.table_name = t.table_name))))
UNION ALL
SELECT n.graph_name,
       p.source_name,
       p.class_name,
       p.method_name,
       p.descriptor,
       p.position,
       t.source_name AS table_source_name,
       t.table_schema,
       t.table_name,
       'RECORD' AS fit,
       p.delivery, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM named n
  JOIN code_method_parameter p
    ON p.source_name = n.source_name AND p.class_name = n.class_name
   AND p.method_name = n.method_name AND p.descriptor = n.descriptor
  JOIN store_graph_source ts ON ts.graph_name = n.graph_name
  JOIN sql_table t
    ON t.source_name = ts.source_name AND t.record_class_fqn = COALESCE(p.element_class, p.erased_class)
 WHERE n.graph_name = ?1 AND (COALESCE(p.element_class, p.erased_class) <> 'org.jooq.Record')
