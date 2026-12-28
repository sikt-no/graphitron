-- Participant detail join inferred rule: the inferred rows of graphitron_participant_detail_join.
-- Where a joined participant's reference, if it writes one, reaches no key to this base but does reach
-- another base of its own, the one foreign key from the participant's table to the base whose columns
-- cover the primary key or a unique constraint of the participant's table. A reference reaching no
-- base at all is judged by the defect rule and infers nothing, so one mistake is one finding.
SELECT p.graph_name, p.participant_type, p.base_source_name, p.base_schema, p.base_table,
       p.detail_source_name, p.detail_schema, p.detail_table, rc.constraint_name, 'INFERRED' AS source
  FROM graphitron_joined_participant p
  JOIN sql_referential_constraint rc
    ON rc.source_name = p.detail_source_name AND rc.table_schema = p.detail_schema
   AND rc.table_name = p.detail_table AND rc.referenced_source_name = p.base_source_name
   AND rc.referenced_schema = p.base_schema AND rc.referenced_table = p.base_table
  JOIN sql_referential_constraint_reach h
    ON h.source_name = rc.source_name AND h.table_schema = rc.table_schema
   AND h.table_name = rc.table_name AND h.constraint_name = rc.constraint_name
   AND h.direction = 'BACKWARD' AND h.to_one
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_participant_reference_reach x
                    WHERE x.graph_name = p.graph_name AND x.participant_type = p.participant_type
                      AND x.base_source_name = p.base_source_name AND x.base_schema = p.base_schema
                      AND x.base_table = p.base_table)
   AND (NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_entry r
                     WHERE r.graph_name = p.graph_name AND r.source_name = p.source_name
                       AND r.source_line = p.source_line AND r.source_column = p.source_column)
        OR EXISTS (SELECT 1 FROM graphitron_participant_reference_reach x
                    WHERE x.graph_name = p.graph_name AND x.participant_type = p.participant_type))
   -- The only such key.
   AND NOT EXISTS (SELECT 1 FROM sql_referential_constraint r2
                     JOIN sql_referential_constraint_reach h2
                       ON h2.source_name = r2.source_name AND h2.table_schema = r2.table_schema
                      AND h2.table_name = r2.table_name AND h2.constraint_name = r2.constraint_name
                      AND h2.direction = 'BACKWARD' AND h2.to_one
                    WHERE r2.source_name = rc.source_name AND r2.table_schema = rc.table_schema
                      AND r2.table_name = rc.table_name AND r2.referenced_source_name = rc.referenced_source_name
                      AND r2.referenced_schema = rc.referenced_schema
                      AND r2.referenced_table = rc.referenced_table
                      AND r2.constraint_name <> rc.constraint_name)
