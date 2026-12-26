-- Shared table member rule: the rows the table-types stage writes into graphitron_shared_table_member.
-- An object member of a union or interface bound to a table another object member of it is bound to,
-- where the container writes no @discriminate, whose column would tell their rows apart and whose own
-- defects name a member without a value, and is not Node, whose members an id's type id tells apart;
-- an interface member is no row of a table. At the container's declaration written without extend.
SELECT m.graph_name, m.container_name, m.member_type_name,
       bt.table_source_name, bt.table_schema, bt.table_name,
       d.source_name, d.source_line, d.source_column
  FROM graphitron_type_member m
  JOIN graphitron_tabletype bt ON bt.graph_name = m.graph_name AND bt.type_name = m.member_type_name
  JOIN graphql_ast_type_declaration_entry d
    ON d.graph_name = m.graph_name AND d.name = m.container_name AND d.is_extension = FALSE
 WHERE m.graph_name = ?1 AND m.member_kind = 'OBJECT' AND m.container_name <> 'Node'
   AND EXISTS (SELECT 1 FROM graphitron_type_member o
                 JOIN graphitron_tabletype ot ON ot.graph_name = o.graph_name AND ot.type_name = o.member_type_name
                WHERE o.graph_name = m.graph_name AND o.container_name = m.container_name
                  AND o.member_kind = 'OBJECT' AND o.member_type_name <> m.member_type_name
                  AND ot.table_source_name = bt.table_source_name AND ot.table_schema = bt.table_schema
                  AND ot.table_name = bt.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application a
                    WHERE a.graph_name = m.graph_name AND a.coordinate = m.container_name
                      AND a.directive_name = 'discriminate')
