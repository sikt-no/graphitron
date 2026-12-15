-- Identifying write rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write, off graphitron_occurrence_identifying_write_column just
-- staged. The key a delete's input covers, the one whose columns are its KEY columns, first in the
-- order the column rule chose it by; and what a key matching no row reads as. With
-- @mutation(failOnMissing: true) the call fails. Without it the key is answered with what the input
-- sent, which needs an input keyed by exactly the primary key: every primary key column bound once,
-- no column filtered on beside it, and every column of the written row's node key that an id the
-- write hands encodes, beyond the primary key, decoded from a node id the input carries and dropped
-- from the filter, so the answer is the id the client sent. A write admitting neither has no row; the
-- stage's defect says why.
SELECT r.graph_name, r.coordinate, r.key_constraint, r.on_miss, r.table_source_name, r.table_schema,
       r.table_name
  FROM (SELECT w.graph_name, w.coordinate, k.constraint_name AS key_constraint,
               CASE WHEN m.fail_on_missing THEN 'FAIL'
                    WHEN k.constraint_type = 'PRIMARY KEY'
                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column f
                                          WHERE f.graph_name = w.graph_name AND f.coordinate = w.coordinate
                                            AND f.role = 'FILTER')
                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column a
                                           JOIN graphitron_occurrence_identifying_write_column b
                                             ON b.graph_name = a.graph_name AND b.coordinate = a.coordinate
                                            AND b.column_name = a.column_name AND b.role = 'KEY'
                                            AND b.input_coordinate <> a.input_coordinate
                                          WHERE a.graph_name = w.graph_name AND a.coordinate = w.coordinate
                                            AND a.role = 'KEY')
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
                                                               AND d.role = 'DROPPED'))
                    THEN 'ANSWER_INPUT_KEY' END AS on_miss,
               w.table_source_name, w.table_schema, w.table_name
          FROM graphitron_occurrence_producer_write w
          JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
          JOIN graphitron_field fd ON fd.graph_name = o.graph_name AND fd.coordinate = o.element_coordinate
          JOIN graphitron_producer_write pw
            ON pw.graph_name = fd.graph_name AND pw.type_name = fd.type_name AND pw.field_name = fd.field_name
          JOIN graphitron_ast_mutation_entry m
            ON m.graph_name = pw.graph_name AND m.source_name = pw.source_name
           AND m.source_line = pw.source_line AND m.source_column = pw.source_column
          JOIN sql_constraint k
            ON k.source_name = w.table_source_name AND k.table_schema = w.table_schema
           AND k.table_name = w.table_name AND k.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
         WHERE w.graph_name = ?1 AND w.kind = 'DELETE'
           -- The key whose every column is a KEY column, and no key before it is: the column rule's.
           AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                        WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate AND c.role = 'KEY')
           AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                            WHERE kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                              AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
                              AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                                               WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate
                                                 AND c.column_name = kc.column_name AND c.role = 'KEY'))
           AND NOT EXISTS (SELECT 1 FROM sql_constraint k2
                            WHERE k2.source_name = k.source_name AND k2.table_schema = k.table_schema
                              AND k2.table_name = k.table_name AND k2.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
                              AND (k2.constraint_type = 'PRIMARY KEY' AND k.constraint_type <> 'PRIMARY KEY'
                                   OR k2.constraint_type = k.constraint_type AND k2.key_position < k.key_position)
                              AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc2
                                               WHERE kc2.source_name = k2.source_name
                                                 AND kc2.table_schema = k2.table_schema
                                                 AND kc2.table_name = k2.table_name
                                                 AND kc2.constraint_name = k2.constraint_name
                                                 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                                                                  WHERE c.graph_name = w.graph_name
                                                                    AND c.coordinate = w.coordinate
                                                                    AND c.column_name = kc2.column_name
                                                                    AND c.role = 'KEY')))
       ) r
 WHERE r.graph_name = ?1 AND r.on_miss IS NOT NULL
