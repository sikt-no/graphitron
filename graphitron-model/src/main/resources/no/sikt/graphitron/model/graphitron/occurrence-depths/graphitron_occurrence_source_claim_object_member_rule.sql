-- A field under an occurrence whose accessor path reaches a class claims the object of that class. An
-- errors field does too, unless a producer fills it with what it caught: held below what a producer hands
-- over it is the object's own, read as any other field is. What is below an errors field is an exception,
-- read by its @error type's handlers and never off the class its list declares.
SELECT DISTINCT o.graph_name, o.coordinate, 'objectMember' AS rule, 'OBJECT' AS kind, pa.target_class_name AS class_name
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_accessor_path pa ON pa.graph_name = p.graph_name AND pa.coordinate = p.coordinate
  JOIN graphitron_field cf ON cf.graph_name = o.graph_name AND cf.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?2 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM store_graph_source gs
                     JOIN sql_table st ON st.source_name = gs.source_name
                    WHERE gs.graph_name = o.graph_name AND st.record_class_fqn = pa.target_class_name
                      AND st.record_class_fqn <> 'org.jooq.Record')
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                      JOIN graphitron_occurrence_producer pp
                        ON pp.graph_name = p.graph_name AND pp.coordinate = p.coordinate
                     WHERE ef.graph_name = cf.graph_name AND ef.type_name = cf.type_name
                       AND ef.field_name = cf.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field pe
                     JOIN graphitron_field pf
                       ON pf.graph_name = pe.graph_name AND pf.type_name = pe.type_name
                      AND pf.field_name = pe.field_name
                    WHERE pf.graph_name = p.graph_name AND pf.coordinate = p.element_coordinate))
