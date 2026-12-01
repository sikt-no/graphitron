-- Order index rule: the rows the occurrence-orderings stage writes into graphitron_order_index.
-- The index an INDEX order sorts by: the one of the table the list reads whose name the application's
-- index spelling meets, folded by case. An order whose index the table does not have has no row here,
-- which ELEMENT_UNRESOLVED reports; the sort keys read the index's columns from this row. A plural
-- routine write's order is read on the function's result, which has no index, so it has none.
SELECT DISTINCT r.graph_name, r.order_kind, r.choice, r.read_source_name, r.read_schema, r.read_table, r.surface,
       ix.source_name AS index_source_name, ix.table_schema AS index_schema, ix.table_name AS index_table,
       ix.index_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_order r
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name = r.application_directive AND ra.ordinal = r.application_ordinal
  LEFT JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = r.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  LEFT JOIN graphitron_ast_index_entry ie
    ON ie.graph_name = r.graph_name AND ie.source_name = ra.source_name
   AND ie.source_line = ra.source_line AND ie.source_column = ra.source_column
  JOIN sql_index ix
    ON ix.source_name = r.read_source_name AND ix.table_schema = r.read_schema
   AND ix.table_name = r.read_table AND UPPER(ix.index_name) = UPPER(COALESCE(oe.index_ref, ie.index_ref))
 WHERE r.graph_name = ?1 AND r.surface = 'INDEX'
