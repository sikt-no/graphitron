-- Ordering index rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_index.
-- The index a choice written with one sorts by, on each table the occurrence binds, one per
-- participant: its target binding, the type it orders, never a table along the way. The choice's
-- application is at the coordinate it is spelled by: a @defaultOrder or @order naming an index, or the
-- deprecated @index on a value carrying no @order. The index is the bound table's whose name the
-- spelling meets, folded by case; a table without it has no row, which ELEMENT_UNRESOLVED reports.
SELECT DISTINCT c.graph_name, c.coordinate, c.choice, bt.bound,
       ix.source_name AS index_source_name, ix.table_schema AS index_schema, ix.table_name AS index_table,
       ix.index_name
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_occurrence_binding_table bt ON bt.graph_name = c.graph_name AND bt.coordinate = c.coordinate
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = c.graph_name AND ra.coordinate = c.choice
   AND ra.directive_name IN ('defaultOrder', 'order', 'index')
  LEFT JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  LEFT JOIN graphitron_ast_index_entry ie
    ON ie.graph_name = ra.graph_name AND ie.source_name = ra.source_name
   AND ie.source_line = ra.source_line AND ie.source_column = ra.source_column
  JOIN sql_index ix
    ON ix.source_name = bt.table_source_name AND ix.table_schema = bt.table_schema
   AND ix.table_name = bt.table_name
   AND UPPER(ix.index_name) = UPPER(COALESCE(oe.index_ref, ie.index_ref))
 WHERE c.graph_name = ?1 AND c.kind <> 'TABLE_KEY' AND (oe.surface = 'INDEX' OR ie.index_ref IS NOT NULL)
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = bt.graph_name AND dp.coordinate = bt.coordinate
                      AND dp.table_source_name = bt.table_source_name AND dp.table_schema = bt.table_schema
                      AND dp.table_name = bt.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
   AND (ra.directive_name <> 'index'
        OR NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                        WHERE d.graph_name = ra.graph_name AND d.coordinate = ra.coordinate
                          AND d.directive_name = 'order'))
