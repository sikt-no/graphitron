-- Write order defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect.
-- What the default order written on a plural routine write cannot state, read off the write's own: the
-- @defaultOrder written on the field and the keys graphitron_occurrence_input_order_key states on the
-- routine's result. Each arm reports where its read twin in the ordering defect rule would; and a
-- @defaultOrder on a mutation that is no such write, which states no order at all.
-- A plural routine write's @defaultOrder writing a primary key or an index: the order is read on the
-- routine's result, a function's, which has neither. The detail names the result, or the index.
SELECT DISTINCT io.graph_name, da.source_name, da.source_line, da.source_column,
       CASE oe.surface WHEN 'PRIMARY_KEY' THEN 'ORDER_PRIMARY_KEY_MISSING' ELSE 'ELEMENT_UNRESOLVED' END AS code,
       CASE oe.surface WHEN 'PRIMARY_KEY' THEN ft.table_schema || '.' || ft.table_name ELSE oe.index_ref END
         AS detail,
       'occurrence-orderings' AS stage
  FROM graphitron_occurrence_input_order io
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
  JOIN sql_table ft
    ON ft.source_name = pr.routine_source_name AND ft.table_schema = pr.table_schema
   AND ft.table_name = pr.routine_name AND ft.table_type = 'FUNCTION'
  JOIN graphitron_occurrence o ON o.graph_name = io.graph_name AND o.coordinate = io.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'defaultOrder'
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
   AND oe.source_line = da.source_line AND oe.source_column = da.source_column
 WHERE io.graph_name = ?1 AND io.declared_by = 'WRITE_SHAPE' AND oe.surface IN ('PRIMARY_KEY', 'INDEX')
UNION ALL
-- A fields element of a plural routine write's @defaultOrder naming no column of the routine's result:
-- its place is a gap among the write's keys.
SELECT DISTINCT io.graph_name, fe.source_name, fe.source_line, fe.source_column, 'COLUMN_UNRESOLVED',
       fe.name_ref, 'occurrence-orderings'
  FROM graphitron_occurrence_input_order io
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
  JOIN sql_table ft
    ON ft.source_name = pr.routine_source_name AND ft.table_schema = pr.table_schema
   AND ft.table_name = pr.routine_name AND ft.table_type = 'FUNCTION'
  JOIN graphitron_occurrence o ON o.graph_name = io.graph_name AND o.coordinate = io.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'defaultOrder'
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
   AND oe.source_line = da.source_line AND oe.source_column = da.source_column
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = oe.graph_name AND fe.source_name = oe.source_name
   AND fe.application_line = oe.source_line AND fe.application_column = oe.source_column
 WHERE io.graph_name = ?1 AND io.declared_by = 'WRITE_SHAPE' AND oe.surface = 'FIELDS' AND fe.shape = 'COLUMN'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_input_order_key k
                    WHERE k.graph_name = io.graph_name AND k.coordinate = io.coordinate
                      AND k.position = fe.position)
UNION ALL
-- A @defaultOrder on a field of the mutation type that is no plural identifying write behind a routine
-- returning a table, at the application: a DML write, a single-row or non-table routine write, or any
-- other mutation field. A mutation answers in its input's order or in the order it hands its rows
-- back, and the one order it lets a schema state is the one a routine's table result keeps.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column, 'DEFAULT_ORDER_ON_MUTATION',
       CAST(NULL AS VARCHAR), 'occurrence-orderings'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
 WHERE da.graph_name = ?1 AND da.directive_name = 'defaultOrder'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence o
                     JOIN graphitron_occurrence_input_order io
                       ON io.graph_name = o.graph_name AND io.coordinate = o.coordinate
                      AND io.declared_by = 'WRITE_SHAPE'
                     JOIN graphitron_occurrence_producer_routine pr
                       ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
                     JOIN sql_table ft
                       ON ft.source_name = pr.routine_source_name AND ft.table_schema = pr.table_schema
                      AND ft.table_name = pr.routine_name AND ft.table_type = 'FUNCTION'
                    WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate)
