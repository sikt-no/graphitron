-- One rule's node id decisions in graphitron_occurrence_node_id_type, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- An argument's or input field's bare @nodeId: the node its need reaches, the need's target where
-- that is a node, else the one node over the table it lands on. A slot with several needs decides
-- where they all reach that one node, as the generator reads a nested input whose participants
-- agree, and for an argument, which the manual lets stand for any implementation, one node per
-- table its needs land on.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       bt.table_schema || '.' || bt.table_name AS bound,
       'TARGET_TABLE_NODE_TYPE' AS basis,
       bt.type_name AS node_type_name,
       bt.table_source_name,
       bt.table_schema,
       bt.table_name
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
  JOIN graphitron_tabletype bt
    ON bt.graph_name = pn.graph_name AND pn.reached_table IS NOT NULL
   AND bt.type_name = pn.reached_node_type_name
 WHERE o.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table p2
                    WHERE p2.graph_name = pn.graph_name AND p2.coordinate = pn.coordinate
                      AND p2.target_type <> pn.target_type
                      AND (o.kind <> 'FIELD_ARGUMENT'
                           OR (p2.reached_source_name = pn.reached_source_name
                               AND p2.reached_schema = pn.reached_schema
                               AND p2.reached_table = pn.reached_table))
                      AND p2.reached_node_type_name <> pn.reached_node_type_name)
   -- A record a @service takes decides ahead of every need, in its own rule files.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter rp
                    JOIN graphitron_occurrence_call_declared_parameter rpd
                      ON rpd.graph_name = rp.graph_name AND rpd.coordinate = rp.coordinate AND rpd.call = rp.call
                     AND rpd.position = rp.position
                    WHERE rp.graph_name = o.graph_name AND rp.landing_coordinate = o.coordinate
                      AND rp.fill = 'ARGUMENT' AND rp.call_kind = 'SERVICE' AND rpd.record_table IS NOT NULL)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member rm
                    WHERE rm.graph_name = o.graph_name AND rm.coordinate = o.coordinate
                      AND rm.stated_by = 'SERVICE' AND rm.record_table IS NOT NULL))
