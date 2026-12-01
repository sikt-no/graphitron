-- Participant defect rule: the rows the occurrence-participants stage writes into
-- graphitron_entry_defect.
-- The occurrence-participants stage's own defects: a @service whose participants are told apart other
-- than by one column of one shared table, and two participants told apart by one table, at the field.
-- The detail names the participant.
-- A participant of a @service's target that a discriminator does not tell apart on the shared table,
-- beside one it does: told apart by its own table, or on a table of its own. The service's lift reads
-- every participant off the one shared row, so it is refused until a lift reading several tables is
-- generated for a service.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'SERVICE_DISCRIMINATED_OWN_TABLE_UNSUPPORTED' AS code, p.participant_type AS detail, 'occurrence-participants' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_participant p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_producer pr
    ON pr.graph_name = f.graph_name AND pr.type_name = f.type_name AND pr.field_name = f.field_name
   AND pr.kind = 'SERVICE'
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE p.graph_name = ?1 AND (p.recognized_by = 'TABLE'
        OR NOT (p.table_source_name = p.base_source_name AND p.table_schema = p.base_schema
                AND p.table_name = p.base_name))
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                WHERE dp.graph_name = p.graph_name AND dp.coordinate = p.coordinate
                  AND dp.recognized_by = 'DISCRIMINATOR')
UNION ALL
-- A participant told apart by its table, beside another of the same occurrence on the same table:
-- their rows are records of one class, so neither the record a row is nor the union of the
-- participants' reads tells them apart. At the field, naming each participant after the first by
-- name; the remedy is a discriminated interface on the one table, or types split apart. A node
-- fetcher, a LOOKUP returning Node, tells its rows apart by the id's type id instead, and a
-- @service by the records it returns, so neither is read once per participant table.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'PARTICIPANTS_SHARE_A_TABLE', p.participant_type, 'occurrence-participants', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_participant p
  JOIN graphitron_occurrence_participant q
    ON q.graph_name = p.graph_name AND q.coordinate = p.coordinate
   AND q.recognized_by = 'TABLE' AND q.participant_type < p.participant_type
   AND q.table_source_name = p.table_source_name AND q.table_schema = p.table_schema
   AND q.table_name = p.table_name
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
  LEFT JOIN graphitron_producer pr
    ON pr.graph_name = f.graph_name AND pr.type_name = f.type_name AND pr.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.recognized_by = 'TABLE'
   AND NOT (pr.kind = 'LOOKUP' AND f.named_type = 'Node')
   AND (pr.kind IS NULL OR pr.kind <> 'SERVICE')
UNION ALL
-- A participant told apart by its table, on a table with no primary key: the combined read keys each
-- participant's rows by their table's primary key, ordering and handing each row to its type by it,
-- so a row of a table without one is not identified. At the field, naming the participant, on the
-- fields PARTICIPANTS_SHARE_A_TABLE judges, at the root and below, and not where a discriminator tells
-- the participants apart on a shared table, which keys them by that table.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'PARTICIPANT_WITHOUT_PRIMARY_KEY', p.participant_type, 'occurrence-participants', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_participant p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
  LEFT JOIN graphitron_producer pr
    ON pr.graph_name = f.graph_name AND pr.type_name = f.type_name AND pr.field_name = f.field_name
  LEFT JOIN sql_primary_key k
    ON k.source_name = p.table_source_name AND k.table_schema = p.table_schema AND k.table_name = p.table_name
 WHERE p.graph_name = ?1 AND p.recognized_by = 'TABLE'
   AND k.source_name IS NULL
   AND NOT (pr.kind = 'LOOKUP' AND f.named_type = 'Node')
   AND (pr.kind IS NULL OR pr.kind <> 'SERVICE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = p.graph_name AND dp.coordinate = p.coordinate
                      AND dp.recognized_by = 'DISCRIMINATOR')
UNION ALL
-- Participants told apart by their tables whose primary keys have different numbers of columns: the
-- combined read projects each participant's key into the same columns, one per key column, so every
-- participant's key must have as many. At the field, naming each participant whose key has another
-- number of columns than one before it by name, on the fields the primary key arm judges; a
-- participant with no primary key is that arm's alone. A key has a column at a position the other
-- has none at, this arm where the later participant's key is the longer and the next where the
-- earlier one's is.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'PARTICIPANT_KEYS_DIFFER_IN_ARITY', p.participant_type, 'occurrence-participants', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_participant p
  JOIN graphitron_occurrence_participant q
    ON q.graph_name = p.graph_name AND q.coordinate = p.coordinate
   AND q.recognized_by = 'TABLE' AND q.participant_type < p.participant_type
  JOIN sql_primary_key kp
    ON kp.source_name = p.table_source_name AND kp.table_schema = p.table_schema AND kp.table_name = p.table_name
  JOIN sql_primary_key kq
    ON kq.source_name = q.table_source_name AND kq.table_schema = q.table_schema AND kq.table_name = q.table_name
  JOIN sql_constraint_column lc
    ON lc.source_name = kp.source_name AND lc.table_schema = kp.table_schema
   AND lc.table_name = kp.table_name AND lc.constraint_name = kp.constraint_name
  LEFT JOIN sql_constraint_column sc
    ON sc.source_name = kq.source_name AND sc.table_schema = kq.table_schema
   AND sc.table_name = kq.table_name AND sc.constraint_name = kq.constraint_name
   AND sc.position = lc.position
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
  LEFT JOIN graphitron_producer pr
    ON pr.graph_name = f.graph_name AND pr.type_name = f.type_name AND pr.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.recognized_by = 'TABLE'
   AND sc.position IS NULL
   AND NOT (pr.kind = 'LOOKUP' AND f.named_type = 'Node')
   AND (pr.kind IS NULL OR pr.kind <> 'SERVICE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = p.graph_name AND dp.coordinate = p.coordinate
                      AND dp.recognized_by = 'DISCRIMINATOR')
UNION ALL
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'PARTICIPANT_KEYS_DIFFER_IN_ARITY', p.participant_type, 'occurrence-participants', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_participant p
  JOIN graphitron_occurrence_participant q
    ON q.graph_name = p.graph_name AND q.coordinate = p.coordinate
   AND q.recognized_by = 'TABLE' AND q.participant_type < p.participant_type
  JOIN sql_primary_key kp
    ON kp.source_name = p.table_source_name AND kp.table_schema = p.table_schema AND kp.table_name = p.table_name
  JOIN sql_primary_key kq
    ON kq.source_name = q.table_source_name AND kq.table_schema = q.table_schema AND kq.table_name = q.table_name
  JOIN sql_constraint_column lc
    ON lc.source_name = kq.source_name AND lc.table_schema = kq.table_schema
   AND lc.table_name = kq.table_name AND lc.constraint_name = kq.constraint_name
  LEFT JOIN sql_constraint_column sc
    ON sc.source_name = kp.source_name AND sc.table_schema = kp.table_schema
   AND sc.table_name = kp.table_name AND sc.constraint_name = kp.constraint_name
   AND sc.position = lc.position
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
  LEFT JOIN graphitron_producer pr
    ON pr.graph_name = f.graph_name AND pr.type_name = f.type_name AND pr.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.recognized_by = 'TABLE'
   AND sc.position IS NULL
   AND NOT (pr.kind = 'LOOKUP' AND f.named_type = 'Node')
   AND (pr.kind IS NULL OR pr.kind <> 'SERVICE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = p.graph_name AND dp.coordinate = p.coordinate
                      AND dp.recognized_by = 'DISCRIMINATOR')
UNION ALL
-- Participants told apart by their tables whose primary keys have as many columns, and columns at one
-- position the database exchanges as different Java types: the combined read unions every
-- participant's key column at a position into one column, read back as one value of one type, so the
-- columns at a position must agree. Compared by the type jOOQ exchanges with the database for each
-- column (database_type), behind any converter, so a domain over bigint agrees with a bigint and a
-- varchar of one length with one of another, while an integer and a varchar do not. At the field,
-- naming each participant whose key column at a position differs from a participant before it by
-- name, on the fields the arity arms judge; keys of different numbers of columns are theirs alone.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'PARTICIPANT_KEYS_DIFFER_IN_TYPE', p.participant_type, 'occurrence-participants', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_participant p
  JOIN graphitron_occurrence_participant q
    ON q.graph_name = p.graph_name AND q.coordinate = p.coordinate
   AND q.recognized_by = 'TABLE' AND q.participant_type < p.participant_type
  JOIN sql_primary_key kp
    ON kp.source_name = p.table_source_name AND kp.table_schema = p.table_schema AND kp.table_name = p.table_name
  JOIN sql_primary_key kq
    ON kq.source_name = q.table_source_name AND kq.table_schema = q.table_schema AND kq.table_name = q.table_name
  JOIN sql_constraint_column lc
    ON lc.source_name = kp.source_name AND lc.table_schema = kp.table_schema
   AND lc.table_name = kp.table_name AND lc.constraint_name = kp.constraint_name
  JOIN sql_constraint_column sc
    ON sc.source_name = kq.source_name AND sc.table_schema = kq.table_schema
   AND sc.table_name = kq.table_name AND sc.constraint_name = kq.constraint_name
   AND sc.position = lc.position
  JOIN sql_column lt
    ON lt.source_name = lc.source_name AND lt.table_schema = lc.table_schema
   AND lt.table_name = lc.table_name AND lt.column_name = lc.column_name
  JOIN sql_column st
    ON st.source_name = sc.source_name AND st.table_schema = sc.table_schema
   AND st.table_name = sc.table_name AND st.column_name = sc.column_name
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
  LEFT JOIN graphitron_producer pr
    ON pr.graph_name = f.graph_name AND pr.type_name = f.type_name AND pr.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.recognized_by = 'TABLE'
   AND lt.database_type <> st.database_type
   AND NOT (pr.kind = 'LOOKUP' AND f.named_type = 'Node')
   AND (pr.kind IS NULL OR pr.kind <> 'SERVICE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = p.graph_name AND dp.coordinate = p.coordinate
                      AND dp.recognized_by = 'DISCRIMINATOR')
   AND NOT EXISTS (SELECT 1 FROM sql_constraint_column la
                    WHERE la.source_name = kp.source_name AND la.table_schema = kp.table_schema
                      AND la.table_name = kp.table_name AND la.constraint_name = kp.constraint_name
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column sa
                                       WHERE sa.source_name = kq.source_name AND sa.table_schema = kq.table_schema
                                         AND sa.table_name = kq.table_name AND sa.constraint_name = kq.constraint_name
                                         AND sa.position = la.position))
   AND NOT EXISTS (SELECT 1 FROM sql_constraint_column sa
                    WHERE sa.source_name = kq.source_name AND sa.table_schema = kq.table_schema
                      AND sa.table_name = kq.table_name AND sa.constraint_name = kq.constraint_name
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column la
                                       WHERE la.source_name = kp.source_name AND la.table_schema = kp.table_schema
                                         AND la.table_name = kp.table_name AND la.constraint_name = kp.constraint_name
                                         AND la.position = sa.position))
