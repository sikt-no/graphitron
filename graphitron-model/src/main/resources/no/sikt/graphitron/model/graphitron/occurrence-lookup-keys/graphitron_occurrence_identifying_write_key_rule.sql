-- Identifying write key rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write_key, ahead of the column rule, which reads it. The key an
-- update's or a delete's input covers: the primary key where it covers it, else the first unique key it
-- covers in the catalog's order of keys, the order the generated model walks them in. Covered is every
-- column of the key bound by some input field: a field bound to the column, a node id of the written
-- table's own node, or a node id carried back to the column through one foreign key. For an update a
-- node id of the written table's own node carried back through its foreign key to itself points at a
-- sibling row and never names this one, so it covers nothing. A write whose input covers no key has no
-- row.
SELECT w.graph_name, w.coordinate, w.kind, k.constraint_name AS key_constraint, w.table_source_name,
       w.table_schema, w.table_name
  FROM (-- The first covered key's place in the order: the primary key before every unique key, the unique
        -- keys by their position in the catalog's enumeration, distinct within a table.
        SELECT cv.graph_name, cv.coordinate, MIN(cv.place) AS place
          FROM (SELECT w.graph_name, w.coordinate,
                       CASE WHEN k.constraint_type = 'PRIMARY KEY' THEN -1 ELSE k.key_position END AS place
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
                                              AND bx.node_type_name = bn.node_type_name AND bx.position = bn.position)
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
                                                  AND sn.node_type_name = bx.node_type_name AND sn.position = bx.position
                                                  AND sn.table_source_name = w.table_source_name
                                                  AND sn.table_schema = w.table_schema
                                                  AND sn.table_name = w.table_name))))
               ) cv
         GROUP BY cv.graph_name, cv.coordinate) r
  JOIN graphitron_occurrence_producer_write w ON w.graph_name = r.graph_name AND w.coordinate = r.coordinate
  JOIN sql_constraint k
    ON k.source_name = w.table_source_name AND k.table_schema = w.table_schema AND k.table_name = w.table_name
   AND k.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
   AND CASE WHEN k.constraint_type = 'PRIMARY KEY' THEN -1 ELSE k.key_position END = r.place
 WHERE r.graph_name = ?1
