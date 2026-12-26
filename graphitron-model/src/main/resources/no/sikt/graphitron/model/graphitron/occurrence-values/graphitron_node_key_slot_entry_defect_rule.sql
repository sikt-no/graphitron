-- A constructed node's key slot no construct fills: graphitron_construct_component holds no value for it,
-- so the slot has no Java type and no id is encoded from it or decoded into it. Judged here, the first
-- stage holding both the node's key slots and the record's components. Reported at the @node, once
-- per node, the detail the first unfilled slot in key order.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'NODE_KEY_SLOT_UNFILLED' AS code,
       MIN(kw.spelling) AS detail,
       'occurrence-values' AS stage
  FROM graphitron_node_key_slot ks
  JOIN graphitron_node_key_written kw
    ON kw.graph_name = ks.graph_name AND kw.type_name = ks.type_name AND kw.position = ks.position
  JOIN graphql_directive_application a
    ON a.graph_name = ks.graph_name AND a.coordinate = ks.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
 WHERE ks.graph_name = ?1 AND (ks.position = (SELECT MIN(us.position) FROM graphitron_node_key_slot us
                                                 JOIN graphitron_node_key_written uw
                                                   ON uw.graph_name = us.graph_name AND uw.type_name = us.type_name
                                                  AND uw.position = us.position
                                               WHERE us.graph_name = ks.graph_name AND us.type_name = ks.type_name
                                                 AND NOT EXISTS (SELECT 1 FROM graphitron_construct_component uc
                                                                  WHERE uc.graph_name = uw.graph_name
                                                                    AND uc.type_name = uw.type_name
                                                                    AND uc.slot = uw.spelling)))
 GROUP BY a.graph_name, a.source_name, a.source_line, a.source_column
