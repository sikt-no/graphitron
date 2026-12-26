-- A constructed node's key: the slots its @node(keyColumns:) names, in the order written, of the record
-- the @construct returning it builds. A slot resolves against no table, so each entry is a slot as
-- written; whether a construct fills it, and with what Java type, is the component's to say, and a
-- key slot no construct fills is NODE_KEY_SLOT_UNFILLED. A constructed node writing no keyColumns has
-- no key slots, and is NODE_CONSTRUCTED_KEY_MISSING at its @node.
SELECT nc.graph_name,
       nc.type_name,
       e.position,
       'SLOT' AS source,
       e.column_ref AS slot
  FROM graphitron_node_constructed nc
  JOIN graphitron_directive_application_authored a
    ON a.graph_name = nc.graph_name AND a.coordinate = nc.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
  JOIN graphitron_ast_node_keycolumn_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.application_line = a.source_line AND e.application_column = a.source_column
 WHERE nc.graph_name = ?1
