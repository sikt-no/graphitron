-- Ordering key column rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_key_column.
-- #tableKey on a table with an identifying key: the column at the key's position in the one it picks,
-- the primary key, else the unique key none of whose columns admits NULL with the fewest columns and
-- then the first by name.
SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position, k.kind,
       cc.source_name AS table_source_name, cc.table_schema, cc.table_name, cc.column_name
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_occurrence_ordering_choice c
    ON c.graph_name = k.graph_name AND c.coordinate = k.coordinate AND c.choice = k.choice
  JOIN graphitron_occurrence_binding_table bt
    ON bt.graph_name = k.graph_name AND bt.coordinate = k.coordinate AND bt.bound = k.bound
  JOIN sql_constraint tk
    ON tk.source_name = bt.table_source_name AND tk.table_schema = bt.table_schema
   AND tk.table_name = bt.table_name AND tk.constraint_type IN ('PRIMARY KEY', 'UNIQUE') AND tk.identifies_row
  JOIN sql_constraint_column cc
    ON cc.source_name = tk.source_name AND cc.table_schema = tk.table_schema
   AND cc.table_name = tk.table_name AND cc.constraint_name = tk.constraint_name
   AND cc.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN' AND c.kind = 'TABLE_KEY'
   -- No identifying key placed before it: the primary key before any unique key, then the one with
   -- fewer columns, then the first by name.
   AND NOT EXISTS (SELECT 1 FROM sql_constraint bk
                    WHERE bk.source_name = tk.source_name AND bk.table_schema = tk.table_schema
                      AND bk.table_name = tk.table_name AND bk.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
                      AND bk.identifies_row AND bk.constraint_name <> tk.constraint_name
                      AND ((bk.constraint_type = 'PRIMARY KEY' AND tk.constraint_type <> 'PRIMARY KEY')
                        OR (bk.constraint_type = tk.constraint_type
                            AND ((SELECT COUNT(*) FROM sql_constraint_column w
                                   WHERE w.source_name = bk.source_name AND w.table_schema = bk.table_schema
                                     AND w.table_name = bk.table_name AND w.constraint_name = bk.constraint_name)
                                 < (SELECT COUNT(*) FROM sql_constraint_column w
                                   WHERE w.source_name = tk.source_name AND w.table_schema = tk.table_schema
                                     AND w.table_name = tk.table_name AND w.constraint_name = tk.constraint_name)
                              OR ((SELECT COUNT(*) FROM sql_constraint_column w
                                   WHERE w.source_name = bk.source_name AND w.table_schema = bk.table_schema
                                     AND w.table_name = bk.table_name AND w.constraint_name = bk.constraint_name)
                                  = (SELECT COUNT(*) FROM sql_constraint_column w
                                   WHERE w.source_name = tk.source_name AND w.table_schema = tk.table_schema
                                     AND w.table_name = tk.table_name AND w.constraint_name = tk.constraint_name)
                                  AND bk.constraint_name < tk.constraint_name)))))
UNION ALL
-- The bound table's primary key column at the key's position, for an application written
-- primaryKey: true.
SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position, k.kind,
       cc.source_name AS table_source_name, cc.table_schema, cc.table_name, cc.column_name
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_occurrence_ordering_choice c
    ON c.graph_name = k.graph_name AND c.coordinate = k.coordinate AND c.choice = k.choice
  JOIN graphitron_occurrence_binding_table bt
    ON bt.graph_name = k.graph_name AND bt.coordinate = k.coordinate AND bt.bound = k.bound
  LEFT JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice AND ra.ordinal = 0
   AND ra.directive_name IN ('defaultOrder', 'order')
  LEFT JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  JOIN sql_primary_key pk
    ON pk.source_name = bt.table_source_name AND pk.table_schema = bt.table_schema
   AND pk.table_name = bt.table_name
  JOIN sql_constraint_column cc
    ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
   AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
   AND cc.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN' AND c.kind <> 'TABLE_KEY' AND oe.surface = 'PRIMARY_KEY'
UNION ALL
-- #tableKey on a table with no identifying key: the sortable column whose place among the table's
-- sortable columns, in column order, is the key's position.
SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position, k.kind,
       sc.source_name, sc.table_schema, sc.table_name, sc.column_name
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_occurrence_ordering_choice c
    ON c.graph_name = k.graph_name AND c.coordinate = k.coordinate AND c.choice = k.choice
  JOIN graphitron_occurrence_binding_table bt
    ON bt.graph_name = k.graph_name AND bt.coordinate = k.coordinate AND bt.bound = k.bound
  JOIN sql_column sc
    ON sc.source_name = bt.table_source_name AND sc.table_schema = bt.table_schema
   AND sc.table_name = bt.table_name AND LOWER(sc.sql_type) NOT IN ('json', 'xml')
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN' AND c.kind = 'TABLE_KEY'
   AND NOT EXISTS (SELECT 1 FROM sql_constraint ik
                    WHERE ik.source_name = bt.table_source_name AND ik.table_schema = bt.table_schema
                      AND ik.table_name = bt.table_name AND ik.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
                      AND ik.identifies_row)
   AND k.position = (SELECT COUNT(*) FROM sql_column x
                      WHERE x.source_name = sc.source_name AND x.table_schema = sc.table_schema
                        AND x.table_name = sc.table_name AND x.ordinal < sc.ordinal
                        AND LOWER(x.sql_type) NOT IN ('json', 'xml'))
UNION ALL
-- The choice's index's column at the key's position.
SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position, k.kind,
       ic.source_name, ic.table_schema, ic.table_name, ic.column_name
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_occurrence_ordering_index x
    ON x.graph_name = k.graph_name AND x.coordinate = k.coordinate AND x.choice = k.choice
   AND x.bound = k.bound
  JOIN sql_index_column ic
    ON ic.source_name = x.index_source_name AND ic.table_schema = x.index_schema
   AND ic.table_name = x.index_table AND ic.index_name = x.index_name AND ic.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN'
UNION ALL
-- A written element's name, at the one column its spelling reaches on the bound table.
SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position, k.kind,
       sp.source_name, sp.table_schema, sp.table_name, sp.column_name
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_occurrence_binding_table bt
    ON bt.graph_name = k.graph_name AND bt.coordinate = k.coordinate AND bt.bound = k.bound
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice AND ra.ordinal = 0
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
  JOIN sql_column_spelling sp
    ON sp.source_name = bt.table_source_name AND sp.table_schema = bt.table_schema
   AND sp.table_name = bt.table_name AND sp.spelling_upper = UPPER(fe.name_ref) AND sp.reach = 1
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN'
UNION ALL
-- A path key's column, its name spelled as a column of the table its whole path lands on.
SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position, k.kind,
       sp.source_name, sp.table_schema, sp.table_name, sp.column_name
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_occurrence_ordering_key_landing l
    ON l.graph_name = k.graph_name AND l.coordinate = k.coordinate AND l.choice = k.choice
   AND l.bound = k.bound AND l.position = k.position AND l.kind = k.kind
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice AND ra.ordinal = 0
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
  JOIN sql_column_spelling sp
    ON sp.source_name = l.to_source_name AND sp.table_schema = l.to_schema AND sp.table_name = l.to_table
   AND sp.spelling_upper = UPPER(fe.name_ref) AND sp.reach = 1
 WHERE k.graph_name = ?1
