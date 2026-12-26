-- Discriminate column rule: the rows the table-types stage writes into graphitron_discriminate_column.
-- An interface or union writing @discriminate, bound to a table, and the one column of that table its
-- on: names, by the column's SQL name or, where no column carries that, its generated jOOQ name. A
-- name reaching no column, or two, states no row, which the discriminate defects name.
SELECT da.graph_name, da.coordinate AS type_name, tt.table_source_name, tt.table_schema, tt.table_name,
       sp.column_name
  FROM graphitron_ast_discriminate_entry d
  JOIN graphql_directive_application da
    ON da.graph_name = d.graph_name AND da.source_name = d.source_name
   AND da.source_line = d.source_line AND da.source_column = d.source_column
  JOIN graphitron_tabletype tt ON tt.graph_name = da.graph_name AND tt.type_name = da.coordinate
  JOIN sql_column_spelling sp
    ON sp.source_name = tt.table_source_name AND sp.table_schema = tt.table_schema
   AND sp.table_name = tt.table_name AND sp.spelling_upper = UPPER(d.on_column) AND sp.reach = 1
 WHERE d.graph_name = ?1
