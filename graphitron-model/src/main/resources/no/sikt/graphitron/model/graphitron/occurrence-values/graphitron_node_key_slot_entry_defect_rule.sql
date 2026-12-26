-- A constructed node's key slot no construct fills: graphitron_construct_component holds no value for it,
-- so the slot has no Java type and no id is encoded from it or decoded into it. Judged here, the first
-- stage holding both the node's key slots and the record's components. Reported at the @node, once
-- per node, the detail the first unfilled slot in key order.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'NODE_KEY_SLOT_UNFILLED' AS code,
       MIN(ks.slot) AS detail,
       'occurrence-values' AS stage
  FROM graphitron_node_key_slot ks
  JOIN graphql_directive_application a
    ON a.graph_name = ks.graph_name AND a.coordinate = ks.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
 WHERE ks.graph_name = ?1 AND (ks.position = (SELECT MIN(us.position) FROM graphitron_node_key_slot us
                                               WHERE us.graph_name = ks.graph_name AND us.type_name = ks.type_name
                                                 AND NOT EXISTS (SELECT 1 FROM graphitron_construct_component uc
                                                                  WHERE uc.graph_name = us.graph_name
                                                                    AND uc.type_name = us.type_name
                                                                    AND uc.slot = us.slot)))
 GROUP BY a.graph_name, a.source_name, a.source_line, a.source_column
