-- Identifying write rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write, what a key matching no row reads as, for every update or
-- delete whose input covers a key, graphitron_occurrence_identifying_write_key's, read off the
-- columns, the RETURNING and the match staged before it.
-- A delete: with @mutation(failOnMissing: true) the call fails. Without it the key is answered with
-- what the input sent, which needs an input keyed by the primary key: no column filtered on beside it
-- but one a node id of the written table's own node encodes, a plain field binding such a column
-- beside the id among them, since a column bound twice agrees before anything is deleted so the key
-- sent is one key and the field narrows nothing, and every column of the written row's node key that
-- an id the write hands encodes, beyond the primary key, decoded from such a node id of the input, so
-- the answer is the id the client sent. A delete admitting neither has no row; the stage's defect says
-- why.
SELECT r.graph_name, r.coordinate, r.kind, r.on_miss
  FROM (SELECT w.graph_name, w.coordinate, w.kind,
               CASE WHEN m.fail_on_missing THEN 'FAIL'
                    WHEN k.constraint_type = 'PRIMARY KEY'
                         -- Every column filtered on is one a node id of the written row's own node
                         -- encodes, whatever plain field binds it beside the id: such a field agrees
                         -- with the id before anything is deleted, so it narrows nothing.
                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column f
                                          WHERE f.graph_name = w.graph_name AND f.coordinate = w.coordinate
                                            AND f.role = 'FILTER'
                                            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column e
                                                             WHERE e.graph_name = f.graph_name
                                                               AND e.coordinate = f.coordinate
                                                               AND e.column_name = f.column_name
                                                               AND e.position IS NOT NULL
                                                               AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried x
                                                                                WHERE x.graph_name = e.graph_name
                                                                                  AND x.coordinate = e.input_coordinate)))
                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_write_returning rt
                                          WHERE rt.graph_name = w.graph_name AND rt.coordinate = w.coordinate
                                            AND NOT EXISTS (SELECT 1 FROM sql_constraint_column pk
                                                             WHERE pk.source_name = k.source_name
                                                               AND pk.table_schema = k.table_schema
                                                               AND pk.table_name = k.table_name
                                                               AND pk.constraint_name = k.constraint_name
                                                               AND pk.column_name = rt.column_name)
                                            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column d
                                                             WHERE d.graph_name = rt.graph_name
                                                               AND d.coordinate = rt.coordinate
                                                               AND d.column_name = rt.column_name
                                                               AND d.role = 'FILTER' AND d.position IS NOT NULL
                                                               AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried x
                                                                                WHERE x.graph_name = d.graph_name
                                                                                  AND x.coordinate = d.input_coordinate)))
                    THEN 'ANSWER_INPUT_KEY' END AS on_miss
          FROM graphitron_occurrence_identifying_write_key w
          JOIN sql_constraint k
            ON k.source_name = w.table_source_name AND k.table_schema = w.table_schema
           AND k.table_name = w.table_name AND k.constraint_name = w.key_constraint
          JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
          JOIN graphitron_field fd ON fd.graph_name = o.graph_name AND fd.coordinate = o.element_coordinate
          JOIN graphitron_producer_write pw
            ON pw.graph_name = fd.graph_name AND pw.type_name = fd.type_name AND pw.field_name = fd.field_name
          JOIN graphitron_ast_mutation_entry m
            ON m.graph_name = pw.graph_name AND m.source_name = pw.source_name
           AND m.source_line = pw.source_line AND m.source_column = pw.source_column
         WHERE w.graph_name = ?1 AND w.kind = 'DELETE'
       ) r
 WHERE r.graph_name = ?1 AND r.on_miss IS NOT NULL
UNION ALL
-- An update: every one has a reading, by how many rows it answers and what its field returns. It
-- answers a list where its argument is a list or it is written multiRow, as authored, and at most one
-- row otherwise. One answering at most one answers null, a payload included, as if the field had found
-- nothing. One answering a list into a payload fails the call before anything is committed, counting
-- every input that missed. One answering a list of the table's type or of ids leaves the inputs that
-- missed out of its answer.
SELECT w.graph_name, w.coordinate, w.kind,
       CASE WHEN pw.matches = 'ONE'
                 AND NOT EXISTS (SELECT 1 FROM graphitron_argument a
                                  WHERE a.graph_name = pw.graph_name AND a.type_name = pw.type_name
                                    AND a.field_name = pw.field_name AND a.is_list)
            THEN 'ANSWER_NULL'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_producer_result r
                          WHERE r.graph_name = w.graph_name AND r.coordinate = w.coordinate AND r.shape = 'OBJECT')
            THEN 'FAIL_COUNTING_MISSES'
            ELSE 'LEAVE_OUT' END
  FROM graphitron_occurrence_identifying_write_key w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  -- multiRow as written, on the write's @mutation.
  JOIN graphitron_producer_write pw
    ON pw.graph_name = f.graph_name AND pw.type_name = f.type_name AND pw.field_name = f.field_name
 WHERE w.graph_name = ?1 AND w.kind = 'UPDATE'
