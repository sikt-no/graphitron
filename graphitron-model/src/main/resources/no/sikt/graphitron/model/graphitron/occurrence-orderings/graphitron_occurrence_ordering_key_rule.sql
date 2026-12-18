-- Ordering key rule: the rows the occurrence-orderings stage writes into graphitron_occurrence_ordering_key.
-- The keys each choice sorts by on each table the occurrence binds, one per participant, in order,
-- each in its written direction. #tableKey sorts by the table's row key, sql_row_key, ascending: the
-- primary key, else the first unique key none of whose columns admits NULL, since a unique key
-- admitting NULL lets its NULL rows tie. On a table with neither it sorts by every column whose type sorts, ascending, in the table's column order, so
-- no list is read in no order. A type PostgreSQL cannot sort, json or xml, as the catalog names the
-- column's SQL type, is left out; a table no column of which sorts has no key, which
-- LIST_ORDER_UNDETERMINED reports. A written application reading the primary key, primaryKey: true, reads its columns in the
-- application's direction; an index's columns, in its order and the application's direction; and the
-- elements written, each in its own direction or the application's, by the shape the decode decided, a
-- column or a column read through a path. What a key reads is its subtype's: a COLUMN key whose name
-- reaches no column has no subtype row. An element of no legal shape, or naming a method, states no
-- key.
-- #tableKey on a table with a row key: its columns, in its order.
SELECT c.graph_name, c.coordinate, c.choice, bt.bound, cc.position, 'COLUMN' AS kind, 'ASC' AS direction,
       CAST(NULL AS VARCHAR) AS collation
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_occurrence_binding_table bt ON bt.graph_name = c.graph_name AND bt.coordinate = c.coordinate
  JOIN sql_row_key rk
    ON rk.source_name = bt.table_source_name AND rk.table_schema = bt.table_schema
   AND rk.table_name = bt.table_name
  JOIN sql_constraint_column cc
    ON cc.source_name = rk.source_name AND cc.table_schema = rk.table_schema
   AND cc.table_name = rk.table_name AND cc.constraint_name = rk.constraint_name
 WHERE c.graph_name = ?1 AND c.kind = 'TABLE_KEY'
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = bt.graph_name AND dp.coordinate = bt.coordinate
                      AND dp.table_source_name = bt.table_source_name AND dp.table_schema = bt.table_schema
                      AND dp.table_name = bt.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
UNION ALL
-- #tableKey on a table with no row key: every column whose type sorts, numbered in column order.
SELECT c.graph_name, c.coordinate, c.choice, bt.bound,
       (SELECT COUNT(*) FROM sql_column x
         WHERE x.source_name = sc.source_name AND x.table_schema = sc.table_schema
           AND x.table_name = sc.table_name AND x.ordinal < sc.ordinal
           AND LOWER(x.sql_type) NOT IN ('json', 'xml')),
       'COLUMN', 'ASC', CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_occurrence_binding_table bt ON bt.graph_name = c.graph_name AND bt.coordinate = c.coordinate
  JOIN sql_column sc
    ON sc.source_name = bt.table_source_name AND sc.table_schema = bt.table_schema
   AND sc.table_name = bt.table_name AND LOWER(sc.sql_type) NOT IN ('json', 'xml')
 WHERE c.graph_name = ?1 AND c.kind = 'TABLE_KEY'
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = bt.graph_name AND dp.coordinate = bt.coordinate
                      AND dp.table_source_name = bt.table_source_name AND dp.table_schema = bt.table_schema
                      AND dp.table_name = bt.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
   AND NOT EXISTS (SELECT 1 FROM sql_row_key rk
                    WHERE rk.source_name = bt.table_source_name AND rk.table_schema = bt.table_schema
                      AND rk.table_name = bt.table_name)
UNION ALL
-- A written application reading the primary key: its columns, in its order and the application's
-- direction.
SELECT DISTINCT c.graph_name, c.coordinate, c.choice, bt.bound, cc.position, 'COLUMN',
       COALESCE(oe.direction, 'ASC'), CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_occurrence_binding_table bt ON bt.graph_name = c.graph_name AND bt.coordinate = c.coordinate
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = c.graph_name AND ra.coordinate = c.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  JOIN sql_primary_key pk
    ON pk.source_name = bt.table_source_name AND pk.table_schema = bt.table_schema
   AND pk.table_name = bt.table_name
  JOIN sql_constraint_column cc
    ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
   AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
 WHERE c.graph_name = ?1 AND c.kind <> 'TABLE_KEY' AND oe.surface = 'PRIMARY_KEY'
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = bt.graph_name AND dp.coordinate = bt.coordinate
                      AND dp.table_source_name = bt.table_source_name AND dp.table_schema = bt.table_schema
                      AND dp.table_name = bt.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
UNION ALL
-- The choice's index's columns, in its order.
SELECT x.graph_name, x.coordinate, x.choice, x.bound, ic.position, 'COLUMN', COALESCE(oe.direction, 'ASC'),
       CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_ordering_index x
  LEFT JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = x.graph_name AND ra.coordinate = x.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  LEFT JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  JOIN sql_index_column ic
    ON ic.source_name = x.index_source_name AND ic.table_schema = x.index_schema
   AND ic.table_name = x.index_table AND ic.index_name = x.index_name
 WHERE x.graph_name = ?1
UNION ALL
-- The elements written naming a column, each by the shape the decode decided, in its own direction
-- or the application's.
SELECT DISTINCT c.graph_name, c.coordinate, c.choice, bt.bound, fe.position, fe.shape,
       COALESCE(fe.direction, oe.direction, 'ASC'), fe.collate
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_occurrence_binding_table bt ON bt.graph_name = c.graph_name AND bt.coordinate = c.coordinate
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = c.graph_name AND ra.coordinate = c.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
 WHERE c.graph_name = ?1 AND c.kind <> 'TABLE_KEY' AND oe.surface = 'FIELDS' AND fe.shape IN ('COLUMN', 'PATH')
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = bt.graph_name AND dp.coordinate = bt.coordinate
                      AND dp.table_source_name = bt.table_source_name AND dp.table_schema = bt.table_schema
                      AND dp.table_name = bt.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
