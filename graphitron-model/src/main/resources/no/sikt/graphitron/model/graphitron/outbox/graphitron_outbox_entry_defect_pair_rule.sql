-- The @outbox argMapping entries whose source misfits its payload key: the outbox stage raises the
-- string's defect once per code from these rows, each row's detail a part of that defect's, at the
-- entry's position.
-- A source found that cannot fill the place it binds, here a payload key: the whole session handle,
-- a member whose yield JSON cannot carry, a landed $result path that reads no node id, column or
-- value the message can take, $result or $error on a begin message, written before the field
-- writes, $result on a message written before or after the call's value exists, $error on a SUCCESS one, or an $error the field's errors field does not resolve, or a
-- field without one; the deeper reading the detail names is a field of an object a @construct of
-- texts builds on every error type. A source not found is a defect of its sigil, raised where its facts are, and a
-- name past a node id that is no key column of it is the key column's, ARGMAPPING_KEY_COLUMN_UNRESOLVED.
-- The detail is the entry and why.
SELECT u.graph_name,
       u.source_name,
       u.source_line,
       u.source_column,
       u.position,
       'ARGMAPPING_SOURCE_MISFIT' AS code,
       'outbox' AS stage,
       u.key_name || ': ' || u.bound_to || ' ('
         || CASE WHEN u.written_in IN ('BEFORE_WRITE', 'TRANSACTION_START')
                      AND (LEFT(u.bound_to, 7) = '$result' OR LEFT(u.bound_to, 6) = '$error')
                   THEN 'a begin message is written before the field writes'
                 WHEN u.written_in = 'AFTER_FIELD' AND LEFT(u.bound_to, 7) = '$result'
                   THEN 'an ERROR message is written after the rollback, when nothing the call wrote is left'
                 WHEN u.outcome = 'SUCCESS' AND LEFT(u.bound_to, 6) = '$error'
                   THEN 'a SUCCESS message is written when the call succeeds, with no error to read'
                 WHEN LEFT(u.bound_to, 6) = '$error' AND u.errors_field IS NULL
                   THEN 'the field returns no type with an errors field'
                 WHEN u.bound_to = '$error'
                   THEN 'the error whole is no value a payload key carries'
                 WHEN LEFT(u.bound_to, 7) = '$error.'
                   THEN 'neither __typename nor a field every error type of ' || u.errors_field
                        || ' declares with one type, a @construct building it on each where it is an'
                        || ' object, nor a String field of such an object'
                 WHEN u.bound_to = '$session' THEN hf.class_name
                 WHEN LEFT(u.bound_to, 9) = '$session.'
                   THEN (SELECT MAX(cs.slot_type) FROM graphitron_spelled_session_member sm
                           JOIN graphitron_session_handle_member hm
                             ON hm.graph_name = sm.graph_name AND hm.member_name = sm.member_name
                           JOIN code_read_slot cs
                             ON cs.source_name = hm.source_name AND cs.class_name = hm.class_name
                            AND cs.method_name = hm.method_name AND cs.descriptor = hm.descriptor
                          WHERE sm.graph_name = u.graph_name AND sm.spelling = u.bound_to)
                 WHEN rl.through_list = 1 THEN 'through a list, where a key holds one value'
                 WHEN rl.type_name IS NOT NULL THEN rl.type_name
                 WHEN u.is_service = 1 AND u.bound_to = '$result'
                   THEN 'the returned value is no scalar a payload carries'
                 WHEN u.is_service = 1 THEN 'not a member read off the returned value'
                 WHEN u.bound_to = '$result'
                   THEN 'the written table is not one node type keyed by its primary key'
                 WHEN u.write_kind = 'DELETE' THEN 'after a DELETE only the node id is read'
                 ELSE 'not the written row''s node id or one of its columns' END
         || ')' AS detail
  -- The written entries of an @outbox whose message has no key by the entry's name though its field
  -- writes or calls a service, so the message is judged; NOT_A_WRITE speaks for any other. The
  -- message's outcome, when it is written and the field's errors field come along, so a misfit is
  -- told by what the key rule did not resolve and on which outcome and timing, the rule's own joins
  -- not repeated.
  FROM (SELECT m.graph_name, p.source_name, p.source_line, p.source_column, p.position, m.coordinate,
               m.ordinal, p.target_name, p.bound_to, w.kind,
               CASE WHEN w.kind IS NULL THEN 1 ELSE 0 END, m.outcome, m.written_in,
               (SELECT po.outcome_type_name || '.' || po.errors_field_name
                  FROM graphitron_field f
                  JOIN graphitron_producer_outcome po
                    ON po.graph_name = f.graph_name AND po.type_name = f.type_name
                   AND po.field_name = f.field_name
                 WHERE f.graph_name = m.graph_name AND f.coordinate = m.coordinate)
          FROM graphitron_outbox_message m
          JOIN graphitron_argmapping_site s
            ON s.graph_name = m.graph_name AND s.directive_name = 'outbox'
           AND s.coordinate = m.coordinate AND s.ordinal = m.ordinal
          JOIN graphitron_ast_argmapping_pair_entry p
            ON p.graph_name = s.graph_name AND p.source_name = s.source_name
           AND p.source_line = s.source_line AND p.source_column = s.source_column AND p.target_kind = 'NAME'
          LEFT JOIN graphitron_occurrence_producer_write w
            ON w.graph_name = m.graph_name AND w.coordinate = m.occurrence_coordinate_ref
         WHERE m.graph_name = ?1 AND ((w.kind IS NOT NULL
                OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer op
                            WHERE op.graph_name = m.graph_name AND op.coordinate = m.occurrence_coordinate_ref
                              AND op.kind = 'SERVICE'))
           AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_key k
                            WHERE k.graph_name = m.graph_name AND k.coordinate = m.coordinate
                              AND k.ordinal = m.ordinal AND k.key_name = p.target_name)))
       u (graph_name, source_name, source_line, source_column, position, coordinate, ordinal,
          key_name, bound_to, write_kind, is_service, outcome, written_in, errors_field)
  LEFT JOIN graphitron_session_handle hf ON hf.graph_name = u.graph_name
  -- Each $result path of an @outbox that lands: whether a step of it is a list, and over a service's
  -- value, the type a path read whole ends on, the member's yield or else the class it is read off.
  LEFT JOIN (SELECT st.graph_name, st.coordinate, st.ordinal, st.target_name,
                     MAX(CASE WHEN sf.is_list THEN 1 ELSE 0 END),
                     MAX(CASE WHEN st.consumed = st.segments
                              THEN COALESCE(cs.slot_type, so_src.class_name) END)
                FROM graphitron_argmapping_step st
                JOIN graphitron_occurrence so ON so.graph_name = st.graph_name AND so.coordinate = st.step_coordinate
                JOIN graphitron_field sf ON sf.graph_name = so.graph_name AND sf.coordinate = so.element_coordinate
                LEFT JOIN graphitron_occurrence_binding_value v
                  ON v.graph_name = st.graph_name AND v.coordinate = st.step_coordinate
                LEFT JOIN code_read_slot cs
                  ON cs.source_name = v.slot_source_name AND cs.class_name = v.slot_class_name
                 AND cs.method_name = v.slot_method_name AND cs.descriptor = v.slot_descriptor
                LEFT JOIN graphitron_occurrence_source_object so_src
                  ON so_src.graph_name = st.graph_name AND so_src.coordinate = st.step_coordinate
               WHERE st.graph_name = ?1 AND (st.directive_name = 'outbox' AND LEFT(st.bound_to, 8) = '$result.'
                 AND EXISTS (SELECT 1 FROM graphitron_argmapping_landing_occurrence l
                              WHERE l.graph_name = st.graph_name AND l.coordinate = st.coordinate
                                AND l.directive_name = st.directive_name AND l.ordinal = st.ordinal
                                AND l.owner = st.owner AND l.target_name = st.target_name AND l.target_kind = st.target_kind
                                AND l.call_coordinate = st.call_coordinate))
             GROUP BY st.graph_name, st.coordinate, st.ordinal, st.target_name)
            rl (graph_name, coordinate, ordinal, key_name, through_list, type_name)
    ON rl.graph_name = u.graph_name AND rl.coordinate = u.coordinate AND rl.ordinal = u.ordinal
   AND rl.key_name = u.key_name
 WHERE u.graph_name = ?1 AND ((u.bound_to = '$session' AND hf.class_name IS NOT NULL)
    OR (SELECT COUNT(*) FROM graphitron_spelled_session_member sm
          JOIN graphitron_session_handle_member hm
            ON hm.graph_name = sm.graph_name AND hm.member_name = sm.member_name
         WHERE sm.graph_name = u.graph_name AND sm.spelling = u.bound_to) = 1
    OR u.bound_to = '$result'
    OR (LEFT(u.bound_to, 8) = '$result.' AND (rl.key_name IS NOT NULL
                                               OR u.written_in NOT IN ('FIELD_TRANSACTION', 'AFTER_SERVICE'))
        AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing_occurrence l
                         WHERE l.graph_name = u.graph_name AND l.coordinate = u.coordinate
                           AND l.directive_name = 'outbox' AND l.ordinal = u.ordinal
                           AND l.target_name = u.key_name AND l.receives = 'COLUMN'
                           AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing_key_column kc
                                            WHERE kc.graph_name = l.graph_name AND kc.coordinate = l.coordinate
                                              AND kc.directive_name = l.directive_name AND kc.ordinal = l.ordinal
                                              AND kc.owner = l.owner AND kc.target_kind = l.target_kind
                                              AND kc.target_name = l.target_name
                                              AND kc.call_coordinate = l.call_coordinate)))
    OR u.bound_to = '$error' OR LEFT(u.bound_to, 7) = '$error.')
