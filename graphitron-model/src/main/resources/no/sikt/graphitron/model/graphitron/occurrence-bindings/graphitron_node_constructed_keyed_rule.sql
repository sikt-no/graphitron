-- The nodes a @construct builds whose every key slot has a component: the slots their
-- @node(keyColumns:) writes, each with the Java type every construct of the node fills it with. A
-- node with an unfilled slot has no row, and NODE_KEY_SLOT_UNFILLED names the slot.
SELECT n.graph_name, n.type_name
  FROM graphitron_node_constructed n
 WHERE n.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_node_key_written w
                WHERE w.graph_name = n.graph_name AND w.type_name = n.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_node_key_written w
                    WHERE w.graph_name = n.graph_name AND w.type_name = n.type_name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_construct_component cc
                                       WHERE cc.graph_name = w.graph_name AND cc.type_name = w.type_name
                                         AND cc.slot = w.spelling))
