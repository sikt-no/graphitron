-- Write returning rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_producer_write_returning, the columns of the written table a write's RETURNING
-- carries. The written table's primary key, which every further read of the written rows lifts them
-- by.
SELECT w.graph_name, w.coordinate, kc.column_name, w.table_source_name, w.table_schema, w.table_name
  FROM graphitron_occurrence_producer_write w
  JOIN sql_constraint k
    ON k.source_name = w.table_source_name AND k.table_schema = w.table_schema
   AND k.table_name = w.table_name AND k.constraint_type = 'PRIMARY KEY'
  JOIN sql_constraint_column kc
    ON kc.source_name = k.source_name AND kc.table_schema = k.table_schema
   AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
 WHERE w.graph_name = ?1
UNION
-- The key columns of the node whose id the write's field, or a field of the object it returns, encodes
-- off the written row, as the node id decisions take it. The key columns the primary key already holds
-- come out once. Each arm reads one of the two places the ID can sit, the write's own field or a field
-- of the object it returns, so every lookup probes an index on its graph.
--
-- An ID naming a node over the written table with @nodeId(typeName:), on the write's own field:
SELECT w.graph_name, w.coordinate, nk.column_name, w.table_source_name, w.table_schema, w.table_name
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.named_type = 'ID'
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = f.graph_name AND cl.coordinate = f.coordinate AND cl.kind = 'NODE_ID'
  JOIN graphitron_node_keycolumn nk
    ON nk.graph_name = cl.graph_name AND nk.type_name = cl.named
 WHERE w.graph_name = ?1
   AND nk.table_source_name = w.table_source_name AND nk.table_schema = w.table_schema
   AND nk.table_name = w.table_name
UNION
-- the same, on a field of the object the write returns:
SELECT w.graph_name, w.coordinate, nk.column_name, w.table_source_name, w.table_schema, w.table_name
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.parent_coordinate = w.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.named_type = 'ID'
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = f.graph_name AND cl.coordinate = f.coordinate AND cl.kind = 'NODE_ID'
  JOIN graphitron_node_keycolumn nk
    ON nk.graph_name = cl.graph_name AND nk.type_name = cl.named
 WHERE w.graph_name = ?1
   AND nk.table_source_name = w.table_source_name AND nk.table_schema = w.table_schema
   AND nk.table_name = w.table_name
UNION
-- An ID naming no node, bare or under a @nodeId without a type name, where one node is over the
-- written table, on the write's own field:
SELECT w.graph_name, w.coordinate, nk.column_name, w.table_source_name, w.table_schema, w.table_name
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.named_type = 'ID'
  JOIN graphitron_node_table nt
    ON nt.graph_name = w.graph_name AND nt.table_source_name = w.table_source_name
   AND nt.table_schema = w.table_schema AND nt.table_name = w.table_name
  JOIN graphitron_node_keycolumn nk
    ON nk.graph_name = nt.graph_name AND nk.type_name = nt.node_type_name
 WHERE w.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                    WHERE cl.graph_name = f.graph_name AND cl.coordinate = f.coordinate
                      AND (cl.kind <> 'NODE_ID' OR cl.named IS NOT NULL))
UNION
-- the same, on a field of the object the write returns:
SELECT w.graph_name, w.coordinate, nk.column_name, w.table_source_name, w.table_schema, w.table_name
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.parent_coordinate = w.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.named_type = 'ID'
  JOIN graphitron_node_table nt
    ON nt.graph_name = w.graph_name AND nt.table_source_name = w.table_source_name
   AND nt.table_schema = w.table_schema AND nt.table_name = w.table_name
  JOIN graphitron_node_keycolumn nk
    ON nk.graph_name = nt.graph_name AND nk.type_name = nt.node_type_name
 WHERE w.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                    WHERE cl.graph_name = f.graph_name AND cl.coordinate = f.coordinate
                      AND (cl.kind <> 'NODE_ID' OR cl.named IS NOT NULL))
