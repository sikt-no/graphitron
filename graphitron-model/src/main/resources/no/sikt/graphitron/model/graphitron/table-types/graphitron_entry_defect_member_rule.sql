-- The members a @discriminate's per-member defects name, at the @discriminate: a member carrying
-- no @table, and a member carrying one and no @discriminator, whether or not its @table resolves. Written before the stage raises the
-- defect at the @discriminate from them.
-- A member of a container writing @discriminate that carries no @table, so it cannot be a row of the
-- shared table nor of one joined to it, or that carries one and no @discriminator, so no value
-- tells its rows apart: at the @discriminate, naming the member.
SELECT DISTINCT d.graph_name,
       d.source_name,
       d.source_line,
       d.source_column,
       CASE WHEN tt.type_name IS NOT NULL THEN 'DISCRIMINATOR_MISSING'
            ELSE 'TABLE_INTERFACE_PARTICIPANT_UNBOUND' END AS code,
       CAST(?2 AS VARCHAR) AS stage,
       pm.member_type_name
  FROM graphitron_ast_discriminate_entry d
  JOIN graphql_directive_application da
    ON da.graph_name = d.graph_name AND da.source_name = d.source_name
   AND da.source_line = d.source_line AND da.source_column = d.source_column
  JOIN graphitron_type_member pm ON pm.graph_name = da.graph_name AND pm.container_name = da.coordinate
  LEFT JOIN graphitron_table_shaped_type tt
    ON tt.graph_name = pm.graph_name AND tt.type_name = pm.member_type_name
 WHERE d.graph_name = ?1 AND (tt.type_name IS NULL
    OR NOT EXISTS (SELECT 1 FROM graphql_directive_application va
                    WHERE va.graph_name = pm.graph_name AND va.coordinate = pm.member_type_name
                      AND va.directive_name = 'discriminator'))
