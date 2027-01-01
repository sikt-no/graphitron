-- Participant defect rule: the rows the occurrence-participants stage writes into
-- graphitron_entry_defect.
-- The occurrence-participants stage's own defects: a @service whose participants are told apart other
-- than by one column of one shared table, and participants told apart by their tables whose tables the
-- combined read cannot key alike, or one of which has no table, at the field. The detail names the participant. Two participants on
-- one table nothing tells apart are the table-types stage's PARTICIPANTS_SHARE_A_TABLE, at the union or
-- interface; Node, the one container it does not refuse, is read only by node fetchers.
-- A participant of a @service's target that a discriminator does not tell apart on the shared table,
-- beside one it does: told apart by its own table, or on a table of its own. The service's lift reads
-- every participant off the one shared row, so it is refused until a lift reading several tables is
-- generated for a service.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'SERVICE_DISCRIMINATED_OWN_TABLE_UNSUPPORTED' AS code, p.participant_type AS detail, 'occurrence-participants' AS stage
  FROM graphitron_occurrence_participant p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_producer pr
    ON pr.graph_name = f.graph_name AND pr.type_name = f.type_name AND pr.field_name = f.field_name
   AND pr.kind = 'SERVICE'
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE p.graph_name = ?1 AND (p.recognized_by = 'TABLE' OR p.on_detail_table)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                WHERE dp.graph_name = p.graph_name AND dp.coordinate = p.coordinate
                  AND dp.recognized_by = 'DISCRIMINATOR')
UNION ALL
-- A member with no @table of a union or an interface whose other members' rows the field reads from
-- their tables, at the field, naming the member: no row is ever it, so the field never answers it. Not
-- at a node fetcher, where Node is every node's contract, nor at a @service, which answers a member by
-- the record it returns. A member of @error is an error and never a row, judged where a field lists
-- errors; one writing a @table that names none is the table's to refuse, and one of an interface
-- writing @discriminate TABLE_INTERFACE_PARTICIPANT_UNBOUND's. An interface implementing the one returned
-- is no type a row has.
SELECT DISTINCT o.graph_name, d.source_name, d.source_line, d.source_column,
       'PARTICIPANT_WITHOUT_TABLE', m.member_type_name, 'occurrence-participants'
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type_member m ON m.graph_name = ft.graph_name AND m.container_name = ft.target_type_name
  JOIN graphitron_type mt ON mt.graph_name = m.graph_name AND mt.type_name = m.member_type_name AND mt.kind = 'OBJECT'
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
  LEFT JOIN graphitron_producer pr
    ON pr.graph_name = f.graph_name AND pr.type_name = f.type_name AND pr.field_name = f.field_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant p
                WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application a
                    WHERE a.graph_name = m.graph_name AND a.coordinate = m.member_type_name
                      AND a.directive_name IN ('table', 'error'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application a
                    WHERE a.graph_name = m.graph_name AND a.coordinate = m.container_name
                      AND a.directive_name = 'discriminate')
   AND NOT (pr.kind = 'LOOKUP' AND f.named_type = 'Node')
   AND (pr.kind IS NULL OR pr.kind <> 'SERVICE')
UNION ALL
-- A participant told apart by its table, on a table with no primary key: the combined read keys each
-- participant's rows by their table's primary key, ordering and handing each row to its type by it,
-- so a row of a table without one is not identified. At the field, naming the participant, at the root
-- and below, not at a node fetcher, which tells its rows apart by the id's type id, nor at a @service,
-- which tells them apart by the records it returns, and not where a discriminator tells
-- the participants apart on a shared table, which keys them by that table.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'PARTICIPANT_WITHOUT_PRIMARY_KEY', p.participant_type, 'occurrence-participants'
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
       'PARTICIPANT_KEYS_DIFFER_IN_ARITY', p.participant_type, 'occurrence-participants'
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
       'PARTICIPANT_KEYS_DIFFER_IN_ARITY', p.participant_type, 'occurrence-participants'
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
-- position the database exchanges as different Java types, or jOOQ binds as different ones: the
-- combined read unions every participant's key column at a position into one column, typed by one
-- participant's column, and reads it back and hands it to every participant's lookup as one value of
-- one type, so the columns at a position must agree on both sides of the binding. Compared by the
-- type jOOQ exchanges with the database for each column (database_type) and the type it binds it to
-- (binding_type), so a varchar of one length agrees with one of another, while an integer and a
-- varchar do not, nor a bigint bound to Long and one bound to String through a converter. At the field,
-- naming each participant whose key column at a position differs from a participant before it by
-- name, on the fields the arity arms judge; keys of different numbers of columns are theirs alone.
SELECT DISTINCT p.graph_name, d.source_name, d.source_line, d.source_column,
       'PARTICIPANT_KEYS_DIFFER_IN_TYPE', p.participant_type, 'occurrence-participants'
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
   AND (lt.database_type <> st.database_type OR lt.binding_type IS DISTINCT FROM st.binding_type)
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
UNION ALL
-- A @referenceFor on an output field over participants each on a table of its own, naming a type that
-- is not such a participant of any occurrence of the field, at the application, the detail the type it
-- names. The path is one participant's, read for the participant it names, so one naming no participant
-- is read by nothing and the participant it was meant for joins by the path found for it. Where the
-- field has no such participants the application is misplaced, REFERENCE_FOR_MISPLACED's to say.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'REFERENCE_FOR_NOT_A_PARTICIPANT' AS code, r.participant_type_ref AS detail, 'occurrence-participants' AS stage
  FROM graphql_directive_application da
  JOIN graphitron_ast_reference_for_entry r
    ON r.graph_name = da.graph_name AND r.source_name = da.source_name
   AND r.source_line = da.source_line AND r.source_column = da.source_column
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'referenceFor'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant tp
                WHERE tp.graph_name = o.graph_name AND tp.coordinate = o.coordinate
                  AND tp.recognized_by = 'TABLE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant p
                    WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate
                      AND p.recognized_by = 'TABLE' AND p.participant_type = r.participant_type_ref)
