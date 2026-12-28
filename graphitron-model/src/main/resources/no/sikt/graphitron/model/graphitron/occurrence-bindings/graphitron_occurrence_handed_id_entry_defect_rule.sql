-- Handed id defect rule: the rows the occurrence-bindings stage writes into graphitron_entry_defect for
-- an id a write hands, on its own field or a field of the object it returns, that is not the written
-- row's own. For example an ID @nodeId(typeName: "Film") on the payload of an insert into inventory
-- gives one HANDED_ID_OVER_PATH_UNSUPPORTED row at the field.
-- An id a write hands is encoded off the rows it wrote. On a field of the object, one whose node a path
-- reaches from those rows is valid and not generated yet: a path of the field's own, on whatever table
-- it ends, the written one included, or, with none, the one foreign key joining the two tables in either
-- direction. That is HANDED_ID_OVER_PATH_UNSUPPORTED, the detail the node's type. Any other id of a
-- node on another table than the written one is WRITE_ID_OF_ANOTHER_TABLE, the detail that table, a
-- path of the field's own ending elsewhere among them. An id of several nodes decodes by each
-- member's key and is its container's. An id a @service's records are encoded into is
-- SERVICE_RETURN_MISMATCH's, at occurrence-producers.
SELECT h.graph_name, h.source_name, h.source_line, h.source_column, h.code,
       MIN(CASE WHEN h.code = 'HANDED_ID_OVER_PATH_UNSUPPORTED' THEN h.node_type_name ELSE h.table_name END) AS detail,
       'occurrence-bindings' AS stage
  FROM (SELECT o.graph_name, el.source_name, el.source_line, el.source_column, t.node_type_name, t.table_name,
               CASE WHEN w.on_object
                     AND (EXISTS (SELECT 1 FROM graphitron_path p
                                    JOIN graphitron_join_path jp
                                      ON jp.graph_name = p.graph_name AND jp.coordinate = p.coordinate
                                     AND jp.target_type = p.target_type
                                   WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate
                                     AND p.origin <> 'EMPTY'
                                     AND jp.target_source_name = t.table_source_name
                                     AND jp.target_schema = t.table_schema AND jp.target_table = t.table_name)
                          OR NOT EXISTS (SELECT 1 FROM graphitron_path p
                                          WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate
                                            AND p.origin <> 'EMPTY')
                         AND NOT (t.table_source_name = w.table_source_name AND t.table_schema = w.table_schema
                                  AND t.table_name = w.table_name)
                         AND COALESCE((SELECT tr.constraints FROM sql_table_reference tr
                                        WHERE tr.source_name = w.table_source_name
                                          AND tr.table_schema = w.table_schema AND tr.table_name = w.table_name
                                          AND tr.referenced_source_name = t.table_source_name
                                          AND tr.referenced_schema = t.table_schema
                                          AND tr.referenced_table = t.table_name), 0)
                             + COALESCE((SELECT tr.constraints FROM sql_table_reference tr
                                          WHERE tr.source_name = t.table_source_name
                                            AND tr.table_schema = t.table_schema AND tr.table_name = t.table_name
                                            AND tr.referenced_source_name = w.table_source_name
                                            AND tr.referenced_schema = w.table_schema
                                            AND tr.referenced_table = w.table_name), 0) = 1)
                    THEN 'HANDED_ID_OVER_PATH_UNSUPPORTED'
                    WHEN NOT (t.table_source_name = w.table_source_name AND t.table_schema = w.table_schema
                              AND t.table_name = w.table_name)
                    THEN 'WRITE_ID_OF_ANOTHER_TABLE' END AS code
          -- Where a write hands an id: its own field, and each field of the object it returns.
          FROM (SELECT pw.graph_name, pw.coordinate, FALSE AS on_object,
                       pw.table_source_name, pw.table_schema, pw.table_name
                  FROM graphitron_occurrence_producer_write pw
                 WHERE pw.graph_name = ?1
                UNION ALL
                SELECT f.graph_name, f.coordinate, TRUE, pw.table_source_name, pw.table_schema, pw.table_name
                  FROM graphitron_occurrence_producer_write pw
                  JOIN graphitron_occurrence f
                    ON f.graph_name = pw.graph_name AND f.parent_coordinate = pw.coordinate AND f.kind = 'FIELD'
                 WHERE pw.graph_name = ?1) w
          JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
          JOIN graphitron_occurrence_node_id_type_over_table t
            ON t.graph_name = o.graph_name AND t.coordinate = o.coordinate
          JOIN graphql_ast_element_entry el
            ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
         WHERE w.graph_name = ?1
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types s
                            WHERE s.graph_name = t.graph_name AND s.coordinate = t.coordinate)) h
 WHERE h.code IS NOT NULL
 GROUP BY h.graph_name, h.source_name, h.source_line, h.source_column, h.code
