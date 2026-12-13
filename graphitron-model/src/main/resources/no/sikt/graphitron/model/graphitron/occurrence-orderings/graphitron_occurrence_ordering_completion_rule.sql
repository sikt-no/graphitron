-- Ordering completion rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_completion.
-- The row key's columns a choice does not list on a table the occurrence binds, completing it so it
-- identifies a row there: the table's row key, sql_row_key, the key #tableKey picks. A choice whose
-- own-table columns list the primary key or a unique key none of whose columns admits NULL in full is
-- complete as written, a key read down a path counting for nothing; a type's node key completes
-- nothing. The columns follow the written keys in the row
-- key's order and the direction of the last written key, so a uniform order stays uniform. Read off
-- the keys, so a choice stating none on a table is completed by nothing there.
SELECT last.graph_name, last.coordinate, last.choice, last.bound, rk.position, last.direction,
       rk.source_name AS table_source_name, rk.table_schema, rk.table_name, rk.column_name
  FROM graphitron_occurrence_ordering_key last
  JOIN graphitron_occurrence_binding_table bt
    ON bt.graph_name = last.graph_name AND bt.coordinate = last.coordinate AND bt.bound = last.bound
  JOIN sql_row_key rkey
    ON rkey.source_name = bt.table_source_name AND rkey.table_schema = bt.table_schema
   AND rkey.table_name = bt.table_name
  JOIN sql_constraint_column rk
    ON rk.source_name = rkey.source_name AND rk.table_schema = rkey.table_schema
   AND rk.table_name = rkey.table_name AND rk.constraint_name = rkey.constraint_name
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
