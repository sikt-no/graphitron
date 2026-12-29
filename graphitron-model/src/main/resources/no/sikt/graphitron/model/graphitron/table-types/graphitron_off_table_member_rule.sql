-- Off-table member rule: the rows the table-types stage writes into graphitron_off_table_member.
-- An object member of an interface bound to a table, where the interface writes no @discriminate,
-- whose column would tell its rows apart, bound itself to a table other than the interface's: a row
-- of the interface is its table's, and no row of the member's table is one. An interface member is
-- no row of a table. At the interface's declaration written without extend.
SELECT m.graph_name, m.container_name, m.member_type_name,
       mt.table_source_name, mt.table_schema, mt.table_name,
       it.table_source_name AS container_source_name, it.table_schema AS container_schema,
       it.table_name AS container_table,
       d.source_name, d.source_line, d.source_column
  FROM graphitron_type_member m
  JOIN graphitron_tabletype it
    ON it.graph_name = m.graph_name AND it.type_name = m.container_name AND it.named_type_kind = 'INTERFACE'
  JOIN graphitron_tabletype mt ON mt.graph_name = m.graph_name AND mt.type_name = m.member_type_name
  JOIN graphql_ast_type_declaration_entry d
    ON d.graph_name = m.graph_name AND d.name = m.container_name AND d.is_extension = FALSE
 WHERE m.graph_name = ?1 AND m.member_kind = 'OBJECT'
   AND (mt.table_source_name <> it.table_source_name OR mt.table_schema <> it.table_schema
        OR mt.table_name <> it.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application a
                    WHERE a.graph_name = m.graph_name AND a.coordinate = m.container_name
                      AND a.directive_name = 'discriminate')
