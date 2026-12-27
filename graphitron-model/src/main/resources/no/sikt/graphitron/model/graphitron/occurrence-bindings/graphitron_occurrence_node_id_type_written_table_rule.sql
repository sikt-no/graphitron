-- One rule's node id decisions in graphitron_occurrence_node_id_type_over_table, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- A write's ID return with neither @nodeId nor @field, or such an ID field of the payload it returns:
-- the id of the one node over the table the write mutates, which is what the write hands back.
SELECT o.graph_name,
       o.coordinate,
       nt.table_schema || '.' || nt.table_name AS bound,
       'WRITTEN_TABLE_NODE_TYPE' AS basis,
       nt.node_type_name,
       nt.table_source_name,
       nt.table_schema,
       nt.table_name,
       CAST(NULL AS VARCHAR) AS discriminating_container,
       'TABLE' AS backing
  FROM (SELECT graph_name, coordinate, element_coordinate, kind, coordinate AS write_coordinate
          FROM graphitron_occurrence WHERE graph_name = ?1
        UNION ALL
        SELECT graph_name, coordinate, element_coordinate, kind, parent_coordinate
          FROM graphitron_occurrence WHERE graph_name = ?1 AND parent_coordinate IS NOT NULL) o
  JOIN graphitron_occurrence_producer_write w
    ON w.graph_name = o.graph_name AND w.coordinate = o.write_coordinate
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.named_type = 'ID'
  JOIN graphitron_node_table nt
    ON nt.graph_name = w.graph_name AND nt.table_source_name = w.table_source_name
   AND nt.table_schema = w.table_schema AND nt.table_name = w.table_name AND nt.node_count = 1
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate))
