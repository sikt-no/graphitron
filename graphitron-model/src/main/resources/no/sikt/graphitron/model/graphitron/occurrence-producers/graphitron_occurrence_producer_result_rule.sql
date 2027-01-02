-- Producer result rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_result.
SELECT r.graph_name,
       r.coordinate,
       r.shape,
       r.class_name,
       r.table_source_name,
       r.table_schema,
       r.table_name,
       oc.source_name AS class_source_ref,
       oc.class_name AS class_name_ref
  FROM (SELECT s.graph_name, s.coordinate, s.shape,
               CASE WHEN s.shape IN ('SCALAR', 'CONNECTION') THEN CAST(NULL AS VARCHAR)
                    WHEN s.kind = 'SERVICE' THEN s.element_class
                    WHEN s.shape IN ('SINGLE_RECORD', 'RECORD_LIST') THEN t.record_class_fqn
                    ELSE CAST(NULL AS VARCHAR) END,
               -- The lift: a result of records is lifted onto the table whose rows they are.
               CASE WHEN s.shape IN ('SINGLE_RECORD', 'RECORD_LIST') THEN s.table_source_name END,
               CASE WHEN s.shape IN ('SINGLE_RECORD', 'RECORD_LIST') THEN s.table_schema END,
               CASE WHEN s.shape IN ('SINGLE_RECORD', 'RECORD_LIST') THEN s.table_name END
          FROM (SELECT graph_name, coordinate, kind,
                 CASE WHEN connection THEN 'CONNECTION'
                      WHEN target_kind IN ('SCALAR', 'ENUM') THEN 'SCALAR'
                      -- A service hands back what its method declares: records of a table, lifted onto it
                      -- where the field's type is, as a @table type, members on tables, or a payload whose
                      -- data field re-reads them; under any other type an object, read as handed.
                      WHEN kind = 'SERVICE' THEN
                        CASE WHEN element_table IS NULL
                                  OR NOT (bound_table IS NOT NULL OR polymorphic OR payload) THEN 'OBJECT'
                             WHEN delivery = 'MANY' THEN 'RECORD_LIST' ELSE 'SINGLE_RECORD' END
                      -- A select, a lookup and a routine produce rows, as a write does onto a table-bound
                      -- type; a routine's payload is an object.
                      WHEN kind IN ('SELECT', 'LOOKUP') OR bound_table IS NOT NULL OR polymorphic
                           OR (kind = 'ROUTINE' AND NOT payload)
                        THEN CASE WHEN is_list THEN 'RECORD_LIST' ELSE 'SINGLE_RECORD' END
                      -- A write under any other type hands the records of the table it writes, as a service
                      -- handing records does, as many as it answers.
                      WHEN kind IN ('INSERT', 'UPDATE', 'DELETE') AND write_table IS NOT NULL
                        THEN CASE WHEN write_cardinality = 'MANY' THEN 'RECORD_LIST' ELSE 'SINGLE_RECORD' END
                      ELSE 'OBJECT' END,
                 element_class,
                 -- A service's table is its type's where one is bound, the records' own under a payload or
                 -- across members; a write's its type's where one is bound, else the table it writes.
                 CASE WHEN kind = 'SERVICE' THEN COALESCE(bound_source_name, element_source_name)
                      WHEN kind = 'ROUTINE' THEN COALESCE(routine_source_name, bound_source_name)
                      WHEN kind IN ('INSERT', 'UPDATE', 'DELETE') AND NOT polymorphic THEN COALESCE(bound_source_name, write_source_name)
                      ELSE bound_source_name END,
                 CASE WHEN kind = 'SERVICE' THEN COALESCE(bound_schema, element_schema)
                      WHEN kind = 'ROUTINE' THEN COALESCE(routine_schema, bound_schema)
                      WHEN kind IN ('INSERT', 'UPDATE', 'DELETE') AND NOT polymorphic THEN COALESCE(bound_schema, write_schema)
                      ELSE bound_schema END,
                 CASE WHEN kind = 'SERVICE' THEN COALESCE(bound_table, element_table)
                      WHEN kind = 'ROUTINE' THEN COALESCE(routine_table, bound_table)
                      WHEN kind IN ('INSERT', 'UPDATE', 'DELETE') AND NOT polymorphic THEN COALESCE(bound_table, write_table)
                      ELSE bound_table END
            -- What the producer's field returns and its call hands back, one row per producer.
            FROM (
                SELECT p.graph_name, p.coordinate, p.kind, f.is_list, ft.wrapper_type_name IS NOT NULL, tt.kind,
                       -- A type with no table that a producer returns and whose data field re-reads is a payload.
                       EXISTS (SELECT 1 FROM graphitron_payload_data_field pd
                                WHERE pd.graph_name = ft.graph_name AND pd.type_name = ft.target_type_name
                                  AND pd.kind = 'RECORDS'),
                       b.table_source_name, b.table_schema, b.table_name,
                       EXISTS (SELECT 1 FROM graphitron_type_member pm
                                 JOIN graphitron_table_shaped_type mb
                                   ON mb.graph_name = pm.graph_name AND mb.type_name = pm.member_type_name
                                WHERE pm.graph_name = ft.graph_name AND pm.container_name = ft.target_type_name),
                       rr.table_source_name, rr.table_schema, rr.table_name,
                       m.result_delivery, m.result_element_class, et.source_name, et.table_schema, et.table_name,
                       pw.table_source_name, pw.table_schema, pw.table_name, pc.cardinality
                  FROM graphitron_occurrence_producer p
                  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
                  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                  JOIN graphitron_field_target ft
                    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
                  LEFT JOIN graphitron_type tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
                  LEFT JOIN graphitron_tabletype b ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
                  LEFT JOIN graphitron_routine_result rr
                    ON rr.graph_name = f.graph_name AND rr.type_name = f.type_name AND rr.field_name = f.field_name
                  LEFT JOIN graphitron_occurrence_call_method s
                    ON s.graph_name = p.graph_name AND s.coordinate = p.coordinate AND s.call = 'producer'
                   AND s.call_kind = 'SERVICE'
                  LEFT JOIN code_method m
                    ON m.source_name = s.method_source_name AND m.class_name = s.method_class_name
                   AND m.method_name = s.method_name AND m.descriptor = s.method_descriptor
                  -- The table whose record class a service's element is, where one is.
                  LEFT JOIN (SELECT gs.graph_name, st.source_name, st.table_schema, st.table_name, st.record_class_fqn
                               FROM store_graph_source gs JOIN sql_table st ON st.source_name = gs.source_name
                              WHERE gs.graph_name = ?1) et
                    ON et.graph_name = p.graph_name AND et.record_class_fqn = m.result_element_class
                  -- The table a write writes and how many of its rows it answers.
                  LEFT JOIN graphitron_occurrence_producer_write pw
                    ON pw.graph_name = p.graph_name AND pw.coordinate = p.coordinate
                  LEFT JOIN graphitron_occurrence_producer_cardinality pc
                    ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate
                 WHERE p.graph_name = ?1
                 ) produced (graph_name, coordinate, kind, is_list, connection, target_kind, payload,
                             bound_source_name, bound_schema, bound_table, polymorphic,
                             routine_source_name, routine_schema, routine_table,
                             delivery, element_class, element_source_name, element_schema, element_table,
                             write_source_name, write_schema, write_table, write_cardinality)
           WHERE graph_name = ?1)
               s (graph_name, coordinate, kind, shape, element_class, table_source_name, table_schema,
                  table_name)
          LEFT JOIN sql_table t
            ON t.source_name = s.table_source_name AND t.table_schema = s.table_schema
           AND t.table_name = s.table_name)
       r (graph_name, coordinate, shape, class_name, table_source_name, table_schema,
          table_name)
  -- The class by its key: the copy the graph resolves the name to, as
  -- graphitron_occurrence_source_object decides it.
  LEFT JOIN code_classpath_class oc ON oc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND oc.class_name = r.class_name
 WHERE r.graph_name = ?1
