-- Binding detail rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_binding_detail_table. A table an occurrence binds that is the table of one of its
-- participants told apart by a discriminator, where that table is not the base the participants
-- share. One row per such binding: two participants on one detail table are one row.
SELECT DISTINCT bt.graph_name, bt.coordinate, bt.bound
  FROM graphitron_occurrence_binding_table bt
  JOIN graphitron_occurrence_participant dp
    ON dp.graph_name = bt.graph_name AND dp.coordinate = bt.coordinate
   AND dp.table_source_name = bt.table_source_name AND dp.table_schema = bt.table_schema
   AND dp.table_name = bt.table_name AND dp.on_detail_table
 WHERE bt.graph_name = ?1
