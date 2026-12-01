-- Participant detail defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect.
-- A participant of a query-root read on a detail table of its own, told apart by a discriminator on
-- the table it shares with the others, with no field joining the detail table to the shared one, at
-- the participant type: the read joins each such participant's rows onto the shared table's, and
-- the join is named by the type's first field, in declaration order, whose path is one step from the
-- detail table to the shared one and no more. Joined where that step pairs columns and rides one
-- foreign key, written or inferred, the catalog generates a key constant for. Read where every
-- participant of the read is told apart by the discriminator, a read mixing the two being refused
-- whole. The detail is the shared table.
SELECT x.graph_name, el.source_name, el.source_line, el.source_column,
       'PARTICIPANT_DETAIL_UNJOINED' AS code, MIN(x.base_name) AS detail, 'occurrence-depth-defects' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_participant x
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = x.graph_name AND p.coordinate = x.coordinate AND p.start = 'ROOT'
   AND p.kind IN ('SELECT', 'LOOKUP')
  JOIN graphql_ast_element_entry el ON el.graph_name = x.graph_name AND el.coordinate = x.participant_type
 WHERE x.graph_name = ?1 AND x.recognized_by = 'DISCRIMINATOR' AND x.table_name <> x.base_name
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant y
                    WHERE y.graph_name = x.graph_name AND y.coordinate = x.coordinate
                      AND y.recognized_by = 'TABLE')
   AND NOT EXISTS (
     SELECT 1 FROM graphitron_field g
       JOIN graphitron_join_path_step s
         ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate AND s.position = 0
        AND s.from_table = x.table_name AND s.to_table = x.base_name
      WHERE g.graph_name = x.graph_name AND g.type_name = x.participant_type
        AND 1 = (SELECT COUNT(*) FROM graphitron_join_path_step s1
                  WHERE s1.graph_name = g.graph_name AND s1.coordinate = g.coordinate)
        -- the first such field
        AND NOT EXISTS (SELECT 1 FROM graphitron_field h
                          JOIN graphitron_join_path_step hs
                            ON hs.graph_name = h.graph_name AND hs.coordinate = h.coordinate
                           AND hs.position = 0 AND hs.from_table = x.table_name
                           AND hs.to_table = x.base_name
                         WHERE h.graph_name = g.graph_name AND h.type_name = g.type_name
                           AND h.ordinal < g.ordinal
                           AND 1 = (SELECT COUNT(*) FROM graphitron_join_path_step h1
                                     WHERE h1.graph_name = h.graph_name AND h1.coordinate = h.coordinate))
        AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                     WHERE sc.graph_name = g.graph_name AND sc.coordinate = g.coordinate
                       AND sc.position = 0)
        AND 1 = (SELECT COUNT(*) FROM graphitron_join_path_step_key wk
                  WHERE wk.graph_name = g.graph_name AND wk.coordinate = g.coordinate AND wk.position = 0)
              + (SELECT COUNT(*) FROM graphitron_join_path_step_inferred_key ik
                  WHERE ik.graph_name = g.graph_name AND ik.coordinate = g.coordinate AND ik.position = 0)
        AND (EXISTS (SELECT 1 FROM graphitron_join_path_step_key wk
                       JOIN sql_constraint k
                         ON k.source_name = wk.constraint_source_name AND k.table_schema = wk.constraint_schema
                        AND k.table_name = wk.constraint_table AND k.constraint_name = wk.constraint_name
                       JOIN sql_schema sch ON sch.source_name = k.source_name AND sch.table_schema = k.table_schema
                      WHERE wk.graph_name = g.graph_name AND wk.coordinate = g.coordinate AND wk.position = 0
                        AND sch.keys_class_fqn IS NOT NULL)
             OR EXISTS (SELECT 1 FROM graphitron_join_path_step_inferred_key ik
                          JOIN sql_constraint k
                            ON k.source_name = ik.constraint_source_name AND k.table_schema = ik.constraint_schema
                           AND k.table_name = ik.constraint_table AND k.constraint_name = ik.constraint_name
                          JOIN sql_schema sch ON sch.source_name = k.source_name AND sch.table_schema = k.table_schema
                         WHERE ik.graph_name = g.graph_name AND ik.coordinate = g.coordinate AND ik.position = 0
                           AND sch.keys_class_fqn IS NOT NULL)))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- The same participant with a field carrying a node id, at the participant type: the read projects
-- each detail column under the participant's own name and an inherited one off the shared table, and
-- an id encoded from the participant's key is not projected that way yet. The detail is the first
-- such field by name.
SELECT x.graph_name, el.source_name, el.source_line, el.source_column,
       'PARTICIPANT_DETAIL_NODE_ID_UNSUPPORTED', MIN(g.field_name), 'occurrence-depth-defects', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_participant x
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = x.graph_name AND p.coordinate = x.coordinate AND p.start = 'ROOT'
   AND p.kind IN ('SELECT', 'LOOKUP')
  JOIN graphitron_field g ON g.graph_name = x.graph_name AND g.type_name = x.participant_type
  JOIN graphql_ast_element_entry el ON el.graph_name = x.graph_name AND el.coordinate = x.participant_type
 WHERE x.graph_name = ?1 AND x.recognized_by = 'DISCRIMINATOR' AND x.table_name <> x.base_name
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant y
                    WHERE y.graph_name = x.graph_name AND y.coordinate = x.coordinate
                      AND y.recognized_by = 'TABLE')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                WHERE ni.graph_name = g.graph_name AND ni.coordinate = g.coordinate)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- The same participant with a field reading one column of the shared table, an inherited field,
-- where the type is also a participant on the shared table of another discriminated query-root
-- read, at the participant type: the two reads would alias the inherited field two ways, and one
-- type's fields read one alias. The detail is the first such field by name.
SELECT x.graph_name, el.source_name, el.source_line, el.source_column,
       'DISCRIMINATED_OWN_TABLE_SHARED_ELSEWHERE_UNSUPPORTED', MIN(g.field_name), 'occurrence-depth-defects', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_participant x
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = x.graph_name AND p.coordinate = x.coordinate AND p.start = 'ROOT'
   AND p.kind IN ('SELECT', 'LOOKUP')
  JOIN graphitron_field g ON g.graph_name = x.graph_name AND g.type_name = x.participant_type
  JOIN graphql_ast_element_entry el ON el.graph_name = x.graph_name AND el.coordinate = x.participant_type
 WHERE x.graph_name = ?1 AND x.recognized_by = 'DISCRIMINATOR' AND x.table_name <> x.base_name
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant y
                    WHERE y.graph_name = x.graph_name AND y.coordinate = x.coordinate
                      AND y.recognized_by = 'TABLE')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_column c
                WHERE c.graph_name = g.graph_name AND c.coordinate = g.coordinate
                  AND c.table_name = x.base_name)
   AND 1 = (SELECT COUNT(*) FROM graphitron_occurrence_column c1
             WHERE c1.graph_name = g.graph_name AND c1.coordinate = g.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant q
                 JOIN graphitron_occurrence_producer qp
                   ON qp.graph_name = q.graph_name AND qp.coordinate = q.coordinate AND qp.start = 'ROOT'
                WHERE q.graph_name = x.graph_name AND q.participant_type = x.participant_type
                  AND q.recognized_by = 'DISCRIMINATOR' AND q.table_name = q.base_name)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
