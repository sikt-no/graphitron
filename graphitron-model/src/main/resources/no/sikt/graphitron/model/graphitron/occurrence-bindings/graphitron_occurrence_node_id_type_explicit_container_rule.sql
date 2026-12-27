-- One rule's node id decisions in graphitron_occurrence_node_id_type_over_table, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and node type.
-- @nodeId(typeName:) naming an interface or union that is no node itself: each member that is, alone
-- on its table among the members, or on the container's own table and told apart there by the value
-- the container's discriminator states for it, the container then named, so an id of the member
-- names a row of the table only where the column holds that value. A member on a table of its own
-- beside a discriminated base is alone on it, and its table tells its rows apart. Members sharing a table that nothing tells apart decide nothing,
-- the decode not knowing which of them a key names.
SELECT o.graph_name,
       o.coordinate,
       bt.table_schema || '.' || bt.table_name AS bound,
       'EXPLICIT_TYPE_NAME' AS basis,
       m.member_type_name AS node_type_name,
       bt.table_source_name,
       bt.table_schema,
       bt.table_name,
       dp.container_name AS discriminating_container,
       'TABLE' AS backing
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim_container kc
    ON kc.graph_name = o.graph_name AND kc.coordinate = o.element_coordinate
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = kc.graph_name AND cl.coordinate = kc.coordinate AND cl.kind = kc.kind
   AND cl.claimer = kc.claimer
  JOIN graphitron_type_member m
    ON m.graph_name = cl.graph_name AND m.container_name = cl.named
  JOIN graphitron_tabletype bt
    ON bt.graph_name = m.graph_name AND bt.type_name = m.member_type_name
  JOIN graphitron_node n
    ON n.graph_name = m.graph_name AND n.type_name = m.member_type_name
  LEFT JOIN graphitron_discriminated_participant dp
    ON dp.graph_name = m.graph_name AND dp.container_name = m.container_name
   AND dp.member_type_name = m.member_type_name
   AND EXISTS (SELECT 1 FROM graphitron_discriminate_column dc
                WHERE dc.graph_name = dp.graph_name AND dc.type_name = dp.container_name
                  AND dc.table_source_name = bt.table_source_name AND dc.table_schema = bt.table_schema
                  AND dc.table_name = bt.table_name)
 WHERE o.graph_name = ?1 AND (dp.graph_name IS NOT NULL
   OR NOT EXISTS (SELECT 1 FROM graphitron_type_member m2
                     JOIN graphitron_tabletype bt2
                       ON bt2.graph_name = m2.graph_name AND bt2.type_name = m2.member_type_name
                     JOIN graphitron_node n2
                       ON n2.graph_name = m2.graph_name AND n2.type_name = m2.member_type_name
                    WHERE m2.graph_name = m.graph_name AND m2.container_name = m.container_name
                      AND m2.member_type_name <> m.member_type_name
                      AND bt2.table_source_name = bt.table_source_name
                      AND bt2.table_schema = bt.table_schema AND bt2.table_name = bt.table_name))
