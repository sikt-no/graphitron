-- The fields the participants of an interface answer under one alias, not qualified by participant:
-- a participant's nesting field, an object with no table of its own read off the row it is spliced
-- into (its path reaching no table, or the participant's own over the empty path it rests on), and a
-- field the interface declares that is no column of the participant's own row, an object,
-- a table-bound type, or a column one step away.
-- A member's field is read with its type's kind, whether that type is table-bound, the table its join
-- path reaches and the participant's own table.
SELECT DISTINCT m.graph_name,
       m.container_name AS interface_type,
       f.field_name
  FROM graphitron_type_member m
  JOIN graphitron_tabletype pt ON pt.graph_name = m.graph_name AND pt.type_name = m.member_type_name
  JOIN graphitron_field f ON f.graph_name = m.graph_name AND f.type_name = m.member_type_name
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  LEFT JOIN graphitron_join_path jp ON jp.graph_name = f.graph_name AND jp.coordinate = f.coordinate AND jp.kind = 'JOIN'
 WHERE m.graph_name = ?1 AND m.container_kind = 'INTERFACE'
   AND ((t.kind = 'OBJECT'
         AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type nt WHERE nt.graph_name = f.graph_name AND nt.type_name = f.named_type)
         AND (jp.target_table IS NULL OR jp.target_table = pt.table_name))
    OR (EXISTS (SELECT 1 FROM graphitron_field df
                 WHERE df.graph_name = m.graph_name AND df.type_name = m.container_name AND df.field_name = f.field_name)
        AND (t.kind = 'OBJECT'
             OR EXISTS (SELECT 1 FROM graphitron_table_shaped_type nt WHERE nt.graph_name = f.graph_name AND nt.type_name = f.named_type)
             OR jp.target_table <> pt.table_name)))
