-- The getters an occurrence of a field read off the object its parent holds could be read by, taking
-- parameters: those graphitron_field_getter states for the field and the class the object is. Only where
-- the occurrence reads that object, so neither a producer, nor an errors field, which the error channel
-- fills, nor a field a @construct's mapping fills. No directive writes a getter, so the candidate names
-- no application.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       'getter' AS call,
       'GETTER' AS call_kind,
       fg.method_source_name,
       fg.method_class_name,
       fg.method_name,
       fg.method_descriptor,
       CAST(NULL AS VARCHAR) AS application_coordinate,
       CAST(NULL AS VARCHAR) AS application_directive,
       CAST(NULL AS INT) AS application_ordinal,
       CAST(NULL AS VARCHAR) AS application_owner
  FROM graphitron_path_need_object n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN graphitron_field_getter fg
    ON fg.graph_name = f.graph_name AND fg.type_name = f.type_name AND fg.field_name = f.field_name
   AND fg.method_class_name = n.start_class
 WHERE n.graph_name = ?1 AND o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                     JOIN graphitron_occurrence_producer pp
                       ON pp.graph_name = ef.graph_name AND pp.coordinate = o.parent_coordinate
                    WHERE ef.graph_name = f.graph_name AND ef.type_name = f.type_name
                      AND ef.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_construct_bound cb
                    WHERE cb.graph_name = o.graph_name AND cb.coordinate = o.coordinate)
