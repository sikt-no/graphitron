SELECT d.graph_name,
       d.coordinate AS type_name,
       'internalGraphitronVoucher' AS field_name,
       CASE d.directive_name WHEN 'issue' THEN 'ISSUE' ELSE 'ACCEPT' END AS role,
       CAST(COALESCE((SELECT MAX(f.ordinal) + 1 FROM graphql_field f
                       WHERE f.graph_name = d.graph_name AND f.type_name = d.coordinate), 0) AS INT) AS ordinal,
       d.source_name,
       d.source_line,
       d.source_column
  FROM graphql_directive_application d
  JOIN graphql_type_element t ON t.graph_name = d.graph_name AND t.type_name = d.coordinate
 WHERE d.graph_name = ?1 AND (d.directive_name IN ('issue', 'accept')
   -- A type marked both, refused at each marker, is given the issuing one, which absorbs its fields.
   AND (d.directive_name = 'issue'
        OR NOT EXISTS (SELECT 1 FROM graphql_directive_application o
                        WHERE o.graph_name = d.graph_name AND o.coordinate = d.coordinate
                          AND o.directive_name = 'issue'))
   -- An authored field of the name, refused at the marker, keeps the coordinate.
   AND NOT EXISTS (SELECT 1 FROM graphql_field_element f
                    WHERE f.graph_name = d.graph_name AND f.type_name = d.coordinate
                      AND f.field_name = 'internalGraphitronVoucher'))
