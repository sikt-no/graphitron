-- Split query defect rule: the SPLIT_QUERY_REDUNDANT rows the occurrence-depth-defects stage writes
-- into graphitron_entry_defect, at the written @splitQuery: a field whose rows are fetched in a query of
-- their own whether the directive is written or not, so it changes nothing and is ignored with this
-- warning (Alf, 2026-11-19, 2026-11-25, 2026-12-01). A field with its own @service or @routine is a
-- producer of its own, and its @splitQuery is that producer's.
--
-- A field returning a table-bound type whose every occurrence reads a record handed over, by a
-- service, a write or an external field, the occurrence's source's basis saying so: the field re-reads
-- the record's rows by their keys whatever is written, under a type a Java object backs, on a payload's
-- data field, and on a nesting field under either, which takes its parent's basis.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'SPLIT_QUERY_REDUNDANT' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_directive_application da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'splitQuery' AND da.origin = 'AUTHORED' AND da.source_name IS NOT NULL
   AND ft.wrapper_type_name IS NULL
   AND EXISTS (SELECT 1 FROM graphitron_occurrence o
                 JOIN graphitron_occurrence_source_table st
                   ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate AND st.basis = 'HANDED'
                WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate AND o.kind = 'FIELD')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence o
                    WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate AND o.kind = 'FIELD'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                                       WHERE st.graph_name = o.graph_name AND st.coordinate = o.coordinate
                                         AND st.basis = 'HANDED'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = da.graph_name AND p.coordinate = da.coordinate
                      AND p.directive_name IN ('service', 'routine')))
UNION ALL
-- A @splitQuery on a child connection: each parent pages its own rows, which one statement shared with
-- the parent cannot do, so a child connection is fetched in a query of its own whether the directive
-- is written or not (Alf, 2026-11-25). The target is read off the field's target alone, so a function's
-- result type bound to no table is reached as a table's is. A field with its own @service is a producer
-- of its own and its @splitQuery is that producer's; a @routine's child connection is split all the
-- same.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'SPLIT_QUERY_REDUNDANT' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_directive_application da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'splitQuery' AND da.origin = 'AUTHORED' AND da.source_name IS NOT NULL
   AND ft.wrapper_type_name IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = ft.graph_name AND ro.type_name = ft.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = da.graph_name AND p.coordinate = da.coordinate
                      AND p.directive_name = 'service'))
UNION ALL
-- A @splitQuery on a field a voucher guards: its rows are read on the connection the parent's voucher
-- keys, which one statement shared with the parent, read on the caller's own, cannot do, so the field is
-- fetched in a query of its own whether the directive is written or not. A field with its own @service
-- is a producer of its own and its @splitQuery is that producer's.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'SPLIT_QUERY_REDUNDANT', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_directive_application da
  JOIN graphitron_voucher_guard g ON g.graph_name = da.graph_name AND g.coordinate = da.coordinate
 WHERE da.graph_name = ?1 AND (da.directive_name = 'splitQuery' AND da.origin = 'AUTHORED' AND da.source_name IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = da.graph_name AND p.coordinate = da.coordinate
                      AND p.directive_name = 'service'))
