-- Which catalog tables a parameter of a method a call in the graph names can be handed: its own
-- generated class, or one of jOOQ's table types whose record argument, where it names one, the
-- table's record is. The methods are the ones the graph's code references name, every overload
-- graphitron_code_reference_overload states for any of them, each once. Every table of the graph's
-- catalogs is offered each, since a reader asks whether a position takes a table at all, whichever.
-- A parameter taking a table's generated records, itself or as the element its containers deliver,
-- fits that table too, as RECORD: the parameter a service's source fills, or the argument a record
-- is handed to.
-- org.jooq.Record names no table and fits none.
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
       p.delivery
  FROM (SELECT DISTINCT o.graph_name, o.source_name, o.class_name, o.method_name, o.descriptor
          FROM graphitron_code_reference_overload o
         WHERE o.graph_name = ?1) n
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
       p.delivery
  FROM (SELECT DISTINCT o.graph_name, o.source_name, o.class_name, o.method_name, o.descriptor
          FROM graphitron_code_reference_overload o
         WHERE o.graph_name = ?1) n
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
       p.delivery
  FROM (SELECT DISTINCT o.graph_name, o.source_name, o.class_name, o.method_name, o.descriptor
          FROM graphitron_code_reference_overload o
         WHERE o.graph_name = ?1) n
  JOIN code_method_parameter p
    ON p.source_name = n.source_name AND p.class_name = n.class_name
   AND p.method_name = n.method_name AND p.descriptor = n.descriptor
  JOIN store_graph_source ts ON ts.graph_name = n.graph_name
  JOIN sql_table t
    ON t.source_name = ts.source_name AND t.record_class_fqn = COALESCE(p.element_class, p.erased_class)
 WHERE n.graph_name = ?1 AND (COALESCE(p.element_class, p.erased_class) <> 'org.jooq.Record')
