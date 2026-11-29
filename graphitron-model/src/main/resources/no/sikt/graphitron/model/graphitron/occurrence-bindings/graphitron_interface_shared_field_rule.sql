-- The fields the participants of an interface answer under one alias, not qualified by participant:
-- a participant's nesting field, an object with no table of its own read off the row it is spliced
-- into (its path reaching no table, or the participant's own over the empty path it rests on), and a
-- field the interface declares that is no column of the participant's own row, an object,
-- a table-bound type, or a column one step away.
WITH member_field (graph_name, interface_type, field_name, kind, table_bound, reaches, base) AS (
  SELECT m.graph_name, m.container_name, f.field_name, t.kind,
         EXISTS (SELECT 1 FROM graphitron_tabletype nt WHERE nt.graph_name = f.graph_name AND nt.type_name = f.named_type),
         jp.target_table, pt.table_name
    FROM graphitron_type_member m
    JOIN graphitron_tabletype pt ON pt.graph_name = m.graph_name AND pt.type_name = m.member_type_name
    JOIN graphitron_field f ON f.graph_name = m.graph_name AND f.type_name = m.member_type_name
    JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
    LEFT JOIN graphitron_join_path jp ON jp.graph_name = f.graph_name AND jp.coordinate = f.coordinate AND jp.kind = 'JOIN'
   WHERE m.container_kind = 'INTERFACE'
)
SELECT DISTINCT mf.graph_name,
       mf.interface_type,
       mf.field_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM member_field mf
 WHERE mf.graph_name = ?1 AND ((mf.kind = 'OBJECT' AND NOT mf.table_bound AND (mf.reaches IS NULL OR mf.reaches = mf.base))
    OR (EXISTS (SELECT 1 FROM graphitron_field df
                 WHERE df.graph_name = mf.graph_name AND df.type_name = mf.interface_type AND df.field_name = mf.field_name)
        AND (mf.kind = 'OBJECT' OR mf.table_bound OR mf.reaches <> mf.base)))
