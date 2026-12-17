-- Participant detail join declared rule: the declared rows of graphitron_participant_detail_join.
-- Where a joined participant's @discriminator writes reference: as exactly one element, naming a key
-- and no table or condition, which reaches the base by exactly one foreign key, and that key's columns
-- cover the primary key or a unique constraint of the participant's table. A declared reference
-- applies to the base it reaches; one that is not such a join states no row, and the defect rule says
-- why. The key covered is picked as the inferred rule picks it.
SELECT p.graph_name, p.participant_type, p.base_source_name, p.base_schema, p.base_table,
       p.detail_source_name, p.detail_schema, p.detail_table, x.constraint_name, 'DECLARED' AS source,
       -- The key its columns cover, of the participant's table: the primary key where they cover it,
       -- otherwise the covered unique constraint first by name, so a key covering several names one.
       (SELECT k.constraint_name
          FROM sql_constraint k
         WHERE k.source_name = p.detail_source_name AND k.table_schema = p.detail_schema
           AND k.table_name = p.detail_table AND k.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
           AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                            WHERE kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                              AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
                              AND NOT EXISTS (SELECT 1 FROM sql_constraint_column fc
                                               WHERE fc.source_name = k.source_name
                                                 AND fc.table_schema = k.table_schema
                                                 AND fc.table_name = k.table_name
                                                 AND fc.constraint_name = x.constraint_name
                                                 AND fc.column_name = kc.column_name))
         ORDER BY CASE k.constraint_type WHEN 'PRIMARY KEY' THEN 0 ELSE 1 END, k.constraint_name
         FETCH FIRST 1 ROW ONLY) AS key_constraint
  FROM graphitron_joined_participant p
  JOIN graphitron_participant_reference_reach x
    ON x.graph_name = p.graph_name AND x.participant_type = p.participant_type
   AND x.base_source_name = p.base_source_name AND x.base_schema = p.base_schema
   AND x.base_table = p.base_table
  JOIN sql_referential_constraint_reach h
    ON h.source_name = x.constraint_source_name AND h.table_schema = x.constraint_schema
   AND h.table_name = x.constraint_table AND h.constraint_name = x.constraint_name
   AND h.direction = 'BACKWARD' AND h.to_one
 WHERE p.graph_name = ?1
   -- Reaching the base by one key.
   AND NOT EXISTS (SELECT 1 FROM graphitron_participant_reference_reach x2
                    WHERE x2.graph_name = x.graph_name AND x2.participant_type = x.participant_type
                      AND x2.base_source_name = x.base_source_name AND x2.base_schema = x.base_schema
                      AND x2.base_table = x.base_table AND x2.constraint_name <> x.constraint_name)
   -- In one element.
   AND 1 = (SELECT COUNT(*) FROM graphitron_ast_reference_element_entry e
             WHERE e.graph_name = p.graph_name AND e.source_name = p.source_name
               AND e.application_line = p.source_line AND e.application_column = p.source_column)
   -- Naming no table.
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry e
                     JOIN graphitron_ast_reference_table_step_entry t
                       ON t.graph_name = e.graph_name AND t.source_name = e.source_name
                      AND t.source_line = e.source_line AND t.source_column = e.source_column
                    WHERE e.graph_name = p.graph_name AND e.source_name = p.source_name
                      AND e.application_line = p.source_line AND e.application_column = p.source_column)
   -- And carrying no condition.
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry e
                     JOIN graphql_ast_value_entry c
                       ON c.graph_name = e.graph_name AND c.source_name = e.source_name
                      AND c.parent_line = e.source_line AND c.parent_column = e.source_column
                      AND c.object_field_name = 'condition' AND c.kind <> 'NULL'
                    WHERE e.graph_name = p.graph_name AND e.source_name = p.source_name
                      AND e.application_line = p.source_line AND e.application_column = p.source_column)
