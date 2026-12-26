-- The table-types stage's parts: a union or interface whose members share a table nothing tells
-- apart, graphitron_shared_table_member's rows, refused at its declaration. A row of a table is told
-- apart as one member by the table it is a row of, or by the value of a column @discriminate names;
-- members sharing a table and no such column are rows of one record class, which no read, decode or
-- dispatch can assign to one of them. A part per member on a shared table, naming the table and the
-- member, in schema, table and member order.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column,
       DENSE_RANK() OVER (PARTITION BY s.graph_name, s.container_name
                          ORDER BY s.table_schema, s.table_name, s.table_source_name, s.member_type_name) - 1
         AS position,
       'PARTICIPANTS_SHARE_A_TABLE' AS code, 'table-types' AS stage,
       s.table_schema || '.' || s.table_name || ' ' || s.member_type_name AS detail
  FROM graphitron_shared_table_member s
 WHERE s.graph_name = ?1
