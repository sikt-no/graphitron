-- Participant rule: the rows the occurrence-participants stage writes into
-- graphitron_occurrence_participant.
-- Who an occurrence's rows may be: the participants of a polymorphic target, and how a row is told
-- apart as each. Read at the occurrence because a polymorphic parent is spelled by its participant,
-- so no child of the occurrence states them.
SELECT o.graph_name, o.coordinate, m.member_type_name AS participant_type,
       CASE WHEN dc.container_name IS NULL THEN 'TABLE' ELSE 'DISCRIMINATOR' END AS recognized_by,
       mt.table_source_name, mt.table_schema, mt.table_name,
       dc.table_source_name AS base_source_name, dc.table_schema AS base_schema, dc.table_name AS base_name, dc.column_name AS discriminator_column,
       -- A value only where the container discriminates: a member of two containers writes one
       -- @discriminator, which means nothing under the one that does not.
       CASE WHEN dc.container_name IS NOT NULL THEN dv.discriminator_value END AS discriminator_value, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type_member m ON m.graph_name = ft.graph_name AND m.container_name = ft.target_type_name
  -- A participant is table-bound; one that is not has no row, which the defects name.
  JOIN graphitron_tabletype mt ON mt.graph_name = m.graph_name AND mt.type_name = m.member_type_name
  -- The container's @discriminate, its table and the column it names there, by the column's SQL
  -- name or its jOOQ name; the column is null where the name resolves to none.
  LEFT JOIN (
    SELECT d.graph_name, da.coordinate AS container_name, tt.table_source_name, tt.table_schema,
           tt.table_name, c.column_name, c.binding_type
      FROM graphitron_ast_discriminate_entry d
      JOIN graphql_directive_application da
        ON da.graph_name = d.graph_name AND da.source_name = d.source_name
       AND da.source_line = d.source_line AND da.source_column = d.source_column
      LEFT JOIN graphitron_tabletype tt ON tt.graph_name = da.graph_name AND tt.type_name = da.coordinate
      LEFT JOIN sql_column c
        ON c.source_name = tt.table_source_name AND c.table_schema = tt.table_schema
       AND c.table_name = tt.table_name
       AND (c.column_name_upper = UPPER(d.on_column) OR c.jooq_name_upper = UPPER(d.on_column))
  ) dc ON dc.graph_name = m.graph_name AND dc.container_name = m.container_name
  -- The participant's @discriminator value.
  LEFT JOIN (
    SELECT va.graph_name, va.coordinate AS type_name, v.discriminator_value
      FROM graphitron_ast_discriminator_entry v
      JOIN graphql_directive_application va
        ON va.graph_name = v.graph_name AND va.source_name = v.source_name
       AND va.source_line = v.source_line AND va.source_column = v.source_column
  ) dv ON dv.graph_name = m.graph_name AND dv.type_name = m.member_type_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD'
   -- A container whose @discriminate names no column, a participant with no value, a value two
   -- participants share and a value outside an enum column's literals state no participant: each is
   -- a defect at the application, and a row here would tell a row apart wrongly.
   AND (dc.container_name IS NULL
        OR (dc.column_name IS NOT NULL AND dv.discriminator_value IS NOT NULL
            AND NOT EXISTS (
              SELECT 1 FROM graphitron_type_member m2
                JOIN graphql_directive_application va2
                  ON va2.graph_name = m2.graph_name AND va2.coordinate = m2.member_type_name
                 AND va2.directive_name = 'discriminator'
                JOIN graphitron_ast_discriminator_entry v2
                  ON v2.graph_name = va2.graph_name AND v2.source_name = va2.source_name
                 AND v2.source_line = va2.source_line AND v2.source_column = va2.source_column
               WHERE m2.graph_name = m.graph_name AND m2.container_name = m.container_name
                 AND m2.member_type_name <> m.member_type_name
                 AND v2.discriminator_value = dv.discriminator_value)
            AND (NOT EXISTS (SELECT 1 FROM sql_enum_binding eb
                              WHERE eb.source_name = dc.table_source_name AND eb.class_fqn = dc.binding_type)
                 OR EXISTS (SELECT 1 FROM sql_enum_binding_literal el
                             WHERE el.source_name = dc.table_source_name AND el.class_fqn = dc.binding_type
                               AND el.literal = dv.discriminator_value))))
