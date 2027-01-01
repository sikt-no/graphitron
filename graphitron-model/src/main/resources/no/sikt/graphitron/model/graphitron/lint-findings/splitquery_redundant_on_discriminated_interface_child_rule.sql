-- @splitQuery on a field of a type no root operation names returning an interface whose participants a
-- discriminator tells apart on one table: that read is always a statement of its own, batched for the
-- parents, so the split the directive asks for is already its delivery. One with @service beside it is
-- splitquery-redundant-on-service-child's, and one the store already warns of, SPLIT_QUERY_REDUNDANT, as
-- under a record a service handed over, draws that alone. The fix deletes the bare directive.
SELECT da.graph_name,
       'splitquery-redundant-on-discriminated-interface-child' AS lint_rule,
       da.source_name,
       da.source_line,
       da.source_column,
       da.source_name || ':' || da.source_line || ':' || da.source_column AS place,
       f.coordinate || ': @splitQuery is redundant on a field returning a single-table discriminated'
         || ' interface; the discriminated read is always its own statement, and every cardinality, single'
         || ' included, already batches it for the parents. The directive will be ignored.' AS message,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphql_ast_applied_argument_entry w
                              WHERE w.graph_name = da.graph_name AND w.source_name = da.source_name
                                AND w.parent_line = da.source_line AND w.parent_column = da.source_column)
            THEN 'Remove the redundant @splitQuery' END AS fix_description,
       da.source_line AS start_line,
       da.source_column AS start_column,
       da.source_line AS end_line,
       da.source_column + 11 AS end_column,
       '' AS replacement
  FROM graphql_directive_application da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'splitQuery'
   AND EXISTS (SELECT 1 FROM graphitron_discriminated_participant dp
                WHERE dp.graph_name = ft.graph_name AND dp.container_name = ft.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application s
                    WHERE s.graph_name = da.graph_name AND s.coordinate = da.coordinate
                      AND s.directive_name = 'service')
   AND NOT EXISTS (SELECT 1 FROM graphitron_entry_defect e
                    WHERE e.graph_name = da.graph_name AND e.source_name = da.source_name
                      AND e.source_line = da.source_line AND e.source_column = da.source_column
                      AND e.code = 'SPLIT_QUERY_REDUNDANT')
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation o
                    WHERE o.graph_name = f.graph_name AND o.type_name = f.type_name)
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = da.graph_name AND i.source_name = da.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                      AND x.source_line = el.source_line AND x.source_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = da.graph_name AND r.rule_id = 'splitquery-redundant-on-discriminated-interface-child')
