-- @table on an input type: the table an input's fields are of is each consuming field's, so the directive
-- is ignored, and one naming another table than that says nothing anyone reads. The message says where
-- the table is stated instead: on the write for an input a delete takes, by what the write returns or on
-- the write for one an insert, an update or an upsert takes, and nowhere for any other. Where several
-- writes take the input, by the first of them written.
SELECT t.graph_name,
       'table-on-input-ignored' AS lint_rule,
       t.source_name,
       t.source_line,
       t.source_column,
       t.source_name || ':' || t.source_line || ':' || t.source_column AS place,
       '`@table` on input type ''' || t.type_name || ''' was ignored: an input''s backing table is derived from'
         || ' each consuming field, and the directive''s `name:` argument is never read. It is deprecated'
         || ' and will be rejected in a future release; remove it now.'
         || CASE WHEN t.operation IS NULL THEN ' This input''s fields resolve against each consuming field''s'
                   || ' table, so filters and lookup args need no directive.'
                 WHEN t.operation = 'DELETE' THEN ' For the consuming `@mutation(typeName: DELETE)` field,'
                   || ' set the write target with `@mutation(table: "...")` on the field, not with `@table` on'
                   || ' the input type.'
                 ELSE ' For the consuming `@mutation(typeName: ' || t.operation || ')` field, the write'
                   || ' target is derived from the field''s return type (a `@table` return, or a payload''s'
                   || ' `@table`-element data field); for an encoded-ID / scalar return, name it with'
                   || ' `@mutation(table: "...")` on the field.' END AS message,
       CAST(NULL AS VARCHAR) AS fix_description,
       CAST(NULL AS INT) AS start_line,
       CAST(NULL AS INT) AS start_column,
       CAST(NULL AS INT) AS end_line,
       CAST(NULL AS INT) AS end_column,
       CAST(NULL AS VARCHAR) AS replacement
  FROM (SELECT it.graph_name, it.type_name, ia.source_name, ia.source_line, ia.source_column,
               (SELECT me.operation
                  FROM graphitron_argument a
                  JOIN graphitron_field f
                    ON f.graph_name = a.graph_name AND f.type_name = a.type_name AND f.field_name = a.field_name
                  JOIN graphql_directive_application mu
                    ON mu.graph_name = f.graph_name AND mu.coordinate = f.coordinate
                   AND mu.directive_name = 'mutation'
                  JOIN graphitron_ast_mutation_entry me
                    ON me.graph_name = mu.graph_name AND me.source_name = mu.source_name
                   AND me.source_line = mu.source_line AND me.source_column = mu.source_column
                 WHERE a.graph_name = it.graph_name AND a.named_type = it.type_name
                 ORDER BY mu.source_name, mu.source_line, mu.source_column
                 FETCH FIRST 1 ROW ONLY) AS operation
          FROM graphql_directive_application ia
          JOIN graphitron_type it
            ON it.graph_name = ia.graph_name AND it.coordinate = ia.coordinate AND it.kind = 'INPUT_OBJECT'
         WHERE ia.graph_name = ?1 AND ia.directive_name = 'table') t
  JOIN graphql_ast_type_declaration_entry el
    ON el.graph_name = t.graph_name AND el.name = t.type_name AND el.source_name = t.source_name
   AND EXISTS (SELECT 1 FROM graphql_ast_entry e
                WHERE e.graph_name = t.graph_name AND e.source_name = t.source_name
                  AND e.source_line = t.source_line AND e.source_column = t.source_column
                  AND e.parent_line = el.source_line AND e.parent_column = el.source_column)
 WHERE EXISTS (SELECT 1 FROM store_graph_source_input i
                WHERE i.graph_name = t.graph_name AND i.source_name = t.source_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                    WHERE x.graph_name = el.graph_name AND x.source_name = el.source_name
                      AND x.source_line = el.source_line AND x.source_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                    WHERE r.graph_name = t.graph_name AND r.rule_id = 'table-on-input-ignored')
