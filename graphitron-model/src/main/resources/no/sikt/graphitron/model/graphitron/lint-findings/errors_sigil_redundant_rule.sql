-- @field(name: "$errors") on a field listing errors: whether such a field answers what its producer
-- catches follows from where it stands, so the name says nothing. It still parses, so that a schema
-- carrying it builds.
SELECT da.graph_name,
       'errors-sigil-redundant' AS lint_rule,
       da.source_name,
       da.source_line,
       da.source_column,
       da.source_name || ':' || da.source_line || ':' || da.source_column AS place,
       f.coordinate || ': @field(name: "$errors") is no longer needed: an errors field reads its errors'
         || ' from the payload its producer returns. Remove the directive.' AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       CAST(NULL AS INT) AS start_line,
       CAST(NULL AS INT) AS start_column,
       CAST(NULL AS INT) AS end_line,
       CAST(NULL AS INT) AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM graphql_directive_application da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate AND f.bound_name = '$errors'
  JOIN graphitron_errors_field ef
    ON ef.graph_name = f.graph_name AND ef.type_name = f.type_name AND ef.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'field'
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = da.graph_name AND i.source_name = da.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                      AND x.source_line = el.source_line AND x.source_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = da.graph_name AND r.rule_id = 'errors-sigil-redundant')
