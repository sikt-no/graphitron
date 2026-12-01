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
  -- A key the accepting type's author wrote, resolvable here.
  JOIN graphitron_directive_application a
    ON a.graph_name = i.graph_name AND a.coordinate = i.type_name
   AND a.directive_name = 'key' AND a.origin = 'AUTHORED'
  JOIN graphitron_ast_federation_key_entry k
    ON k.graph_name = a.graph_name AND k.source_name = a.source_name
   AND k.source_line = a.source_line AND k.source_column = a.source_column
 WHERE e.graph_name = ?1 AND (COALESCE(k.resolvable, TRUE) = TRUE
   AND ((e.key_fields IS NULL
         AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application o
                           JOIN graphitron_ast_federation_key_entry ko
                             ON ko.graph_name = o.graph_name AND ko.source_name = o.source_name
                            AND ko.source_line = o.source_line AND ko.source_column = o.source_column
                          WHERE o.graph_name = a.graph_name AND o.coordinate = a.coordinate
                            AND o.directive_name = 'key' AND o.origin = 'AUTHORED'
                            AND o.ordinal <> a.ordinal AND COALESCE(ko.resolvable, TRUE) = TRUE))
     -- key: names, with no nested selection, exactly the fields the key binds at the type's table,
     -- which this stage has just stated: as many distinct names as the key has fields, every one of
     -- them among those fields. A key a field of which binds nothing is refused as a key.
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
                   AND kf.directive_name = a.directive_name AND kf.ordinal = a.ordinal))))
 GROUP BY e.graph_name, e.source_name, e.source_line, e.source_column, i.type_name
