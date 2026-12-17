-- Participant join defect parts rule: the parts the path-elements stage raises its defects from,
-- beside graphitron_participant_join_entry_defect_rule.
-- A joined participant writing no reference that reaches this base, its reference reaching another
-- base of its own if it writes one, and two or more foreign keys from its table to the base whose
-- columns cover its table's primary key or a unique constraint of it, at its @discriminator, a part
-- per candidate in name order. A part's position counts the foreign keys the participant's table holds
-- whose names sort before it, which numbers the candidates of every base of one participant apart.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       (SELECT COUNT(*) FROM sql_referential_constraint o
         WHERE o.source_name = rc.source_name AND o.table_schema = rc.table_schema
           AND o.table_name = rc.table_name AND o.constraint_name < rc.constraint_name) AS position,
       'PARTICIPANT_JOIN_AMBIGUOUS' AS code, 'path-elements' AS stage, rc.constraint_name AS detail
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
   AND EXISTS (SELECT 1 FROM sql_referential_constraint r2
                 JOIN sql_referential_constraint_reach h2
                   ON h2.source_name = r2.source_name AND h2.table_schema = r2.table_schema
                  AND h2.table_name = r2.table_name AND h2.constraint_name = r2.constraint_name
                  AND h2.direction = 'BACKWARD' AND h2.to_one
                WHERE r2.source_name = rc.source_name AND r2.table_schema = rc.table_schema
                  AND r2.table_name = rc.table_name AND r2.referenced_source_name = rc.referenced_source_name
                  AND r2.referenced_schema = rc.referenced_schema AND r2.referenced_table = rc.referenced_table
                  AND r2.constraint_name <> rc.constraint_name)
