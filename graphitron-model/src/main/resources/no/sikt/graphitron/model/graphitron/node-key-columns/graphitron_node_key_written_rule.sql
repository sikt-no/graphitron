-- The entries a node's @node(keyColumns:) writes, in the order written, whatever backs the node: an
-- entry over a table resolves to a column, graphitron_node_key_written_column_rule's, and a constructed
-- node's entry is a slot as written, graphitron_node_key_slot_rule's. The directive does not repeat, so
-- its one application is ordinal 0.
SELECT n.graph_name,
       n.type_name,
       e.position,
       e.column_ref AS spelling,
       n.backing
  FROM graphitron_node n
  JOIN graphitron_directive_application_authored a
    ON a.graph_name = n.graph_name AND a.coordinate = n.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
  JOIN graphitron_ast_node_keycolumn_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.application_line = a.source_line AND e.application_column = a.source_column
 WHERE n.graph_name = ?1
