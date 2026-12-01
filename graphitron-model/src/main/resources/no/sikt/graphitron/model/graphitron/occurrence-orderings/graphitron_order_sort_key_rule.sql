-- Sort key rule: the rows the occurrence-orderings stage writes into graphitron_order_sort_key.
-- The keys each order sorts by, in order, off the orders stored above: a primary key's columns or an
-- index's in their own order, each in the application's direction; and the elements written, each by
-- the shape the decode decided, a column or a column read through a path. What a key reads is its
-- subtype's: a COLUMN key whose name reaches no column has no subtype row and is refused. An element
-- of no legal shape, or naming a method, which is refused, states no key. A
-- plural routine write's order is read on the function's result, which has no primary key, so a
-- primaryKey: true there states no key and ORDER_PRIMARY_KEY_MISSING refuses it.
-- A primary key's columns, in its order.
SELECT r.graph_name, r.order_kind, r.choice, r.read_source_name, r.read_schema, r.read_table, cc.position, 'COLUMN' AS kind,
       COALESCE(r.direction, 'ASC') AS direction, CAST(NULL AS VARCHAR) AS collation,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_order r
  JOIN sql_primary_key pk
    ON pk.source_name = r.read_source_name AND pk.table_schema = r.read_schema
   AND pk.table_name = r.read_table
  JOIN sql_constraint_column cc
    ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
   AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
 WHERE r.graph_name = ?1 AND r.surface = 'PRIMARY_KEY'
UNION ALL
-- The order's index's columns, in its order.
SELECT r.graph_name, r.order_kind, r.choice, r.read_source_name, r.read_schema, r.read_table, ic.position, 'COLUMN',
       COALESCE(r.direction, 'ASC'), CAST(NULL AS VARCHAR), CAST(?2 AS TIMESTAMP)
  FROM graphitron_order r
  JOIN graphitron_order_index oi
    ON oi.graph_name = r.graph_name AND oi.order_kind = r.order_kind AND oi.choice = r.choice AND oi.read_source_name = r.read_source_name
   AND oi.read_schema = r.read_schema AND oi.read_table = r.read_table
  JOIN sql_index_column ic
    ON ic.source_name = oi.index_source_name AND ic.table_schema = oi.index_schema
   AND ic.table_name = oi.index_table AND ic.index_name = oi.index_name
 WHERE r.graph_name = ?1
UNION ALL
-- The elements written naming a column, each by the shape the decode decided, in its own direction
-- or the order's.
SELECT r.graph_name, r.order_kind, r.choice, r.read_source_name, r.read_schema, r.read_table, fe.position, fe.shape,
       COALESCE(fe.direction, r.direction, 'ASC'), fe.collate, CAST(?2 AS TIMESTAMP)
  FROM graphitron_order r
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name = r.application_directive AND ra.ordinal = r.application_ordinal
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
 WHERE r.graph_name = ?1 AND r.surface = 'FIELDS' AND fe.shape IN ('COLUMN', 'PATH')
