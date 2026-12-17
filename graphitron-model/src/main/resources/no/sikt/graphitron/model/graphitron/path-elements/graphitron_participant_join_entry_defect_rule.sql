-- Participant join defect rule: the rows the path-elements stage writes into graphitron_entry_defect,
-- each at the participant's @discriminator.
-- A declared reference that is not an identity join, for a joined participant. The detail is the
-- first thing wrong, in this order: several elements; an element naming a table or carrying a
-- condition; a key resolving to no foreign key; no foreign key from the participant's table to a
-- base of the participant, naming the first base by name; or none whose columns cover the
-- primary key or a unique constraint of the participant's table.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column,
       'PARTICIPANT_REFERENCE_NOT_AN_IDENTITY_JOIN' AS code, n.detail, 'path-elements' AS stage
  FROM (SELECT o.graph_name, o.source_name, o.source_line, o.source_column,
              CASE
                WHEN (SELECT COUNT(*) FROM graphitron_ast_reference_element_entry e
                       WHERE e.graph_name = o.graph_name AND e.source_name = o.source_name
                         AND e.application_line = o.source_line AND e.application_column = o.source_column) > 1
                  THEN 'several elements'
                WHEN EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry e
                               JOIN graphitron_ast_reference_table_step_entry t
                                 ON t.graph_name = e.graph_name AND t.source_name = e.source_name
                                AND t.source_line = e.source_line AND t.source_column = e.source_column
                              WHERE e.graph_name = o.graph_name AND e.source_name = o.source_name
                                AND e.application_line = o.source_line AND e.application_column = o.source_column)
                  OR EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry e
                               JOIN graphql_ast_value_entry c
                                 ON c.graph_name = e.graph_name AND c.source_name = e.source_name
                                AND c.parent_line = e.source_line AND c.parent_column = e.source_column
                                AND c.object_field_name = 'condition' AND c.kind <> 'NULL'
                              WHERE e.graph_name = o.graph_name AND e.source_name = o.source_name
                                AND e.application_line = o.source_line AND e.application_column = o.source_column)
                  THEN 'a table or condition element'
                WHEN NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry e
                                   JOIN graphitron_path_element_written_key wk
                                     ON wk.graph_name = e.graph_name AND wk.source_name = e.source_name
                                    AND wk.source_line = e.source_line AND wk.source_column = e.source_column
                                  WHERE e.graph_name = o.graph_name AND e.source_name = o.source_name
                                    AND e.application_line = o.source_line AND e.application_column = o.source_column)
                  THEN 'names no foreign key'
                WHEN NOT EXISTS (SELECT 1 FROM graphitron_participant_reference_reach x
                                  WHERE x.graph_name = o.graph_name AND x.participant_type = o.participant_type)
                  THEN 'not from ' || o.detail_table || ' to ' || o.base_table
                WHEN NOT EXISTS (SELECT 1 FROM graphitron_participant_reference_reach x
                                   JOIN sql_referential_constraint_reach h
                                     ON h.source_name = x.constraint_source_name AND h.table_schema = x.constraint_schema
                                    AND h.table_name = x.constraint_table AND h.constraint_name = x.constraint_name
                                    AND h.direction = 'BACKWARD' AND h.to_one
                                  WHERE x.graph_name = o.graph_name AND x.participant_type = o.participant_type)
                  THEN 'covers no primary or unique key of ' || o.detail_table
              END AS detail
         FROM (SELECT p.graph_name, p.participant_type, p.source_name, p.source_line, p.source_column,
                      p.detail_table, MIN(p.base_table) AS base_table
                 FROM graphitron_joined_participant p
                WHERE p.graph_name = ?1
                  AND EXISTS (SELECT 1 FROM graphitron_ast_reference_entry r
                               WHERE r.graph_name = p.graph_name AND r.source_name = p.source_name
                                 AND r.source_line = p.source_line AND r.source_column = p.source_column)
                GROUP BY p.graph_name, p.participant_type, p.source_name, p.source_line, p.source_column,
                         p.detail_table) o) n
 WHERE n.detail IS NOT NULL
UNION ALL
-- A reference written on a participant on the interface's own table, which has no join to name, the
-- detail naming the shared table. Only where the type is not a joined participant of another base,
-- where the reference would name that join.
SELECT DISTINCT va.graph_name, va.source_name, va.source_line, va.source_column,
       'PARTICIPANT_REFERENCE_ON_SHARED_TABLE' AS code, bt.table_name AS detail, 'path-elements' AS stage
  FROM graphitron_ast_reference_entry r
  JOIN graphql_directive_application va
    ON va.graph_name = r.graph_name AND va.source_name = r.source_name
   AND va.source_line = r.source_line AND va.source_column = r.source_column
   AND va.directive_name = 'discriminator'
  JOIN graphitron_type_member m
    ON m.graph_name = va.graph_name AND m.member_type_name = va.coordinate AND m.container_kind = 'INTERFACE'
  JOIN graphql_directive_application ca
    ON ca.graph_name = m.graph_name AND ca.coordinate = m.container_name AND ca.directive_name = 'discriminate'
  JOIN graphitron_tabletype bt ON bt.graph_name = m.graph_name AND bt.type_name = m.container_name
  JOIN graphitron_tabletype dt
    ON dt.graph_name = va.graph_name AND dt.type_name = va.coordinate
   AND dt.table_source_name = bt.table_source_name AND dt.table_schema = bt.table_schema
   AND dt.table_name = bt.table_name
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_joined_participant p
                    WHERE p.graph_name = va.graph_name AND p.participant_type = va.coordinate)
UNION ALL
-- A joined participant writing no reference that reaches this base, its reference reaching another
-- base of its own if it writes one, and no foreign key from its table to the base whose columns cover
-- its table's primary key or a unique constraint of it, once however many bases are unresolved. The
-- detail names the base table, the first by name where several are unresolved: the foreign keys the
-- participant's table does hold to it are the catalog's to list, and each leaves a column out of every
-- such key.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       'PARTICIPANT_JOIN_UNRESOLVED' AS code, MIN(p.base_table) AS detail, 'path-elements' AS stage
  FROM graphitron_joined_participant p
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
   AND NOT EXISTS (SELECT 1 FROM sql_referential_constraint rc
                     JOIN sql_referential_constraint_reach h
                       ON h.source_name = rc.source_name AND h.table_schema = rc.table_schema
                      AND h.table_name = rc.table_name AND h.constraint_name = rc.constraint_name
                      AND h.direction = 'BACKWARD' AND h.to_one
                    WHERE rc.source_name = p.detail_source_name AND rc.table_schema = p.detail_schema
                      AND rc.table_name = p.detail_table AND rc.referenced_source_name = p.base_source_name
                      AND rc.referenced_schema = p.base_schema AND rc.referenced_table = p.base_table)
 GROUP BY p.graph_name, p.source_name, p.source_line, p.source_column
