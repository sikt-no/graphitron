-- Facet reference defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for the @reference facets a connection graphitron generates facets for
-- cannot count. Both arms read graphitron_occurrence_table_facets, the connections whose facets are
-- generated, so a connection graphitron_occurrence_facet_carrier_entry_defect_rule refuses draws its
-- code alone. A @reference facet's counts join its path onto the connection's table and count distinct
-- rows by that table's primary key, along the join path its own generated filter carries.
--
-- The arms read graphitron_occurrence_table_facets, which occurrence-depths writes, and
-- graphitron_occurrence_condition, which occurrence-bindings writes, so they are raised here, after
-- both. The detail names one such facet, the first by name.
--
-- A connection with generated facets surfacing a @reference facet whose element table has no primary
-- key, at the producing field. The element is a table-bound type wherever the connection has a row.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'FACET_REFERENCE_WITHOUT_PRIMARY_KEY' AS code,
       MIN(pf.facet_name) AS detail,
       'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer_facet pf
  JOIN graphitron_occurrence o ON o.graph_name = pf.graph_name AND o.coordinate = pf.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pf.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_table_facets tf
                WHERE tf.graph_name = pf.graph_name AND tf.coordinate = pf.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_facet_binding fb
                WHERE fb.graph_name = pf.graph_name AND fb.type_name = pf.facet_type_name
                  AND fb.field_name = pf.facet_name AND fb.reference_bound)
   AND EXISTS (SELECT 1 FROM graphitron_tabletype tt
                WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
                  AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                                   WHERE pk.source_name = tt.table_source_name
                                     AND pk.table_schema = tt.table_schema
                                     AND pk.table_name = tt.table_name))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A connection with generated facets surfacing a @reference facet under @condition(override: true), on
-- the field or on the filter argument the facet arrives through, at the producing field: the override
-- replaces the generated filter the facet takes its join path from.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'FACET_REFERENCE_UNDER_CONDITION_OVERRIDE',
       MIN(pf.facet_name),
       'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_facet pf
  JOIN graphitron_occurrence o ON o.graph_name = pf.graph_name AND o.coordinate = pf.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pf.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_table_facets tf
                WHERE tf.graph_name = pf.graph_name AND tf.coordinate = pf.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_facet_binding fb
                WHERE fb.graph_name = pf.graph_name AND fb.type_name = pf.facet_type_name
                  AND fb.field_name = pf.facet_name AND fb.reference_bound)
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_condition oc
                 WHERE oc.graph_name = pf.graph_name AND oc.coordinate = pf.coordinate
                   AND oc.override_written)
        OR EXISTS (SELECT 1 FROM graphitron_occurrence fo
                     JOIN graphitron_occurrence_condition oc
                       ON oc.graph_name = fo.graph_name AND oc.coordinate = fo.parent_coordinate
                    WHERE fo.graph_name = pf.graph_name AND fo.coordinate = pf.filter_coordinate
                      AND oc.override_written))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
