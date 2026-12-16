-- Identifying write column rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write_column. Every column of the written table an update's or a
-- delete's input binds, by the input field binding it, and its role. A column of the key the input
-- covers is KEY; a node id of the written table's own node whose key columns are the covered key plus
-- more drops its other columns, the key alone naming the row. Every other column a delete binds, and
-- every column where its input covers no key, is a FILTER the statement narrows by; every other
-- column an update binds is a SET it writes. A node id carried back to the written table through its
-- own foreign key to itself points at a sibling row and never names this one, so an update sets every
-- column it carries and covers no key by it.
SELECT c.graph_name, c.coordinate, c.input_coordinate, c.column_name,
       CASE WHEN c.kind = 'UPDATE' AND c.carrier = 'SELF_REFERENCE' THEN 'SET'
            WHEN kc.column_name IS NOT NULL THEN 'KEY'
            WHEN c.carrier = 'OWN_ID' AND ck.constraint_name IS NOT NULL
                 AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kk
                                  WHERE kk.source_name = c.table_source_name AND kk.table_schema = c.table_schema
                                    AND kk.table_name = c.table_name AND kk.constraint_name = ck.constraint_name
                                    AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id own
                                                     WHERE own.graph_name = c.graph_name
                                                       AND own.coordinate = c.input_coordinate
                                                       AND own.table_source_name = c.table_source_name
                                                       AND own.table_schema = c.table_schema
                                                       AND own.table_name = c.table_name
                                                       AND own.column_name = kk.column_name))
            THEN 'DROPPED'
            WHEN c.kind = 'UPDATE' THEN 'SET'
            ELSE 'FILTER' END AS role,
       c.kind, c.position, c.table_source_name, c.table_schema, c.table_name
  FROM (
        -- A field bound to a column of the written table.
        SELECT w.graph_name, w.coordinate, w.kind, oc.coordinate, oc.column_name, CAST(NULL AS INT), 'COLUMN',
               w.table_source_name, w.table_schema, w.table_name
          FROM graphitron_occurrence_producer_write w
          JOIN graphitron_occurrence o
            ON o.graph_name = w.graph_name AND o.field_coordinate = w.coordinate AND o.kind = 'INPUT_FIELD'
          JOIN graphitron_occurrence_column oc
            ON oc.graph_name = o.graph_name AND oc.coordinate = o.coordinate
           AND oc.table_source_name = w.table_source_name AND oc.table_schema = w.table_schema
           AND oc.table_name = w.table_name
         WHERE w.graph_name = ?1 AND w.kind IN ('UPDATE', 'DELETE')
        UNION ALL
        -- A node id of the written table's own node, each key position its own column.
        SELECT w.graph_name, w.coordinate, w.kind, n.coordinate, n.column_name, n.position, 'OWN_ID',
               w.table_source_name, w.table_schema, w.table_name
          FROM graphitron_occurrence_producer_write w
          JOIN graphitron_occurrence o
            ON o.graph_name = w.graph_name AND o.field_coordinate = w.coordinate AND o.kind = 'INPUT_FIELD'
          JOIN graphitron_occurrence_node_id n
            ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
           AND n.table_source_name = w.table_source_name AND n.table_schema = w.table_schema
           AND n.table_name = w.table_name
         WHERE w.graph_name = ?1 AND w.kind IN ('UPDATE', 'DELETE')
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried x
                            WHERE x.graph_name = n.graph_name AND x.coordinate = n.coordinate
                              AND x.bound = n.bound AND x.position = n.position)
        UNION ALL
        -- A node id carried back to a column of the written table through one foreign key, a reference to
        -- a row of the written table itself where the node is the written table's.
        SELECT w.graph_name, w.coordinate, w.kind, x.coordinate, x.column_name, x.position,
               CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_node_id xn
                                  WHERE xn.graph_name = x.graph_name AND xn.coordinate = x.coordinate
                                    AND xn.bound = x.bound AND xn.position = x.position
                                    AND xn.table_source_name = w.table_source_name
                                    AND xn.table_schema = w.table_schema AND xn.table_name = w.table_name)
                    THEN 'SELF_REFERENCE' ELSE 'REFERENCE' END,
               w.table_source_name, w.table_schema, w.table_name
          FROM graphitron_occurrence_producer_write w
          JOIN graphitron_occurrence o
            ON o.graph_name = w.graph_name AND o.field_coordinate = w.coordinate AND o.kind = 'INPUT_FIELD'
          JOIN graphitron_occurrence_node_id_carried x
            ON x.graph_name = o.graph_name AND x.coordinate = o.coordinate
           AND x.table_source_name = w.table_source_name AND x.table_schema = w.table_schema
           AND x.table_name = w.table_name
         WHERE w.graph_name = ?1 AND w.kind IN ('UPDATE', 'DELETE')
       ) c (graph_name, coordinate, kind, input_coordinate, column_name, position, carrier, table_source_name,
            table_schema, table_name)
  LEFT JOIN (-- The key the write's input covers: the primary key where it covers it, else the first unique key
        -- it covers in the catalog's order of keys, the order the generated model walks them in. Covered is
        -- every column of the key bound by some input field, a field, a node id of the written table's own
        -- node or one carried back to the column through one foreign key, for an update one of another
        -- table only.
        SELECT w.graph_name, w.coordinate, k.constraint_name
          FROM graphitron_occurrence_producer_write w
          JOIN sql_constraint k
            ON k.source_name = w.table_source_name AND k.table_schema = w.table_schema
           AND k.table_name = w.table_name AND k.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
         WHERE w.graph_name = ?1 AND w.kind IN ('UPDATE', 'DELETE')
           AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                            WHERE kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                              AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
                              AND kc.column_name NOT IN (SELECT bc.column_name FROM graphitron_occurrence bo
                          JOIN graphitron_occurrence_column bc
                            ON bc.graph_name = bo.graph_name AND bc.coordinate = bo.coordinate
                         WHERE bo.graph_name = w.graph_name AND bo.field_coordinate = w.coordinate
                           AND bo.kind = 'INPUT_FIELD' AND bc.table_source_name = w.table_source_name
                           AND bc.table_schema = w.table_schema AND bc.table_name = w.table_name
                        UNION
                        SELECT bn.column_name FROM graphitron_occurrence bo
                          JOIN graphitron_occurrence_node_id bn
                            ON bn.graph_name = bo.graph_name AND bn.coordinate = bo.coordinate
                         WHERE bo.graph_name = w.graph_name AND bo.field_coordinate = w.coordinate
                           AND bo.kind = 'INPUT_FIELD' AND bn.table_source_name = w.table_source_name
                           AND bn.table_schema = w.table_schema AND bn.table_name = w.table_name
                           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried bx
                                            WHERE bx.graph_name = bn.graph_name AND bx.coordinate = bn.coordinate
                                              AND bx.bound = bn.bound AND bx.position = bn.position)
                        UNION
                        SELECT bx.column_name FROM graphitron_occurrence bo
                          JOIN graphitron_occurrence_node_id_carried bx
                            ON bx.graph_name = bo.graph_name AND bx.coordinate = bo.coordinate
                         WHERE bo.graph_name = w.graph_name AND bo.field_coordinate = w.coordinate
                           AND bo.kind = 'INPUT_FIELD' AND bx.table_source_name = w.table_source_name
                           AND bx.table_schema = w.table_schema AND bx.table_name = w.table_name
                           AND (w.kind = 'DELETE'
                                OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id sn
                                                WHERE sn.graph_name = bx.graph_name AND sn.coordinate = bx.coordinate
                                                  AND sn.bound = bx.bound AND sn.position = bx.position
                                                  AND sn.table_source_name = w.table_source_name
                                                  AND sn.table_schema = w.table_schema
                                                  AND sn.table_name = w.table_name))))
           AND NOT EXISTS (SELECT 1 FROM sql_constraint k2
                            WHERE k2.source_name = k.source_name AND k2.table_schema = k.table_schema
                              AND k2.table_name = k.table_name AND k2.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
                              AND (k2.constraint_type = 'PRIMARY KEY' AND k.constraint_type <> 'PRIMARY KEY'
                                   OR k2.constraint_type = k.constraint_type AND k2.key_position < k.key_position)
                              AND NOT EXISTS (SELECT 1 FROM sql_constraint_column k2c
                            WHERE k2c.source_name = k2.source_name AND k2c.table_schema = k2.table_schema
                              AND k2c.table_name = k2.table_name AND k2c.constraint_name = k2.constraint_name
                              AND k2c.column_name NOT IN (SELECT bc.column_name FROM graphitron_occurrence bo
                          JOIN graphitron_occurrence_column bc
                            ON bc.graph_name = bo.graph_name AND bc.coordinate = bo.coordinate
                         WHERE bo.graph_name = w.graph_name AND bo.field_coordinate = w.coordinate
                           AND bo.kind = 'INPUT_FIELD' AND bc.table_source_name = w.table_source_name
                           AND bc.table_schema = w.table_schema AND bc.table_name = w.table_name
                        UNION
                        SELECT bn.column_name FROM graphitron_occurrence bo
                          JOIN graphitron_occurrence_node_id bn
                            ON bn.graph_name = bo.graph_name AND bn.coordinate = bo.coordinate
                         WHERE bo.graph_name = w.graph_name AND bo.field_coordinate = w.coordinate
                           AND bo.kind = 'INPUT_FIELD' AND bn.table_source_name = w.table_source_name
                           AND bn.table_schema = w.table_schema AND bn.table_name = w.table_name
                           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried bx
                                            WHERE bx.graph_name = bn.graph_name AND bx.coordinate = bn.coordinate
                                              AND bx.bound = bn.bound AND bx.position = bn.position)
                        UNION
                        SELECT bx.column_name FROM graphitron_occurrence bo
                          JOIN graphitron_occurrence_node_id_carried bx
                            ON bx.graph_name = bo.graph_name AND bx.coordinate = bo.coordinate
                         WHERE bo.graph_name = w.graph_name AND bo.field_coordinate = w.coordinate
                           AND bo.kind = 'INPUT_FIELD' AND bx.table_source_name = w.table_source_name
                           AND bx.table_schema = w.table_schema AND bx.table_name = w.table_name
                           AND (w.kind = 'DELETE'
                                OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id sn
                                                WHERE sn.graph_name = bx.graph_name AND sn.coordinate = bx.coordinate
                                                  AND sn.bound = bx.bound AND sn.position = bx.position
                                                  AND sn.table_source_name = w.table_source_name
                                                  AND sn.table_schema = w.table_schema
                                                  AND sn.table_name = w.table_name)))))
       ) ck ON ck.graph_name = c.graph_name AND ck.coordinate = c.coordinate
  LEFT JOIN sql_constraint_column kc
    ON kc.source_name = c.table_source_name AND kc.table_schema = c.table_schema AND kc.table_name = c.table_name
   AND kc.constraint_name = ck.constraint_name AND kc.column_name = c.column_name
 WHERE c.graph_name = ?1
