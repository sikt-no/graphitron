-- Child scope defect rule: the rows the occurrence-routes stage writes into graphitron_entry_defect
-- for a child read in a query of its own over a global table that needs a tenant's rows to find it. A
-- child over a global table runs on the key with an empty tenant part, where those rows are not.
-- A field over a global table read from a tenant's records handed to it, a write's payload field or one
-- under a record a @service handed back, whose query starts at the records' own table, at the
-- field: a global table's rows are read on the key with an empty tenant part, where the tenant's records
-- are not. Reading the record's row at its tenant first and the global table after is not generated
-- yet. A query starting at the path's first hop is not judged here, nor is one from a
-- record an @externalField hands over. Once per field, the detail the least of the records' tables.
SELECT c.graph_name, d.source_name, d.source_line, d.source_column,
       'TENANT_ROW_TO_GLOBAL_UNSUPPORTED' AS code, MIN(k.key_table) AS detail, 'occurrence-routes' AS stage
  FROM graphitron_occurrence_connection c
  JOIN graphitron_occurrence_lift l
    ON l.graph_name = c.graph_name AND l.source_key_coordinate = c.coordinate AND l.start = 'KEY_TABLE'
  JOIN graphitron_occurrence_source_key k ON k.graph_name = l.graph_name AND k.coordinate = l.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE c.graph_name = ?1 AND c.outcome = 'UNSCOPED'
   AND EXISTS (SELECT 1 FROM graphitron_tenant_column tc
                WHERE tc.graph_name = k.graph_name AND tc.source_name = k.key_source_name
                  AND tc.table_schema = k.key_schema AND tc.table_name = k.key_table)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                WHERE st.graph_name = k.graph_name AND st.coordinate = k.coordinate AND st.basis = 'HANDED')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphql_directive_application xf
                       ON xf.graph_name = po.graph_name AND xf.coordinate = po.element_coordinate
                      AND xf.directive_name = 'externalField'
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)
 GROUP BY c.graph_name, d.source_name, d.source_line, d.source_column
UNION ALL
-- A child read of its own over a global table whose path goes through a tenant's table, or whose query
-- starts at one, at the field: it runs once on the key with an empty tenant part, where the tenant's
-- rows are not, as a root read across scopes would. A child read inline runs in its parent's statement
-- and has no connection to judge. A record handed over whose own table is a tenant's is the arm
-- above's.
SELECT DISTINCT c.graph_name, d.source_name, d.source_line, d.source_column,
       'TENANT_READ_ACROSS_SCOPES', CAST(NULL AS VARCHAR), 'occurrence-routes'
  FROM graphitron_occurrence_connection c
  JOIN graphitron_occurrence_lift l
    ON l.graph_name = c.graph_name AND l.source_key_coordinate = c.coordinate
  JOIN graphitron_occurrence_source_key k ON k.graph_name = l.graph_name AND k.coordinate = l.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE c.graph_name = ?1 AND c.outcome = 'UNSCOPED'
   AND (EXISTS (SELECT 1 FROM graphitron_join_path_step st
                  JOIN graphitron_tenant_column tc
                    ON tc.graph_name = st.graph_name AND tc.source_name = st.to_source_name
                   AND tc.table_schema = st.to_schema AND tc.table_name = st.to_table
                 WHERE st.graph_name = l.graph_name AND st.coordinate = l.coordinate
                   AND st.target_type = l.path_target_type)
        OR l.start = 'KEY_TABLE'
           AND EXISTS (SELECT 1 FROM graphitron_tenant_column tc
                        WHERE tc.graph_name = k.graph_name AND tc.source_name = k.key_source_name
                          AND tc.table_schema = k.key_schema AND tc.table_name = k.key_table))
   AND NOT (l.start = 'KEY_TABLE'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_source_table hs
                          JOIN graphitron_tenant_column tc
                            ON tc.graph_name = hs.graph_name AND tc.source_name = hs.table_source_name
                           AND tc.table_schema = hs.table_schema AND tc.table_name = hs.table_name
                         WHERE hs.graph_name = o.graph_name AND hs.coordinate = o.coordinate
                           AND hs.basis = 'HANDED'))
