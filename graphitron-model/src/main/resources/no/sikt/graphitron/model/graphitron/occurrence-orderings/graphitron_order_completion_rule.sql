-- Order completion rule: the rows the occurrence-orderings stage writes into graphitron_order_completion.
-- The row key's columns an order does not list, completing it so it identifies a row, decided once per
-- order and table it is read against (Alf, 2026-11-28): the table's primary key, else the first unique
-- key none of whose columns admits NULL, in the order the generated model enumerates them. An order
-- whose own-table columns list the primary key or such a unique key in full is complete as written, a
-- key read down a path counting for nothing; a type's node key completes nothing. The columns follow the
-- written keys in the row key's order and the direction of the last written key, so a uniform order
-- stays uniform. A plural routine write's order is read on its function's result, which has no key, so
-- it is completed by nothing. A read over several tables appends each participant's whole primary key
-- instead, which its reader takes from the catalog.
-- The primary key.
SELECT r.graph_name, r.order_kind, r.choice, r.read_source_name, r.read_schema, r.read_table, rk.position,
       last.direction, rk.column_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_order r
  JOIN sql_primary_key pk
    ON pk.source_name = r.read_source_name AND pk.table_schema = r.read_schema AND pk.table_name = r.read_table
  JOIN sql_constraint_column rk
    ON rk.source_name = pk.source_name AND rk.table_schema = pk.table_schema
   AND rk.table_name = pk.table_name AND rk.constraint_name = pk.constraint_name
  JOIN graphitron_order_sort_key last
    ON last.graph_name = r.graph_name AND last.order_kind = r.order_kind AND last.choice = r.choice
   AND last.read_source_name = r.read_source_name AND last.read_schema = r.read_schema
   AND last.read_table = r.read_table
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_order_sort_key k
                    WHERE k.graph_name = last.graph_name AND k.order_kind = last.order_kind AND k.choice = last.choice
                      AND k.read_source_name = last.read_source_name AND k.read_schema = last.read_schema
                      AND k.read_table = last.read_table AND k.position > last.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_order_sort_key_column c
                    WHERE c.graph_name = r.graph_name AND c.order_kind = r.order_kind AND c.choice = r.choice
                      AND c.read_source_name = r.read_source_name AND c.read_schema = r.read_schema
                      AND c.read_table = r.read_table AND c.kind = 'COLUMN' AND c.column_name = rk.column_name
                      AND c.table_source_name = rk.source_name AND c.table_schema = rk.table_schema
                      AND c.table_name = rk.table_name)
   AND NOT EXISTS (SELECT 1 FROM sql_constraint ik
                    WHERE ik.source_name = r.read_source_name AND ik.table_schema = r.read_schema
                      AND ik.table_name = r.read_table
                      AND ik.identifies_row
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column ic
                                       WHERE ic.source_name = ik.source_name AND ic.table_schema = ik.table_schema
                                         AND ic.table_name = ik.table_name AND ic.constraint_name = ik.constraint_name
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_order_sort_key_column c
                                                          WHERE c.graph_name = r.graph_name AND c.order_kind = r.order_kind
                                                            AND c.choice = r.choice AND c.read_source_name = r.read_source_name
                                                            AND c.read_schema = r.read_schema AND c.read_table = r.read_table
                                                            AND c.kind = 'COLUMN' AND c.column_name = ic.column_name
                                                            AND c.table_source_name = ic.source_name
                                                            AND c.table_schema = ic.table_schema
                                                            AND c.table_name = ic.table_name)))
UNION ALL
-- The first unique key none of whose columns admits NULL, where the table has no primary key.
SELECT r.graph_name, r.order_kind, r.choice, r.read_source_name, r.read_schema, r.read_table, rk.position,
       last.direction, rk.column_name, CAST(?2 AS TIMESTAMP)
  FROM graphitron_order r
  JOIN sql_constraint uk
    ON uk.source_name = r.read_source_name AND uk.table_schema = r.read_schema AND uk.table_name = r.read_table
   AND uk.constraint_type = 'UNIQUE' AND uk.key_position IS NOT NULL
  JOIN sql_constraint_column rk
    ON rk.source_name = uk.source_name AND rk.table_schema = uk.table_schema
   AND rk.table_name = uk.table_name AND rk.constraint_name = uk.constraint_name
  JOIN graphitron_order_sort_key last
    ON last.graph_name = r.graph_name AND last.order_kind = r.order_kind AND last.choice = r.choice
   AND last.read_source_name = r.read_source_name AND last.read_schema = r.read_schema
   AND last.read_table = r.read_table
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_order_sort_key k
                    WHERE k.graph_name = last.graph_name AND k.order_kind = last.order_kind AND k.choice = last.choice
                      AND k.read_source_name = last.read_source_name AND k.read_schema = last.read_schema
                      AND k.read_table = last.read_table AND k.position > last.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_order_sort_key_column c
                    WHERE c.graph_name = r.graph_name AND c.order_kind = r.order_kind AND c.choice = r.choice
                      AND c.read_source_name = r.read_source_name AND c.read_schema = r.read_schema
                      AND c.read_table = r.read_table AND c.kind = 'COLUMN' AND c.column_name = rk.column_name
                      AND c.table_source_name = rk.source_name AND c.table_schema = rk.table_schema
                      AND c.table_name = rk.table_name)
   AND NOT EXISTS (SELECT 1 FROM sql_constraint ik
                    WHERE ik.source_name = r.read_source_name AND ik.table_schema = r.read_schema
                      AND ik.table_name = r.read_table
                      AND ik.identifies_row
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column ic
                                       WHERE ic.source_name = ik.source_name AND ic.table_schema = ik.table_schema
                                         AND ic.table_name = ik.table_name AND ic.constraint_name = ik.constraint_name
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_order_sort_key_column c
                                                          WHERE c.graph_name = r.graph_name AND c.order_kind = r.order_kind
                                                            AND c.choice = r.choice AND c.read_source_name = r.read_source_name
                                                            AND c.read_schema = r.read_schema AND c.read_table = r.read_table
                                                            AND c.kind = 'COLUMN' AND c.column_name = ic.column_name
                                                            AND c.table_source_name = ic.source_name
                                                            AND c.table_schema = ic.table_schema
                                                            AND c.table_name = ic.table_name)))
   -- No primary key, and no better placed unique key none of whose columns admits NULL.
   AND NOT EXISTS (SELECT 1 FROM sql_primary_key npk
                    WHERE npk.source_name = r.read_source_name AND npk.table_schema = r.read_schema
                      AND npk.table_name = r.read_table)
   AND uk.identifies_row
   AND NOT EXISTS (SELECT 1 FROM sql_constraint bk
                    WHERE bk.source_name = uk.source_name AND bk.table_schema = uk.table_schema
                      AND bk.table_name = uk.table_name AND bk.constraint_type = 'UNIQUE'
                      AND bk.key_position < uk.key_position
                      AND bk.identifies_row)
