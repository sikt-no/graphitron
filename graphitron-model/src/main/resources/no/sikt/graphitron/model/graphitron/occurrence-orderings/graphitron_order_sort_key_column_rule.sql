-- Sort key column rule: the rows the occurrence-orderings stage writes into graphitron_order_sort_key_column.
-- A primary key's column at the key's position.
SELECT k.graph_name, k.order_kind, k.choice, k.read_source_name, k.read_schema, k.read_table, k.position, k.kind, cc.source_name AS table_source_name,
       cc.table_schema, cc.table_name, cc.column_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_order_sort_key k
  JOIN graphitron_order r
    ON r.graph_name = k.graph_name AND r.order_kind = k.order_kind AND r.choice = k.choice AND r.read_source_name = k.read_source_name
   AND r.read_schema = k.read_schema AND r.read_table = k.read_table
  JOIN sql_primary_key pk
    ON pk.source_name = r.read_source_name AND pk.table_schema = r.read_schema
   AND pk.table_name = r.read_table
  JOIN sql_constraint_column cc
    ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
   AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
   AND cc.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN' AND r.surface = 'PRIMARY_KEY'
UNION ALL
-- The order's index's column at the key's position.
SELECT k.graph_name, k.order_kind, k.choice, k.read_source_name, k.read_schema, k.read_table, k.position, k.kind, ic.source_name, ic.table_schema,
       ic.table_name, ic.column_name, CAST(?2 AS TIMESTAMP)
  FROM graphitron_order_sort_key k
  JOIN graphitron_order_index oi
    ON oi.graph_name = k.graph_name AND oi.order_kind = k.order_kind AND oi.choice = k.choice AND oi.read_source_name = k.read_source_name
   AND oi.read_schema = k.read_schema AND oi.read_table = k.read_table
  JOIN sql_index_column ic
    ON ic.source_name = oi.index_source_name AND ic.table_schema = oi.index_schema
   AND ic.table_name = oi.index_table AND ic.index_name = oi.index_name AND ic.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN'
UNION ALL
-- A written element's name, at the one column its spelling reaches on the table the order reads: the
-- table the field reads, or a plural routine write's function table, whose result's own columns state
-- the order it keeps, a column of the table the field reads being unable to say which element of the
-- input a row answers.
SELECT k.graph_name, k.order_kind, k.choice, k.read_source_name, k.read_schema, k.read_table, k.position, k.kind, sp.source_name, sp.table_schema,
       sp.table_name, sp.column_name, CAST(?2 AS TIMESTAMP)
  FROM graphitron_order_sort_key k
  JOIN graphitron_order r
    ON r.graph_name = k.graph_name AND r.order_kind = k.order_kind AND r.choice = k.choice AND r.read_source_name = k.read_source_name
   AND r.read_schema = k.read_schema AND r.read_table = k.read_table
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name = r.application_directive AND ra.ordinal = r.application_ordinal
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
  JOIN sql_column_spelling sp
    ON sp.source_name = r.read_source_name AND sp.table_schema = r.read_schema
   AND sp.table_name = r.read_table AND sp.spelling_upper = UPPER(fe.name_ref) AND sp.reach = 1
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN' AND r.surface = 'FIELDS'
UNION ALL
-- A path key's column, its name spelled as a column of the table its whole path lands on.
SELECT k.graph_name, k.order_kind, k.choice, k.read_source_name, k.read_schema, k.read_table, k.position, k.kind, sp.source_name, sp.table_schema,
       sp.table_name, sp.column_name, CAST(?2 AS TIMESTAMP)
  FROM graphitron_order_sort_key k
  JOIN graphitron_order_sort_key_landing l
    ON l.graph_name = k.graph_name AND l.order_kind = k.order_kind AND l.choice = k.choice AND l.read_source_name = k.read_source_name
   AND l.read_schema = k.read_schema AND l.read_table = k.read_table AND l.position = k.position AND l.kind = k.kind
  JOIN graphitron_order r
    ON r.graph_name = k.graph_name AND r.order_kind = k.order_kind AND r.choice = k.choice AND r.read_source_name = k.read_source_name
   AND r.read_schema = k.read_schema AND r.read_table = k.read_table
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name = r.application_directive AND ra.ordinal = r.application_ordinal
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
  JOIN sql_column_spelling sp
    ON sp.source_name = l.to_source_name AND sp.table_schema = l.to_schema AND sp.table_name = l.to_table
   AND sp.spelling_upper = UPPER(fe.name_ref) AND sp.reach = 1
 WHERE k.graph_name = ?1
