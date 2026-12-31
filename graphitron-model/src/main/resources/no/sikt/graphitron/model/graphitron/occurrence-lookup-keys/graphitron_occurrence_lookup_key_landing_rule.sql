-- Lookup key landing rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_lookup_key_landing.
-- Where each key position of a lookup key lands on the table the list reads: a column key on the column
-- its binding names there, at position 0; a node id of the list's own row on the node's own key column at
-- each position; and an input field's node id at the end of a path, of a node on another table or, over
-- a foreign key from the table to itself, on the reading table, on the column
-- graphitron_occurrence_node_id_carried carries each position back to, which the lookup key rule proves
-- for every position before it states the key. A node id binding two node types on one table lands as
-- the first of them by name, so a position lands once.
SELECT graph_name, coordinate, bound, key_coordinate, position, key_bound, key_kind, node_type_name,
       table_source_name, table_schema, table_name, column_name
  FROM (
    -- A column key, on its own column of the reading table.
    SELECT lk.graph_name, lk.coordinate, lk.bound, lk.key_coordinate, 0, lk.key_bound, lk.key_kind,
           CAST(NULL AS VARCHAR), oc.table_source_name, oc.table_schema, oc.table_name, oc.column_name
      FROM graphitron_occurrence_lookup_key lk
      JOIN graphitron_occurrence_column oc
        ON oc.graph_name = lk.graph_name AND oc.coordinate = lk.key_coordinate AND oc.bound = lk.key_bound
     WHERE lk.graph_name = ?1 AND lk.key_kind = 'COLUMN' AND lk.key_bound = lk.bound
    UNION ALL
    -- A node id of the list's own row, on the node's own key column at each position.
    SELECT lk.graph_name, lk.coordinate, lk.bound, lk.key_coordinate, n.position, lk.key_bound, lk.key_kind,
           n.node_type_name, n.table_source_name, n.table_schema, n.table_name, n.column_name
      FROM graphitron_occurrence_lookup_key lk
      JOIN graphitron_occurrence_node_id n
        ON n.graph_name = lk.graph_name AND n.coordinate = lk.key_coordinate AND n.bound = lk.key_bound
     WHERE lk.graph_name = ?1 AND lk.key_kind = 'NODE_ID' AND lk.key_bound = lk.bound
       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried c
                        WHERE c.graph_name = n.graph_name AND c.coordinate = n.coordinate
                          AND c.node_type_name = n.node_type_name)
       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id m
                        WHERE m.graph_name = n.graph_name AND m.coordinate = n.coordinate AND m.bound = n.bound
                          AND m.node_type_name < n.node_type_name)
    UNION ALL
    -- A node id at the end of a path, on the column of the reading table each position is carried back
    -- to.
    SELECT lk.graph_name, lk.coordinate, lk.bound, lk.key_coordinate, n.position, lk.key_bound, lk.key_kind,
           n.node_type_name, c.table_source_name, c.table_schema, c.table_name, c.column_name
      FROM graphitron_occurrence_lookup_key lk
      JOIN graphitron_occurrence_binding_table t
        ON t.graph_name = lk.graph_name AND t.coordinate = lk.coordinate AND t.bound = lk.bound
      JOIN graphitron_occurrence_node_id n
        ON n.graph_name = lk.graph_name AND n.coordinate = lk.key_coordinate AND n.bound = lk.key_bound
      JOIN graphitron_occurrence_node_id_carried c
        ON c.graph_name = n.graph_name AND c.coordinate = n.coordinate AND c.node_type_name = n.node_type_name
       AND c.position = n.position AND c.table_source_name = t.table_source_name
       AND c.table_schema = t.table_schema AND c.table_name = t.table_name
     WHERE lk.graph_name = ?1 AND lk.key_kind = 'NODE_ID'
       AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id m
                        WHERE m.graph_name = n.graph_name AND m.coordinate = n.coordinate AND m.bound = n.bound
                          AND m.node_type_name < n.node_type_name)
  ) landing (graph_name, coordinate, bound, key_coordinate, position, key_bound, key_kind, node_type_name,
             table_source_name, table_schema, table_name, column_name)
 WHERE landing.graph_name = ?1
