-- Ordering completion rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_completion.
-- The row key's columns a choice does not list on a table the occurrence binds, completing it so it
-- identifies a row there: the key #tableKey picks, the table's primary key, else the unique key none
-- of whose columns admits NULL with the fewest columns and then the first by name. A choice whose own-table columns list
-- the primary key or such a unique key in full is complete as written, a key read down a path counting
-- for nothing; a type's node key completes nothing. The columns follow the written keys in the row
-- key's order and the direction of the last written key, so a uniform order stays uniform. Read off
-- the keys, so a choice stating none on a table is completed by nothing there.
-- The primary key.
SELECT last.graph_name, last.coordinate, last.choice, last.bound, rk.position, last.direction,
       rk.source_name AS table_source_name, rk.table_schema, rk.table_name, rk.column_name
  FROM graphitron_occurrence_ordering_key last
  JOIN graphitron_occurrence_binding_table bt
    ON bt.graph_name = last.graph_name AND bt.coordinate = last.coordinate AND bt.bound = last.bound
  JOIN sql_primary_key pk
    ON pk.source_name = bt.table_source_name AND pk.table_schema = bt.table_schema
   AND pk.table_name = bt.table_name
  JOIN sql_constraint_column rk
    ON rk.source_name = pk.source_name AND rk.table_schema = pk.table_schema
   AND rk.table_name = pk.table_name AND rk.constraint_name = pk.constraint_name
 WHERE last.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key k
                    WHERE k.graph_name = last.graph_name AND k.coordinate = last.coordinate
                      AND k.choice = last.choice AND k.bound = last.bound AND k.position > last.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_column c
                    WHERE c.graph_name = last.graph_name AND c.coordinate = last.coordinate
                      AND c.choice = last.choice AND c.bound = last.bound
                      AND c.kind = 'COLUMN' AND c.column_name = rk.column_name
                      AND c.table_source_name = rk.source_name AND c.table_schema = rk.table_schema
                      AND c.table_name = rk.table_name)
   AND NOT EXISTS (SELECT 1 FROM sql_constraint ik
                    WHERE ik.source_name = bt.table_source_name AND ik.table_schema = bt.table_schema
                      AND ik.table_name = bt.table_name
                      AND ik.identifies_row
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column ic
                                       WHERE ic.source_name = ik.source_name AND ic.table_schema = ik.table_schema
                                         AND ic.table_name = ik.table_name AND ic.constraint_name = ik.constraint_name
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_column c
                                                          WHERE c.graph_name = last.graph_name
                                                            AND c.coordinate = last.coordinate
                                                            AND c.choice = last.choice
                                                            AND c.bound = last.bound
                                                            AND c.kind = 'COLUMN' AND c.column_name = ic.column_name
                                                            AND c.table_source_name = ic.source_name
                                                            AND c.table_schema = ic.table_schema
                                                            AND c.table_name = ic.table_name)))
UNION ALL
-- The narrowest unique key none of whose columns admits NULL, then the first by name, where the
-- table has no primary key.
SELECT last.graph_name, last.coordinate, last.choice, last.bound, rk.position, last.direction,
       rk.source_name, rk.table_schema, rk.table_name, rk.column_name
  FROM graphitron_occurrence_ordering_key last
  JOIN graphitron_occurrence_binding_table bt
    ON bt.graph_name = last.graph_name AND bt.coordinate = last.coordinate AND bt.bound = last.bound
  JOIN sql_constraint uk
    ON uk.source_name = bt.table_source_name AND uk.table_schema = bt.table_schema
   AND uk.table_name = bt.table_name AND uk.constraint_type = 'UNIQUE'
  JOIN sql_constraint_column rk
    ON rk.source_name = uk.source_name AND rk.table_schema = uk.table_schema
   AND rk.table_name = uk.table_name AND rk.constraint_name = uk.constraint_name
 WHERE last.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key k
                    WHERE k.graph_name = last.graph_name AND k.coordinate = last.coordinate
                      AND k.choice = last.choice AND k.bound = last.bound AND k.position > last.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_column c
                    WHERE c.graph_name = last.graph_name AND c.coordinate = last.coordinate
                      AND c.choice = last.choice AND c.bound = last.bound
                      AND c.kind = 'COLUMN' AND c.column_name = rk.column_name
                      AND c.table_source_name = rk.source_name AND c.table_schema = rk.table_schema
                      AND c.table_name = rk.table_name)
   AND NOT EXISTS (SELECT 1 FROM sql_constraint ik
                    WHERE ik.source_name = bt.table_source_name AND ik.table_schema = bt.table_schema
                      AND ik.table_name = bt.table_name
                      AND ik.identifies_row
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column ic
                                       WHERE ic.source_name = ik.source_name AND ic.table_schema = ik.table_schema
                                         AND ic.table_name = ik.table_name AND ic.constraint_name = ik.constraint_name
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_column c
                                                          WHERE c.graph_name = last.graph_name
                                                            AND c.coordinate = last.coordinate
                                                            AND c.choice = last.choice
                                                            AND c.bound = last.bound
                                                            AND c.kind = 'COLUMN' AND c.column_name = ic.column_name
                                                            AND c.table_source_name = ic.source_name
                                                            AND c.table_schema = ic.table_schema
                                                            AND c.table_name = ic.table_name)))
   -- No primary key, and no unique key none of whose columns admits NULL placed before it, by fewer
   -- columns, then by name.
   AND NOT EXISTS (SELECT 1 FROM sql_primary_key npk
                    WHERE npk.source_name = bt.table_source_name AND npk.table_schema = bt.table_schema
                      AND npk.table_name = bt.table_name)
   AND uk.identifies_row
   AND NOT EXISTS (SELECT 1 FROM sql_constraint bk
                    WHERE bk.source_name = uk.source_name AND bk.table_schema = uk.table_schema
                      AND bk.table_name = uk.table_name AND bk.constraint_type = 'UNIQUE'
                      AND bk.identifies_row AND bk.constraint_name <> uk.constraint_name
                      AND ((SELECT COUNT(*) FROM sql_constraint_column w
                             WHERE w.source_name = bk.source_name AND w.table_schema = bk.table_schema
                               AND w.table_name = bk.table_name AND w.constraint_name = bk.constraint_name)
                           < (SELECT COUNT(*) FROM sql_constraint_column w
                             WHERE w.source_name = uk.source_name AND w.table_schema = uk.table_schema
                               AND w.table_name = uk.table_name AND w.constraint_name = uk.constraint_name)
                        OR ((SELECT COUNT(*) FROM sql_constraint_column w
                              WHERE w.source_name = bk.source_name AND w.table_schema = bk.table_schema
                                AND w.table_name = bk.table_name AND w.constraint_name = bk.constraint_name)
                            = (SELECT COUNT(*) FROM sql_constraint_column w
                              WHERE w.source_name = uk.source_name AND w.table_schema = uk.table_schema
                                AND w.table_name = uk.table_name AND w.constraint_name = uk.constraint_name)
                            AND bk.constraint_name < uk.constraint_name)))
