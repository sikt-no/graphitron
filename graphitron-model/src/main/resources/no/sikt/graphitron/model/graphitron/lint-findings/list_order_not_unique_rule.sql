-- A list read off one table, ordered by a written order, over a table with no row key: nothing can be
-- appended to make the order identify a row, so rows that tie on every listed column come back in an
-- order the database chooses. The row key is sql_row_key, the primary key or a unique key none of
-- whose columns admits NULL; a function's result and a view the jOOQ codegen gives no key have none,
-- and a type's node key does not count, being no key of the table. Only a written choice counts,
-- @defaultOrder or a value of the sort enum an @orderBy argument takes, and only where it states a
-- key: #tableKey on a keyless table sorts by every column, which LIST_ORDER_UNDETERMINED owns where
-- even that is empty. Read by a select or a routine read off the query root or below it, as the read
-- order defect counts them; a lookup answers in its keys' order, and a service or a write in the order
-- it hands back. One finding per field, at its definition, however many paths reach it. The
-- connection's sibling is connection_order_not_unique_rule.
SELECT DISTINCT o.graph_name,
       'list-order-not-unique' AS lint_rule,
       el.source_name,
       el.source_line,
       el.source_column,
       el.source_name || ':' || el.source_line || ':' || el.source_column AS place,
       'list ''' || f.type_name || '.' || f.field_name || ''' is ordered over ''' || t.table_name
         || ''', which has no primary key and no non-null unique key, so graphitron cannot make its order'
         || ' identify a row: rows that tie on every listed column come back in an order the database'
         || ' chooses, which can differ between executions. Declare a primary key on the table (for a'
         || ' view, a synthetic one in jOOQ codegen), or, if the listed columns are unique in fact, add'
         || ' ''list-order-not-unique'' to <disabledRules> in the <lint> block.' AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       el.source_line AS start_line,
       el.source_column AS start_column,
       el.source_line AS end_line,
       el.source_column AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_binding_table t ON t.graph_name = o.graph_name AND t.coordinate = o.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_connection pc
                    WHERE pc.graph_name = o.graph_name AND pc.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table ot
                    WHERE ot.graph_name = t.graph_name AND ot.coordinate = t.coordinate AND ot.bound <> t.bound
                    AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                                     WHERE dp.graph_name = ot.graph_name AND dp.coordinate = ot.coordinate
                                       AND dp.table_source_name = ot.table_source_name AND dp.table_schema = ot.table_schema
                                       AND dp.table_name = ot.table_name AND dp.base_name IS NOT NULL
                                       AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                                                AND dp.base_name = dp.table_name)))
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = t.graph_name AND dp.coordinate = t.coordinate
                      AND dp.table_source_name = t.table_source_name AND dp.table_schema = t.table_schema
                      AND dp.table_name = t.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
   AND NOT EXISTS (SELECT 1 FROM sql_row_key rk
                    WHERE rk.source_name = t.table_source_name AND rk.table_schema = t.table_schema
                      AND rk.table_name = t.table_name)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_choice c
                 JOIN graphitron_occurrence_ordering_key k
                   ON k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.choice = c.choice
                  AND k.bound = t.bound
                WHERE c.graph_name = o.graph_name AND c.coordinate = o.coordinate AND c.kind <> 'TABLE_KEY')
   AND (p.kind IS NULL OR p.kind = 'SELECT'
        OR p.kind = 'ROUTINE'
           AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                            WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                              AND ro.operation = 'MUTATION'))
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = el.graph_name AND i.source_name = el.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                      AND x.source_line = el.source_line AND x.source_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = o.graph_name AND r.rule_id = 'list-order-not-unique')
