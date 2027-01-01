-- A field under an occurrence whose accessor path reaches a table's record claims the table it is a
-- record of, HANDED: a jOOQ record an object holds as a member is a record handed over, as one a
-- producer returns is. A path reaching any other class is objectMember's, org.jooq.Record among them:
-- a table jOOQ generated no record class for reports it, and no record handed over as one says whose it is.
SELECT o.graph_name, o.coordinate, 'objectMemberRecord' AS rule, 'TABLE' AS kind,
       st.source_name AS table_source_name, st.table_schema, st.table_name, 'HANDED' AS basis
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_accessor_path pa ON pa.graph_name = p.graph_name AND pa.coordinate = p.coordinate
  JOIN store_graph_source gs ON gs.graph_name = o.graph_name
  JOIN sql_table st ON st.source_name = gs.source_name AND st.record_class_fqn = pa.target_class_name
   AND st.record_class_fqn <> 'org.jooq.Record'
  JOIN graphitron_field cf ON cf.graph_name = o.graph_name AND cf.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?2 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                      JOIN graphitron_occurrence_producer pp
                        ON pp.graph_name = p.graph_name AND pp.coordinate = p.coordinate
                     WHERE ef.graph_name = cf.graph_name AND ef.type_name = cf.type_name
                       AND ef.field_name = cf.field_name))
