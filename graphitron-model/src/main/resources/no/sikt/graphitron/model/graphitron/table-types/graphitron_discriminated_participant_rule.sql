-- Discriminated participant rule: the rows the table-types stage writes into
-- graphitron_discriminated_participant.
-- Each member of a container whose @discriminate names a column, with the value its @discriminator
-- says that column holds for its rows. A member with no value, a value a sibling shares and a value
-- outside an enum column's literals tell no row apart: each is a defect at the application, and a row
-- here would tell a row apart wrongly.
SELECT m.graph_name, m.container_name, m.member_type_name, v.discriminator_value
  FROM graphitron_discriminate_column dc
  JOIN graphitron_type_member m ON m.graph_name = dc.graph_name AND m.container_name = dc.type_name
  JOIN graphql_directive_application va
    ON va.graph_name = m.graph_name AND va.coordinate = m.member_type_name AND va.directive_name = 'discriminator'
  JOIN graphitron_ast_discriminator_entry v
    ON v.graph_name = va.graph_name AND v.source_name = va.source_name
   AND v.source_line = va.source_line AND v.source_column = va.source_column
  JOIN sql_column c
    ON c.source_name = dc.table_source_name AND c.table_schema = dc.table_schema
   AND c.table_name = dc.table_name AND c.column_name = dc.column_name
 WHERE dc.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_member m2
                     JOIN graphql_directive_application va2
                       ON va2.graph_name = m2.graph_name AND va2.coordinate = m2.member_type_name
                      AND va2.directive_name = 'discriminator'
                     JOIN graphitron_ast_discriminator_entry v2
                       ON v2.graph_name = va2.graph_name AND v2.source_name = va2.source_name
                      AND v2.source_line = va2.source_line AND v2.source_column = va2.source_column
                    WHERE m2.graph_name = m.graph_name AND m2.container_name = m.container_name
                      AND m2.member_type_name <> m.member_type_name
                      AND v2.discriminator_value = v.discriminator_value)
   AND (NOT EXISTS (SELECT 1 FROM sql_enum_binding eb
                     WHERE eb.source_name = c.source_name AND eb.class_fqn = c.binding_type)
        OR EXISTS (SELECT 1 FROM sql_enum_binding_literal el
                    WHERE el.source_name = c.source_name AND el.class_fqn = c.binding_type
                      AND el.literal = v.discriminator_value))
