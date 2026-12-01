-- The members a @discriminate's per-member defects name, at the @discriminate: a member with no
-- table, and a member with a table and no @discriminator.
-- The members a @discriminate's per-member defects name, at the @discriminate: a member with no
-- table, and a member with a table and no @discriminator.
-- A member of a container writing @discriminate that has no table, so it cannot be a row of the
-- shared table nor of one joined to it, or that has a table and no @discriminator, so no value
-- tells its rows apart: at the @discriminate, naming the member.
SELECT DISTINCT d.graph_name,
       d.source_name,
       d.source_line,
       d.source_column,
       CASE WHEN tt.type_name IS NOT NULL THEN 'DISCRIMINATOR_MISSING'
            ELSE 'TABLE_INTERFACE_PARTICIPANT_UNBOUND' END AS code,
       CAST(?3 AS VARCHAR) AS stage,
       pm.member_type_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_discriminate_entry d
  JOIN graphql_directive_application da
    ON da.graph_name = d.graph_name AND da.source_name = d.source_name
   AND da.source_line = d.source_line AND da.source_column = d.source_column
  JOIN graphitron_type_member pm ON pm.graph_name = da.graph_name AND pm.container_name = da.coordinate
  LEFT JOIN graphitron_tabletype tt
    ON tt.graph_name = pm.graph_name AND tt.type_name = pm.member_type_name
 WHERE d.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = d.source_name AND pd.source_line = d.source_line AND pd.source_column = d.source_column AND pd.code = CASE WHEN tt.type_name IS NOT NULL THEN 'DISCRIMINATOR_MISSING'
            ELSE 'TABLE_INTERFACE_PARTICIPANT_UNBOUND' END AND pd.stage = ?3 AND pd.touched_at = ?2) AND (tt.type_name IS NULL
    OR NOT EXISTS (SELECT 1 FROM graphql_directive_application va
                    WHERE va.graph_name = pm.graph_name AND va.coordinate = pm.member_type_name
                      AND va.directive_name = 'discriminator'))
