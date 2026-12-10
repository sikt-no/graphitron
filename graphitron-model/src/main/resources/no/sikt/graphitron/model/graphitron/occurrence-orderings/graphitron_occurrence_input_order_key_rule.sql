-- Input order key rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_input_order_key.
-- The keys a plural identifying mutation behind a routine returning a table keeps its input's order
-- by: each fields element of the @defaultOrder written on the field whose name reaches one column of
-- the routine's result, in the element's direction, else the application's, else ascending. The
-- result's own columns say which element of the input a row answers, so a name is read there and not
-- on the table the field reads. An element naming no column of the result states no key, its place
-- left a gap; a path, a method or a malformed element states none either, each refused at its own
-- place. An application writing a primary key or an index, which a function's result has neither
-- of, states none.
SELECT io.graph_name, io.coordinate, io.declared_by, fe.position,
       COALESCE(fe.direction, oe.direction, 'ASC') AS direction,
       sp.source_name AS table_source_name, sp.table_schema, sp.table_name, sp.column_name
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
  JOIN sql_column_spelling sp
    ON sp.source_name = ft.source_name AND sp.table_schema = ft.table_schema
   AND sp.table_name = ft.table_name AND sp.spelling_upper = UPPER(fe.name_ref) AND sp.reach = 1
 WHERE io.graph_name = ?1 AND io.declared_by = 'WRITE_SHAPE' AND oe.surface = 'FIELDS'
   AND fe.shape = 'COLUMN'
