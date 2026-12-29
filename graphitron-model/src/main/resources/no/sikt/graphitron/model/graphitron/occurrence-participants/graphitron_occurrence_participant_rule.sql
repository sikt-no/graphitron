-- Participant rule: the rows the occurrence-participants stage writes into
-- graphitron_occurrence_participant.
-- Who an occurrence's rows may be: the participants of a polymorphic target, and how a row is told
-- apart as each. Read at the occurrence because a polymorphic parent is spelled by its participant,
-- so no child of the occurrence states them. Where the container discriminates, the column and each
-- member's value are graphitron_discriminated_participant's, stated once per container and member.
SELECT o.graph_name, o.coordinate, m.member_type_name AS participant_type,
       CASE WHEN dp.graph_name IS NULL THEN 'TABLE' ELSE 'DISCRIMINATOR' END AS recognized_by,
       mt.table_source_name, mt.table_schema, mt.table_name,
       dc.table_source_name AS base_source_name, dc.table_schema AS base_schema, dc.table_name AS base_name,
       dc.column_name AS discriminator_column,
       dp.discriminator_value,
       -- Where the participant's rows come among the occurrence's others that sort alike: by type name,
       -- compared here once by code point, so a read selects it as a number and no database's collation
       -- decides it. The window runs over the rows the filters below leave, so the ranks run unbroken.
       ROW_NUMBER() OVER (PARTITION BY o.graph_name, o.coordinate ORDER BY m.member_type_name) AS participant_rank
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type_member m ON m.graph_name = ft.graph_name AND m.container_name = ft.target_type_name
  -- A participant is table-bound; one that is not has no row, which the defects name.
  JOIN graphitron_tabletype mt ON mt.graph_name = m.graph_name AND mt.type_name = m.member_type_name
  LEFT JOIN graphitron_discriminated_participant dp
    ON dp.graph_name = m.graph_name AND dp.container_name = m.container_name
   AND dp.member_type_name = m.member_type_name
  LEFT JOIN graphitron_discriminate_column dc
    ON dc.graph_name = dp.graph_name AND dc.type_name = dp.container_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD'
   -- A container writing @discriminate tells its rows apart only by a member's value: a member it
   -- states none for is a defect at the application, and a row here would tell a row apart wrongly.
   AND (dp.graph_name IS NOT NULL
        OR NOT EXISTS (SELECT 1 FROM graphql_directive_application ca
                        WHERE ca.graph_name = m.graph_name AND ca.coordinate = m.container_name
                          AND ca.directive_name = 'discriminate'))
   -- A member of a table-bound interface writing no @discriminate, bound to another table, is none of
   -- the interface's rows: graphitron_off_table_member's, refused once at the interface's declaration,
   -- so no reader of the occurrence learns of it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_off_table_member ot
                    WHERE ot.graph_name = m.graph_name AND ot.container_name = m.container_name
                      AND ot.member_type_name = m.member_type_name)
