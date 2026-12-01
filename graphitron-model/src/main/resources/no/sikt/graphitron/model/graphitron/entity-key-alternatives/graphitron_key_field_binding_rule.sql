-- How each field of a @key binds at its entity's own table, an authored key's and the node key
-- federation synthesises alike. A field binds there when it is
-- a single-segment selection whose occurrence binds a column of that table, or when it is the key's
-- only field and the node's own id, which binds the node id (the id-contract ruling in
-- fact-model.adoc: an id carrying @field(name:) binds a column instead). A selection that binds
-- nothing there draws no row, which is the entity key stage's refusal. The key's entries are reached
-- through the authored application's written position, probed on their whole key.
SELECT a.graph_name,
       a.coordinate AS type_name,
       a.directive_name,
       a.ordinal,
       p.position,
       g.segment_name AS field_name,
       b.kind,
       tt.table_source_name,
       tt.table_schema,
       tt.table_name
  FROM graphitron_directive_application a
  JOIN graphitron_tabletype tt
    ON tt.graph_name = a.graph_name AND tt.type_name = a.coordinate AND tt.named_type_kind = 'OBJECT'
  JOIN graphitron_ast_federation_key_selection_entry p
    ON p.graph_name = a.graph_name AND p.source_name = a.source_name
   AND p.source_line = a.source_line AND p.source_column = a.source_column
  JOIN graphitron_ast_federation_key_segment_entry g
    ON g.graph_name = p.graph_name AND g.source_name = p.source_name
   AND g.source_line = p.source_line AND g.source_column = p.source_column
   AND g.position = p.position AND g.segment_position = 0
  JOIN graphitron_occurrence_binding b
    ON b.graph_name = a.graph_name AND b.coordinate = a.coordinate || '.' || g.segment_name
   AND b.bound = tt.table_schema || '.' || tt.table_name
 WHERE a.graph_name = ?1 AND (a.directive_name = 'key' AND a.origin = 'AUTHORED'
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_federation_key_segment_entry h
                    WHERE h.graph_name = g.graph_name AND h.source_name = g.source_name
                      AND h.source_line = g.source_line AND h.source_column = g.source_column
                      AND h.position = g.position AND h.segment_position = 1)
   AND (b.kind = 'COLUMN'
        -- The node's own id, alone in its key: the id field, bound to the type's own node.
        OR (b.kind = 'NODE_ID' AND g.segment_name = 'id' AND p.position = 0
            AND NOT EXISTS (SELECT 1 FROM graphitron_ast_federation_key_selection_entry q
                             WHERE q.graph_name = p.graph_name AND q.source_name = p.source_name
                               AND q.source_line = p.source_line AND q.source_column = p.source_column
                               AND q.position = 1)
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                         WHERE n.graph_name = b.graph_name AND n.coordinate = b.coordinate
                           AND n.bound = b.bound AND n.position = 0
                           AND n.node_type_name = a.coordinate))))
UNION ALL
-- A minted key is a key like any other and binds the same way, its one field the one its minting rule
-- states: the node key's id binds the node id where the id is the node's own and the column where it
-- carries @field, and the voucher key's voucher field binds the voucher.
SELECT a.graph_name,
       a.coordinate AS type_name,
       a.directive_name,
       a.ordinal,
       0 AS position,
       mk.fields AS field_name,
       b.kind,
       tt.table_source_name,
       tt.table_schema,
       tt.table_name
  FROM graphitron_directive_application a
  JOIN graphitron_minted_key mk
    ON mk.graph_name = a.graph_name AND mk.type_name = a.coordinate AND mk.ordinal = a.ordinal
  JOIN graphitron_tabletype tt
    ON tt.graph_name = a.graph_name AND tt.type_name = a.coordinate AND tt.named_type_kind = 'OBJECT'
  JOIN graphitron_occurrence_binding b
    ON b.graph_name = a.graph_name AND b.coordinate = a.coordinate || '.' || mk.fields
   AND b.bound = tt.table_schema || '.' || tt.table_name
 WHERE a.graph_name = ?1 AND (a.directive_name = 'key' AND a.origin = 'MINTED'
   AND ((mk.role = 'NODE'
         AND (b.kind = 'COLUMN'
              OR (b.kind = 'NODE_ID'
                  AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                               WHERE n.graph_name = b.graph_name AND n.coordinate = b.coordinate
                                 AND n.bound = b.bound AND n.position = 0
                                 AND n.node_type_name = a.coordinate))))
        OR (mk.role = 'ACCEPT' AND b.kind = 'VOUCHER')))
