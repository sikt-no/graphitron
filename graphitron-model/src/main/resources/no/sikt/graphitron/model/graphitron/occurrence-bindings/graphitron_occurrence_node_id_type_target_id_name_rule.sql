-- One rule's node id decisions in graphitron_occurrence_node_id_type_over_table, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- An argument's or input field's id: ID with neither @nodeId nor @field written, named for its
-- target: the node its need reaches, on a bare @nodeId's terms, all its needs reaching that one
-- node, and only where that node's table has no column of the name, as the own id. Not the id a node
-- fetcher decodes, which names no target: it is decoded by its own type id.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       bt.table_schema || '.' || bt.table_name AS bound,
       'TARGET_ID_NAME' AS basis,
       bt.type_name AS node_type_name,
       bt.table_source_name,
       bt.table_schema,
       bt.table_name,
       CAST(NULL AS VARCHAR) AS discriminating_container,
       'TABLE' AS backing
  FROM graphitron_occurrence o
  LEFT JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  LEFT JOIN graphitron_argument a
    ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
  JOIN graphitron_tabletype bt
    ON bt.graph_name = pn.graph_name AND pn.reached_table IS NOT NULL
   AND bt.type_name = pn.reached_node_type_name
 WHERE o.graph_name = ?1 AND (o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT') AND o.name = 'id'
   AND COALESCE(f.named_type, a.named_type) = 'ID'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node npn
                    WHERE npn.graph_name = o.graph_name AND npn.argument_coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'COLUMN'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table p2
                    WHERE p2.graph_name = pn.graph_name AND p2.coordinate = pn.coordinate
                      AND p2.target_type <> pn.target_type
                      AND p2.reached_node_type_name <> pn.reached_node_type_name)
   AND NOT EXISTS (SELECT 1 FROM sql_column c
                    WHERE c.source_name = bt.table_source_name AND c.table_schema = bt.table_schema
                      AND c.table_name = bt.table_name
                      AND (c.column_name_upper = 'ID' OR c.jooq_name_upper = 'ID')))
