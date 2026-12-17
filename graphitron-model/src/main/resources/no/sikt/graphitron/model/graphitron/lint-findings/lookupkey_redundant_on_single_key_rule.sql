-- A @lookupKey on a field returning one value, keyed by arguments each of one value, whose keys cover a
-- key identifying a row of the one table it reads: the lookup answers the one row those values name,
-- which is the row the same arguments read as a plain filter would, so the directive changes nothing.
-- At the root and below it alike, once per @lookupKey application. A list key, a list returned, and
-- keys covering no identifying key are lookups that answer something a filter does not, or are
-- refused elsewhere; a connection is refused as LOOKUP_KEY_ON_CONNECTION. The fix deletes the bare directive, which takes no arguments.
SELECT DISTINCT o.graph_name,
       'lookupkey-redundant-on-single-key' AS lint_rule,
       da.source_name,
       da.source_line,
       da.source_column,
       da.source_name || ':' || da.source_line || ':' || da.source_column AS place,
       f.type_name || '.' || f.field_name || ': @lookupKey has no effect on a single key; one value'
         || ' keyed by a key identifying a row reads that row as a plain filter on the same argument'
         || ' does. Remove @lookupKey, or add ''lookupkey-redundant-on-single-key'' to <disabledRules>'
         || ' in the <lint> block.' AS message,
       'Remove the redundant @lookupKey' AS fix_description,
       da.source_line AS start_line,
       da.source_column AS start_column,
       da.source_line AS end_line,
       da.source_column + 10 AS end_column,
       '' AS replacement
  FROM graphitron_occurrence_lookup_key lk
  JOIN graphitron_occurrence o ON o.graph_name = lk.graph_name AND o.coordinate = lk.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence ao
    ON ao.graph_name = lk.graph_name AND ao.parent_coordinate = lk.coordinate AND ao.kind = 'FIELD_ARGUMENT'
  JOIN graphql_directive_application da
    ON da.graph_name = ao.graph_name AND da.coordinate = ao.element_coordinate AND da.directive_name = 'lookupKey'
 WHERE lk.graph_name = ?1 AND NOT f.is_list
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table x
                    WHERE x.graph_name = lk.graph_name AND x.coordinate = lk.coordinate AND x.bound <> lk.bound)
   -- Every key argument one value.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ka
                     JOIN graphitron_argument a ON a.graph_name = ka.graph_name AND a.coordinate = ka.element_coordinate
                     JOIN graphql_directive_application kd
                       ON kd.graph_name = a.graph_name AND kd.coordinate = a.coordinate
                      AND kd.directive_name = 'lookupKey'
                    WHERE ka.graph_name = lk.graph_name AND ka.parent_coordinate = lk.coordinate
                      AND ka.kind = 'FIELD_ARGUMENT' AND a.is_list)
   -- Some identifying key whose every column a key states, directly, as a node id's own or carried back.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_key_column ik
                WHERE ik.graph_name = lk.graph_name AND ik.coordinate = lk.coordinate AND ik.bound = lk.bound
                  AND NOT EXISTS (
                    SELECT 1 FROM graphitron_occurrence_identifying_key_column ic
                     WHERE ic.graph_name = ik.graph_name AND ic.coordinate = ik.coordinate
                       AND ic.bound = ik.bound AND ic.rank = ik.rank
                       AND NOT EXISTS (
                         SELECT 1 FROM graphitron_occurrence_lookup_key k
                          WHERE k.graph_name = lk.graph_name AND k.coordinate = lk.coordinate
                            AND k.bound = lk.bound
                            AND (EXISTS (SELECT 1 FROM graphitron_occurrence_column kc
                                          WHERE k.key_kind = 'COLUMN' AND kc.graph_name = k.graph_name
                                            AND kc.coordinate = k.key_coordinate AND kc.bound = k.key_bound
                                            AND kc.table_source_name = ic.table_source_name
                                            AND kc.table_schema = ic.table_schema
                                            AND kc.table_name = ic.table_name
                                            AND kc.column_name = ic.column_name)
                              OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id kn
                                          WHERE k.key_kind = 'NODE_ID' AND k.key_bound = k.bound
                                            AND kn.graph_name = k.graph_name
                                            AND kn.coordinate = k.key_coordinate AND kn.bound = k.key_bound
                                            AND kn.table_source_name = ic.table_source_name
                                            AND kn.table_schema = ic.table_schema
                                            AND kn.table_name = ic.table_name
                                            AND kn.column_name = ic.column_name)
                              OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried kr
                                          WHERE k.key_kind = 'NODE_ID' AND kr.graph_name = k.graph_name
                                            AND kr.coordinate = k.key_coordinate AND kr.bound = k.key_bound
                                            AND kr.table_source_name = ic.table_source_name
                                            AND kr.table_schema = ic.table_schema
                                            AND kr.table_name = ic.table_name
                                            AND kr.column_name = ic.column_name)))))
   AND EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = da.graph_name AND i.source_name = da.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                      AND x.source_line = el.source_line AND x.source_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = o.graph_name AND r.rule_id = 'lookupkey-redundant-on-single-key')
