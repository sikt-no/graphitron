-- One rule's node id decisions in graphitron_occurrence_node_id_type, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- @nodeId(typeName:) naming an interface or union that is no node itself: each member that is,
-- alone on its table among the members.
SELECT o.graph_name,
       o.coordinate,
       bt.table_schema || '.' || bt.table_name AS bound,
       'EXPLICIT_TYPE_NAME' AS basis,
       m.member_type_name AS node_type_name,
       bt.table_source_name,
       bt.table_schema,
       bt.table_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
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
 WHERE o.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_type_member m2
                     JOIN graphitron_tabletype bt2
                       ON bt2.graph_name = m2.graph_name AND bt2.type_name = m2.member_type_name
                     JOIN graphitron_node n2
                       ON n2.graph_name = m2.graph_name AND n2.type_name = m2.member_type_name
                    WHERE m2.graph_name = m.graph_name AND m2.container_name = m.container_name
                      AND m2.member_type_name <> m.member_type_name
                      AND bt2.table_source_name = bt.table_source_name
                      AND bt2.table_schema = bt.table_schema AND bt2.table_name = bt.table_name))
