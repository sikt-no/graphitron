SELECT e.graph_name,
       e.source_name,
       e.source_line,
       e.source_column,
       i.type_name,
       'key' AS directive_name,
       MIN(a.ordinal) AS ordinal
  FROM graphitron_ast_accept_entry e
  JOIN graphql_directive_application d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.source_line AND d.source_column = e.source_column
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
  -- A key the accepting type's author wrote, resolvable here and binding in full, as
  -- graphitron_entity_key states it.
  JOIN graphitron_directive_application a
    ON a.graph_name = i.graph_name AND a.coordinate = i.type_name
   AND a.directive_name = 'key' AND a.origin = 'AUTHORED'
  JOIN graphitron_entity_key ek
    ON ek.graph_name = a.graph_name AND ek.type_name = a.coordinate
   AND ek.directive_name = a.directive_name AND ek.ordinal = a.ordinal
   AND ek.resolvable = TRUE AND ek.binds_in_full = TRUE
 WHERE e.graph_name = ?1 AND ((e.key_fields IS NULL
         AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application o
                           JOIN graphitron_entity_key ok
                             ON ok.graph_name = o.graph_name AND ok.type_name = o.coordinate
                            AND ok.directive_name = o.directive_name AND ok.ordinal = o.ordinal
                          WHERE o.graph_name = a.graph_name AND o.coordinate = a.coordinate
                            AND o.directive_name = 'key' AND o.origin = 'AUTHORED'
                            AND o.ordinal <> a.ordinal AND ok.resolvable = TRUE))
     -- key: names, with no nested selection, exactly the key's fields, which bind at the type's table
     -- as this stage has just stated: as many distinct names as the key has fields, every one of them
     -- among those fields.
     OR (e.key_fields IS NOT NULL
         AND NOT EXISTS (SELECT 1 FROM graphitron_ast_accept_key_entry s
                          WHERE s.graph_name = e.graph_name AND s.source_name = e.source_name
                   AND s.source_line = e.source_line AND s.source_column = e.source_column AND s.nested)
         AND (SELECT COUNT(DISTINCT s.field_name) FROM graphitron_ast_accept_key_entry s
               WHERE s.graph_name = e.graph_name AND s.source_name = e.source_name
                   AND s.source_line = e.source_line AND s.source_column = e.source_column)
             = (SELECT COUNT(*) FROM graphitron_key_field_binding kf WHERE kf.graph_name = a.graph_name AND kf.type_name = a.coordinate
                   AND kf.directive_name = a.directive_name AND kf.ordinal = a.ordinal)
         AND (SELECT COUNT(*) FROM graphitron_key_field_binding kf
               WHERE kf.graph_name = a.graph_name AND kf.type_name = a.coordinate
                   AND kf.directive_name = a.directive_name AND kf.ordinal = a.ordinal
                 AND kf.field_name IN (SELECT s.field_name FROM graphitron_ast_accept_key_entry s
                                        WHERE s.graph_name = e.graph_name AND s.source_name = e.source_name
                   AND s.source_line = e.source_line AND s.source_column = e.source_column))
             = (SELECT COUNT(*) FROM graphitron_key_field_binding kf WHERE kf.graph_name = a.graph_name AND kf.type_name = a.coordinate
                   AND kf.directive_name = a.directive_name AND kf.ordinal = a.ordinal)))
 GROUP BY e.graph_name, e.source_name, e.source_line, e.source_column, i.type_name
