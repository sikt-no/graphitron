-- Lookup key rule: the rows the occurrence-lookup-keys stage writes into graphitron_occurrence_lookup_key.
-- The keys a caller narrows a list by: each @lookupKey argument of the field, or each field of the
-- input object one takes, that binds a column or a node id of the table the list reads; and an input
-- field's node id of a node on another table whose every key position its path's one foreign key
-- carries back to a column of the list's table, which the lookup keys on there. A slot with a path, a
-- @reference of its own, names what the path reaches and never the list's row, even where the path
-- comes back to the list's own table, so no column at its end is a key, and a node id at its end is one
-- only where the path's one foreign key carries it back. Ordered as the walk's
-- lookup mapping orders its slots, by the argument's ordinal and within an argument its input object's
-- field's ordinal, both stored; a node id's own key columns follow its binding's positions. Stated for every
-- field occurrence carrying the keys, inline, split or at the root, since where the lookup runs is
-- the producer's fact and not this one's.
SELECT graph_name, coordinate, bound, key_coordinate, key_bound, key_kind, argument_ordinal, field_ordinal
  FROM (
    -- A scalar or node id argument written @lookupKey, bound at the list's table.
    SELECT t.graph_name, t.coordinate, t.bound, a.ordinal, -1, k.coordinate, b.bound, b.kind
      FROM graphitron_occurrence_binding_table t
      JOIN graphitron_occurrence k
        ON k.graph_name = t.graph_name AND k.parent_coordinate = t.coordinate AND k.kind = 'FIELD_ARGUMENT'
      JOIN graphitron_argument a ON a.graph_name = k.graph_name AND a.coordinate = k.element_coordinate
      JOIN graphitron_occurrence_binding b
        ON b.graph_name = k.graph_name AND b.coordinate = k.coordinate AND b.bound = t.bound
       AND b.kind IN ('COLUMN', 'NODE_ID')
     WHERE t.graph_name = ?1
       AND EXISTS (SELECT 1 FROM graphitron_directive_application d
                    WHERE d.graph_name = a.graph_name AND d.coordinate = a.coordinate
                      AND d.directive_name = 'lookupKey')
       AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application r
                        WHERE r.graph_name = a.graph_name AND r.coordinate = a.coordinate
                          AND r.directive_name = 'reference')
    UNION ALL
    -- A field of the input object an argument written @lookupKey takes, bound at the list's table,
    -- or a node id at the end of a path carried back to it in full.
    SELECT t.graph_name, t.coordinate, t.bound, a.ordinal, f.ordinal, i.coordinate, b.bound, b.kind
      FROM graphitron_occurrence_binding_table t
      JOIN graphitron_occurrence k
        ON k.graph_name = t.graph_name AND k.parent_coordinate = t.coordinate AND k.kind = 'FIELD_ARGUMENT'
      JOIN graphitron_argument a ON a.graph_name = k.graph_name AND a.coordinate = k.element_coordinate
      JOIN graphitron_occurrence i
        ON i.graph_name = k.graph_name AND i.parent_coordinate = k.coordinate AND i.kind = 'INPUT_FIELD'
      JOIN graphitron_field f ON f.graph_name = i.graph_name AND f.coordinate = i.element_coordinate
      JOIN graphitron_occurrence_binding b
        ON b.graph_name = i.graph_name AND b.coordinate = i.coordinate AND b.kind IN ('COLUMN', 'NODE_ID')
     WHERE t.graph_name = ?1
       AND EXISTS (SELECT 1 FROM graphitron_directive_application d
                    WHERE d.graph_name = a.graph_name AND d.coordinate = a.coordinate
                      AND d.directive_name = 'lookupKey')
       AND ((b.bound = t.bound
             AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application r
                              WHERE r.graph_name = f.graph_name AND r.coordinate = f.coordinate
                                AND r.directive_name = 'reference'))
            OR (b.kind = 'NODE_ID'
                AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                                 WHERE n.graph_name = b.graph_name AND n.coordinate = b.coordinate
                                   AND n.bound = b.bound
                                   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried c
                                                    WHERE c.graph_name = n.graph_name AND c.coordinate = n.coordinate
                                                      AND c.node_type_name = n.node_type_name AND c.position = n.position
                                                      AND c.table_source_name = t.table_source_name
                                                      AND c.table_schema = t.table_schema
                                                      AND c.table_name = t.table_name))))
  ) slot (graph_name, coordinate, bound, argument_ordinal, field_ordinal, key_coordinate, key_bound, key_kind)
 WHERE slot.graph_name = ?1
